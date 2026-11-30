const {test}=require('node:test');
const assert=require('node:assert/strict');
const {readFileSync}=require('node:fs');
const {JSDOM}=require('jsdom');
const source=readFileSync('src/main/resources/static/js/voucher-balance.js','utf8');

const row=(index,debit,credit,approval=false)=>`<fieldset ${approval?'data-editor-line':'data-voucher-row'}>
 <legend>Transaction ${index+1}</legend>
 <input name="rows[${index}].amount" type="${approval?'number':'hidden'}" step="0.01" value="${debit}">
 <label>Debit<input name="rows[${index}].entries[0].side" type="hidden" value="DEBIT"><input name="rows[${index}].entries[0].amount" value="${debit}" aria-describedby="debit-hint"></label>
 <label>Credit<input name="rows[${index}].entries[1].side" type="hidden" value="CREDIT"><span class="erp-amount-control"><input data-amount-display value="${credit}"><input name="rows[${index}].entries[1].amount" value="${credit}"></span></label>
 <output data-debit-total></output><output data-credit-total></output>
 <div role="status"><p data-balance-error aria-hidden="true">Match both totals to the transaction amount.</p></div>
</fieldset>`;
function setup(approval=false,html=row(0,'100.00','99.99',approval),kind='JOURNAL'){
 const dom=new JSDOM(`<form id="voucher" data-kind="${kind}">${html}<button id="preview" name="action" value="preview">Preview</button><button id="post" ${approval?'data-form-command="SUBMIT"':'name="action" value="post"'}>Post</button><button id="draft" formnovalidate>Save draft</button></form>`,{runScripts:'outside-only',pretendToBeVisual:true});
 const w=dom.window,d=w.document,form=d.querySelector('form');
 w.HTMLElement.prototype.scrollIntoView=function(){};
 w.eval(source);w.VoucherBalance.bind(form);
 form.addEventListener('input',()=>w.VoucherBalance.refresh(form));
 form.addEventListener('change',()=>w.VoucherBalance.refresh(form));
 let submissions=0;
 form.addEventListener('submit',event=>{event.preventDefault();submissions++;});
 const field=name=>form.elements.namedItem(name);
 const change=(name,value)=>{const input=field(name);input.value=value;input.dispatchEvent(new w.Event('input',{bubbles:true}));};
 const visible=index=>d.querySelectorAll('[data-balance-error]')[index].getAttribute('aria-hidden')==='false';
 const submit=id=>{d.getElementById(id).click();return submissions;};
 return {dom,w,d,form,change,field,visible,submit};
}
for(const approval of [false,true])for(const kind of ['RECEIPT','PAYMENT','JOURNAL'])test(`${kind} ${approval?'batch editor':'creation'} blocks an unbalanced command while preserving draft save`,()=>{
 const {dom,d,change,field,visible,submit}=setup(approval,undefined,kind);
 try{
  assert.equal(visible(0),false);
  assert.equal(d.querySelector('#post').disabled,false);
  assert.equal(d.querySelector('[data-debit-total]').value,'100.00');
  assert.equal(d.querySelector('[data-credit-total]').value,'99.99');
  assert.equal(submit('preview'),0);assert.equal(visible(0),true);
  assert.equal(submit('post'),0);
  assert.equal(d.activeElement,field(approval?'rows[0].amount':'rows[0].entries[0].amount'));
  assert.equal(field('rows[0].entries[0].amount').validationMessage,'');
  assert.equal(field('rows[0].entries[0].amount').getAttribute('aria-describedby'),'debit-hint voucher-balance-0');
  assert.equal(submit('draft'),1);
  change('rows[0].entries[1].amount','100.00');
  assert.equal(visible(0),false);
  assert.equal(field('rows[0].entries[0].amount').getAttribute('aria-describedby'),'debit-hint');
  assert.equal(submit('post'),2);
 }finally{dom.window.close();}
});
test('balance feedback waits until complete amounts leave the transaction and clears while correcting them',()=>{
 const {dom,d,change,field,visible,submit}=setup(false,row(0,'2000000',''));
 try{
  const debit=field('rows[0].entries[0].amount'),credit=d.querySelector('[data-amount-display]');
  debit.focus();credit.focus();
  assert.equal(visible(0),false);
  d.querySelector('#preview').focus();
  assert.equal(visible(0),false);
  assert.equal(submit('preview'),0);
  assert.equal(d.activeElement,credit);
  change('rows[0].entries[1].amount','2');assert.equal(visible(0),false);
  change('rows[0].entries[1].amount','20000');assert.equal(visible(0),false);
  debit.focus();assert.equal(visible(0),false);
  d.querySelector('#preview').focus();
  assert.equal(visible(0),true);
  credit.focus();change('rows[0].entries[1].amount','2000000');
  assert.equal(visible(0),false);
  assert.equal(submit('post'),1);
 }finally{dom.window.close();}
});
test('offsetting differences in separate transactions cannot be posted',()=>{
 const {dom,change,visible,submit}=setup(false,row(0,'100.00','99.99')+row(1,'99.99','100.00'));
 try{
  assert.equal(submit('post'),0);assert.equal(visible(0),true);assert.equal(visible(1),true);
  change('rows[0].entries[1].amount','100.00');
  assert.equal(visible(0),false);assert.equal(submit('post'),0);
  change('rows[1].entries[0].amount','100.00');assert.equal(submit('post'),1);
 }finally{dom.window.close();}
});
test('approval editing also requires both totals to match the transaction amount',()=>{
 const {dom,change,visible,submit}=setup(true,row(0,'100.00','100.00',true));
 try{
  change('rows[0].amount','99.99');assert.equal(visible(0),false);
  assert.equal(submit('post'),0);assert.equal(visible(0),true);
  change('rows[0].amount','100.00');assert.equal(submit('post'),1);
 }finally{dom.window.close();}
});
test('exact large amounts and split decimals retain every cent',()=>{
 const {dom,form,change,field,submit}=setup(false,row(0,'9999999999999999.99','9999999999999999.98'));
 try{
  assert.equal(submit('post'),0);
  change('rows[0].entries[1].amount','9999999999999999.99');assert.equal(submit('post'),1);
  assert.equal(field('rows[0].amount').value,'9999999999999999.99');
  form.querySelector('fieldset').insertAdjacentHTML('beforeend','<input name="rows[0].entries[2].side" type="hidden" value="DEBIT"><input name="rows[0].entries[2].amount" value="0.20">');
  change('rows[0].entries[0].amount','0.10');change('rows[0].entries[1].amount','0.30');
  assert.equal(submit('post'),2);assert.equal(field('rows[0].amount').value,'0.30');
 }finally{dom.window.close();}
});
test('workspace reinitialization leaves independently disabled posting actions alone',()=>{
 const {dom,w,d,form,change}=setup();
 try{
  const post=d.querySelector('#post');post.disabled=true;
  w.eval(source);w.VoucherBalance.bind(form);change('rows[0].entries[1].amount','100.00');
  assert.equal(post.disabled,true);
 }finally{dom.window.close();}
});
