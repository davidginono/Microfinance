(() => {
'use strict';
const register=document.querySelector('[data-voucher-register]');
if(register){
 let selected=null;
 const buttons=[...register.querySelectorAll('[data-selection-action]')],status=register.querySelector('[data-selection-status]');
 const clear=()=>{selected=null;register.querySelectorAll('[data-voucher-id]').forEach(r=>{r.classList.remove('is-selected');r.querySelector('input').checked=false;});buttons.forEach(b=>b.disabled=true);status.textContent=status.dataset.empty;};
 register.addEventListener('click',event=>{
  const row=event.target.closest('[data-voucher-id]');
  if(!row || event.target.closest('a,button'))return;
  const next=row.dataset.voucherId===selected?null:row;
  clear();
  if(!next)return;
  selected=next.dataset.voucherId;
  next.classList.add('is-selected');
  next.querySelector('input').checked=true;
  buttons.forEach(button=>{
   const action=button.dataset.selectionAction;
   button.disabled=(action==='post' && next.dataset.recordPostable!=='true')
    || (action==='deleteDraft' && next.dataset.draftDeletable!=='true')
    || (action==='topup' && next.dataset.topupEligible!=='true')
    || (action==='cancel' && (next.dataset.cancelEligible!=='true' || (next.dataset.cancelFunded==='true' && register.dataset.canCancelFunded!=='true')))
    || (['pdf','print'].includes(action) && next.dataset.recordExportable==='false');
  });
  status.textContent=status.dataset.selected+' '+next.querySelector('a').textContent;
 });
 buttons.forEach(button=>button.addEventListener('click',event=>{
  if(!selected || button.disabled){event.preventDefault();return;}
  const row=[...register.querySelectorAll('[data-voucher-id]')].find(row=>row.dataset.voucherId===selected);
  const url=row?.dataset.recordUrl || register.dataset.base+'/'+encodeURIComponent(selected);
  const action=button.dataset.selectionAction;
  if(action==='deleteDraft'){
   if(row?.dataset.draftDeletable!=='true' || !row.querySelector('input:checked')){event.preventDefault();return;}
   button.form.action=url+'/delete';
   button.form.elements.namedItem('version').value=row.dataset.version;
   button.form.dataset.confirmTitle=row.querySelector('a').textContent;
  }
  else if(action==='post')window.WorkspaceNavigation.navigate(url+'#post-voucher');
  else if(action==='topup')window.WorkspaceNavigation.navigate(register.dataset.base+'/new?topUpLoanId='+encodeURIComponent(selected));
  else if(action==='cancel')window.WorkspaceNavigation.navigate(url+'/cancel');
  else if(action==='print')window.printExport(url+'/print',button);
  else if(action==='pdf')window.downloadExport(url+'/pdf',button);
  else window.WorkspaceNavigation.navigate(url);
 }));
 window.addEventListener('pageshow',clear);
 register.addEventListener('resource-table:reset',clear);
 register.addEventListener('resource-table:updated',clear);
 register.querySelectorAll('.voucher-filters').forEach(filters=>{
  filters.addEventListener('input',clear);
  filters.addEventListener('change',clear);
  filters.addEventListener('submit',clear);
 });
 clear();
}
const form=document.querySelector('[data-voucher-form]');
if(!form)return;
const rows=form.querySelector('[data-voucher-rows]'), template=rows.firstElementChild.cloneNode(true),status=form.querySelector('[data-row-status]');
window.VoucherSelect.cleanClone(template);
const field=(row,suffix)=>row.querySelector('input[name$=".'+suffix+'"]');
const moneyOnly=new Set(['CASH','BANK','MOBILE_MONEY']),pickers=new WeakMap();
const loanMode=()=>form.querySelector('[data-receipt-purpose]')?.value==='LOAN_REPAYMENT';
const clientChoice=form.querySelector('[data-voucher-client]');
const payerField=form.querySelector('[data-loan-payer]'),payerInput=payerField?.querySelector('input');
let payerClientId=form.elements.clientId.value;
const equityMode=()=>form.elements.namedItem('equity')?.value==='true';
const activityPicker=form.querySelector('[data-voucher-activities]');
const activityList=activityPicker?.querySelector('[data-voucher-activity-list]');
const primaryActivity=activityPicker?.querySelector('[data-voucher-type]');
const extraActivity=activityPicker?.querySelector('[data-voucher-add-activity]');
const modes=new Map([...primaryActivity?.options||[]].filter(option=>option.value).map(option=>[option.value,option.textContent]));
const activityRows=()=>[...activityList?.children||[]];
const activityIds=()=>activityRows().map(row=>row.querySelector('[data-activity-id]')?.value).filter(Boolean);
const hasActivities=()=>activityIds().length>0;
const selectedMode=()=>hasActivities()?'':equityMode()?'EQUITY':loanMode()?'LOAN_REPAYMENT':form.dataset.newVoucher==='true'?'':'OTHER';
const switchLabel=label=>activityPicker.dataset.switchLabel.replace('{0}',()=>label);
const maxActivities=Number(activityPicker?.dataset.maxActivities);
const resetMappingChoices=()=>rows.querySelectorAll('[data-mapping]').forEach(select=>pickers.get(select)?.reset());
const activityButton=select=>select?.closest('.neo-select')?.querySelector('.neo-select-button')||select;
function activityRow(label){
 const row=activityPicker.querySelector('template').content.firstElementChild.cloneNode(true);
 row.querySelector('[data-activity-name]').textContent=label;
 return row;
}
function updateActivities(){
 if(!activityPicker)return;
 const configured=hasActivities();
 const mode=selectedMode(),modeLabel=modes.get(mode);
 const selectedSystem=activityList.querySelector('[data-system-activity]');
 if(selectedSystem?.dataset.systemActivity!==mode){
  selectedSystem?.remove();
  if(modeLabel){
   const row=activityRow(modeLabel);
   row.dataset.systemActivity=mode;
   row.querySelector('[data-activity-id]').remove();
   activityList.append(row);
  }
 }
 const hasSelection=configured||Boolean(modeLabel);
 const primary=primaryActivity.closest('[data-voucher-primary-activity]');
 const extra=extraActivity.closest('[data-voucher-extra-activity]');
 primary.hidden=hasSelection;
 extra.hidden=!hasSelection||activityIds().length>=maxActivities;
 primaryActivity.disabled=primary.hidden;
 extraActivity.disabled=extra.hidden;
 const extraLabel=modeLabel?activityPicker.dataset.changeLabel:activityPicker.dataset.addLabel;
 extraActivity.setAttribute('aria-label',extraLabel);
 activityButton(extraActivity)?.setAttribute('aria-label',extraLabel);
 activityRows().forEach((row,index)=>{
  const label=row.querySelector('[data-activity-name]');
  label.id='voucher-activity-name-'+index;
  row.querySelector('[data-remove-activity]').setAttribute('aria-describedby',label.id);
 });
}
function setActivityMode(mode){
 activityList.replaceChildren();
 form.dataset.newVoucher=String(!mode);
 form.elements.receiptPurpose.value=mode==='LOAN_REPAYMENT'?'LOAN_REPAYMENT':'OTHER';
 form.elements.equity.value=String(mode==='EQUITY');
 form.elements.receiptPurpose.dispatchEvent(new Event('change',{bubbles:true}));
 activityButton(mode?extraActivity:primaryActivity)?.focus();
}
function addActivity(item){
 if(!activityList||activityIds().length>=maxActivities||activityIds().includes(item.id))return;
 const first=!hasActivities();
 const row=activityRow(window.VoucherSelect.activityLabel(item));
 row.querySelector('[data-activity-id]').value=item.id;
 activityList.append(row);
 activityList.querySelectorAll('[data-activity-id]').forEach(input=>input.name='activityIds');
 if(first){
  form.dataset.newVoucher='false';
  form.elements.receiptPurpose.value='OTHER';
  form.elements.equity.value='false';
  form.elements.receiptPurpose.dispatchEvent(new Event('change',{bubbles:true}));
 }else{
  resetMappingChoices();
  form.dispatchEvent(new Event('input',{bubbles:true}));
 }
 pickers.get(extraActivity)?.reset();
 (extraActivity.disabled?row.querySelector('[data-remove-activity]'):activityButton(extraActivity))?.focus();
}
function removeActivity(button){
 const row=button.closest('[data-voucher-activity-row]');
 if(row.hasAttribute('data-system-activity')){setActivityMode('');return;}
 const next=row.nextElementSibling||row.previousElementSibling;
 row.remove();
 const selected=new Set(activityIds());
 if(!selected.size)form.dataset.newVoucher='true';
 [...rows.children].forEach(transaction=>{
  const label=transaction.querySelector('[data-mapping-label]');
  if(!field(transaction,'transactionId').value||selected.has(label.dataset.activityId))return;
  field(transaction,'transactionId').value='';
  field(transaction,'templateKey').value='';
  field(transaction,'component').value='TOTAL';
  label.textContent='';
  delete label.dataset.activityId;
 });
 pickers.get(extraActivity)?.reset();
 resetMappingChoices();
 form.dispatchEvent(new Event('input',{bubbles:true}));
 (next?.querySelector('[data-remove-activity]')||activityButton(primaryActivity))?.focus();
}
const moneyCents=window.VoucherBalance.cents,showMoney=window.VoucherBalance.format;
function update(){
 const loan=loanMode(),configured=hasActivities();
 updateActivities();
 form.querySelectorAll('[data-equity-only]').forEach(el=>{el.hidden=!equityMode();el.querySelectorAll('[data-equity-control]').forEach(control=>{control.disabled=!equityMode();control.required=equityMode();});});
 form.querySelectorAll('[data-loan-only]').forEach(el=>{el.hidden=!loan;el.querySelectorAll('input,button,select').forEach(c=>c.disabled=!loan);});
 form.querySelectorAll('[data-other-only]').forEach(el=>{el.hidden=loan;if(el.matches('select')){el.disabled=loan;const wrapper=el.closest('.neo-select');if(wrapper)wrapper.hidden=loan;}el.querySelectorAll('input,button,select').forEach(c=>c.disabled=loan);});
 if(payerField){
  const required=loan&&clientChoice.dataset.payerRequired==='true';
  payerField.hidden=!required;
  payerInput.disabled=!required;
  payerInput.required=required;
 }
 const all=[...rows.children];
 all.forEach((r,i)=>{r.querySelector('[data-row-number]').textContent=i+1;r.querySelectorAll('[name]').forEach(el=>{el.name=el.name.replace(/rows\[\d+\]/,'rows['+i+']');el.removeAttribute('id');});r.querySelectorAll('[data-account-for]').forEach(b=>b.dataset.accountFor=b.dataset.accountFor.replace(/rows\[\d+\]/,'rows['+i+']'));r.querySelectorAll('[data-choice-for]').forEach(b=>b.dataset.choiceFor=b.dataset.choiceFor.replace(/rows\[\d+\]/,'rows['+i+']'));r.querySelector('[data-remove-row]').disabled=all.length===1;const mapped=!!field(r,'transactionId').value;const choices=r.querySelector('[data-configured-transactions]');if(choices)choices.hidden=loan||!configured;const mapping=r.querySelector('[data-mapping]');mapping.disabled=loan||!configured;r.querySelectorAll('[data-manual-accounts]').forEach(el=>{el.hidden=loan||mapped||configured||form.dataset.newVoucher==='true';el.querySelectorAll('input,button,select').forEach(c=>c.disabled=loan||mapped||configured||form.dataset.newVoucher==='true');});r.querySelectorAll('[data-loan-choice="loans"]').forEach(b=>b.disabled=!loan||!form.elements.clientId.value);});
 all.forEach(r=>{
  const mapped=!!field(r,'transactionId').value,direct=!loan&&!mapped&&!configured,editable=direct&&form.dataset.newVoucher!=='true';
  if(editable&&!r.querySelector('[data-split-entry]')){
   for(const side of ['DEBIT','CREDIT']){const money=form.dataset.kind==='RECEIPT'?side==='DEBIT':form.dataset.kind==='PAYMENT'?side==='CREDIT':false;const account=money?form.elements.moneyAccountId:field(r,side==='DEBIT'?'debitAccountId':'creditAccountId');addPosting(r,side,(money&&form.dataset.pettyCash==='true'?form.dataset.pettyAccount:account?.value)||'',account?.dataset.postingLabel||account?.closest('.voucher-account-choice')?.querySelector('[data-account-label]')?.textContent||'',field(r,'amount').value);}
   for(const side of ['debit','credit']){const account=field(r,side+'AccountId');if(account)account.value='';}
  }
  const entries=[...r.querySelectorAll('[data-split-entry]')],split=entries.length>0;
  field(r,'description').required=!loan;
  const rowAmount=field(r,'amount'),amountLabel=r.querySelector('[data-transaction-amount]');
  rowAmount.type=direct?'hidden':'number';rowAmount.required=!direct;rowAmount.dataset.amountInput=direct?'false':'true';if(amountLabel)amountLabel.hidden=direct;
  if(!direct)window.AmountInputs?.refresh(rowAmount);
  entries.forEach((entry,n)=>{
   entry.querySelectorAll('[name]').forEach(el=>el.name=el.name.replace(/entries\[\d+\]/,'entries['+n+']'));
   const select=entry.querySelector('[data-entry-account]'),side=entry.querySelector('[data-entry-side]').value;
   select.dataset.accountFor=entry.querySelector('input[name$=".accountId"]').name;
   const money=form.dataset.kind==='RECEIPT'?side==='DEBIT':form.dataset.kind==='PAYMENT'?side==='CREDIT':false;
   select.dataset.purpose=form.dataset.kind==='JOURNAL'?'':money?'MONEY':form.dataset.pettyCash==='true'?'EXPENSE':'OTHER';
   const same=entries.filter(e=>e.querySelector('[data-entry-side]').value===side);
   entry.querySelector('[data-remove-entry]').disabled=same.length===1||!editable;
  });
  const totals=r.querySelector('[data-split-totals]');
  if(totals){
   totals.hidden=!split||!editable;
  }
  r.querySelectorAll('[data-add-entry]').forEach(b=>b.disabled=!editable||entries.length>=50||(form.dataset.pettyCash==='true'&&b.dataset.addEntry==='DEBIT'));
 });
 window.VoucherBalance.refresh(form);
 const moneyHeader=form.querySelector('[data-header-money-account]');
 if(moneyHeader){const needed=loan||configured||all.some(r=>!!field(r,'transactionId').value);moneyHeader.hidden=!needed;moneyHeader.querySelectorAll('input,select,button').forEach(c=>c.disabled=!needed);}
 bindChoices();form.querySelectorAll('[data-voucher-select]').forEach(select=>pickers.get(select)?.sync());
 form.querySelector('[data-add-row]').disabled=all.length>=50;
 const cents=all.reduce((sum,r)=>sum+(moneyCents(field(r,'amount').value)||0n),0n);
 form.querySelector('[data-live-total]').value=showMoney(cents);
}
form.querySelector('[data-receipt-purpose]')?.addEventListener('change',()=>{
 rows.querySelectorAll('[data-split-entry]').forEach(entry=>entry.remove());
 rows.querySelectorAll('input').forEach(input=>{if(/\.(loanId|transactionId|templateKey|debitAccountId|creditAccountId)$/.test(input.name))input.value='';});
 rows.querySelectorAll('input[name$=".component"]').forEach(input=>input.value='TOTAL');
 rows.querySelectorAll('[data-account-label],[data-mapping-label]').forEach(el=>{el.textContent='';delete el.dataset.activityId;});
 form.querySelectorAll('[data-voucher-select]').forEach(select=>pickers.get(select)?.reset());
 if(form.elements.interestAccountId)form.elements.interestAccountId.value='';
 update();form.dispatchEvent(new Event('input',{bubbles:true}));
});
const invalidatePreview=()=>{form.querySelectorAll('[data-voucher-preview]').forEach(preview=>preview.hidden=true);update();};
form.addEventListener('input',invalidatePreview);form.addEventListener('change',invalidatePreview);
form.addEventListener('submit',e=>{let hidden=form.querySelector('[data-submit-action]');if(!hidden){hidden=document.createElement('input');hidden.type='hidden';hidden.name='action';hidden.dataset.submitAction='';form.append(hidden);}hidden.value=e.submitter?.value||'post';});
form.querySelector('[data-add-row]').addEventListener('click',()=>{
 if(rows.children.length>=50){status.textContent=form.dataset.limit;return;}
 const row=template.cloneNode(true);row.querySelectorAll('[data-split-entry]').forEach(e=>e.remove());row.querySelectorAll('input').forEach(i=>i.value=i.name.endsWith('.component')?'TOTAL':'');row.querySelectorAll('[data-account-label]').forEach(e=>e.textContent=form.dataset.chooseAccount);row.querySelectorAll('.coa-error:not([data-balance-error])').forEach(e=>e.remove());const mapping=row.querySelector('[data-mapping-label]');mapping.textContent='';delete mapping.dataset.activityId;row.querySelectorAll('input').forEach(i=>{i.removeAttribute('aria-invalid');i.removeAttribute('aria-describedby');});rows.append(row);update();row.querySelector('input[name$=".description"]').focus();form.dispatchEvent(new Event('input',{bubbles:true}));
});
function addPosting(row,side,account='',label='',amount=''){
 const list=row.querySelector('[data-split-list]'),entry=document.createElement('div'),index=list.children.length;
 entry.className='voucher-split-entry accounting-grid';entry.dataset.splitEntry='';
 const prefix='rows['+[...rows.children].indexOf(row)+'].entries['+index+']';
 const field=document.createElement('div');field.className='voucher-field';const title=document.createElement('label');title.textContent=side==='DEBIT'?form.dataset.debitLabel:form.dataset.creditLabel;field.append(title);
 const holder=document.createElement('div');holder.className='voucher-account-choice';field.append(holder);
 for(const [name,value] of [['side',side],['accountId',account]]){const input=document.createElement('input');input.type='hidden';input.name=prefix+'.'+name;input.value=value;if(name==='side')input.dataset.entrySide='';holder.append(input);}
 const text=document.createElement('span');text.hidden=true;text.dataset.accountLabel='';text.textContent=label;holder.append(text);
 const select=document.createElement('select');select.className='aws-control';select.dataset.accountFor=prefix+'.accountId';select.dataset.entryAccount='';select.dataset.voucherSelect='';select.dataset.searchable='true';select.setAttribute('aria-label',title.textContent);select.add(new Option(form.dataset.chooseAccount,''));holder.append(select);
 const amountLabel=document.createElement('label');amountLabel.textContent=form.dataset.amountLabel;const input=document.createElement('input');input.type='number';input.className='aws-control';input.dataset.amountInput='true';input.name=prefix+'.amount';input.value=amount;input.min='0.01';input.max='9999999999999999.99';input.step='0.01';input.inputMode='decimal';input.required=true;amountLabel.append(input);
 const remove=document.createElement('button');remove.type='button';remove.className='app-btn btn-neutral erp-icon-btn';remove.dataset.removeEntry='';remove.setAttribute('aria-label',form.dataset.removeEntryLabel);remove.title=form.dataset.removeEntryLabel;
 const icon=document.createElementNS('http://www.w3.org/2000/svg','svg');icon.setAttribute('width','16');icon.setAttribute('height','16');icon.setAttribute('viewBox','0 0 24 24');icon.setAttribute('fill','none');icon.setAttribute('stroke','currentColor');icon.setAttribute('stroke-width','2');icon.setAttribute('aria-hidden','true');const path=document.createElementNS(icon.namespaceURI,'path');path.setAttribute('d','M18 6 6 18M6 6l12 12');icon.append(path);remove.append(icon);
 entry.append(field,amountLabel,remove);list.append(entry);
}
function bindChoices(){
 form.querySelectorAll('[data-voucher-select]').forEach(select=>{
  if(pickers.has(select))return;
  const extra=select===extraActivity,activity=select===primaryActivity||extra,mapping=select.hasAttribute('data-mapping'),row=select.closest('[data-voucher-row]'),holder=select.closest('.voucher-account-choice');
  const input=activity?{get value(){return '';},set value(value){}}:mapping?{get value(){return field(row,'transactionId').value?field(row,'templateKey').value+'|'+field(row,'component').value:'';},set value(value){}}:form.elements.namedItem(select.dataset.choiceFor||select.dataset.accountFor);
  const label=()=>mapping?row.querySelector('[data-mapping-label]').textContent:holder?.querySelector('[data-account-label]')?.textContent||'';
  const fixed=()=>activity?[...modes].filter(([mode])=>!extra||mode!==selectedMode())
   .map(([mode,name])=>({value:mode,label:extra?switchLabel(name):name,item:{id:mode}})):[];
  pickers.set(select,window.VoucherSelect.bind(select,{field:input,label,error:form.dataset.lookupError,fixed,
   emptyLabel:extra?()=>selectedMode()?activityPicker.dataset.changeLabel:activityPicker.dataset.addLabel:undefined,
   url:()=>{
    const path=activity?'activities':select.hasAttribute('data-voucher-client')?(loanMode()?'loan-choices/clients':'clients')
     :select.dataset.loanChoice?'loan-choices/'+select.dataset.loanChoice:mapping?'transactions':'accounts';
    const url=new URL(form.dataset.base+'/'+path,location.origin);
    if(select.dataset.loanChoice==='loans')url.searchParams.set('clientId',form.elements.clientId.value);
    if(extra)activityIds().forEach(id=>url.searchParams.append('excludeActivityIds',id));
    if(mapping)activityIds().forEach(id=>url.searchParams.append('activityIds',id));
    if(path==='accounts')url.searchParams.set('purpose',select.dataset.purpose||(select.hasAttribute('data-money-only')?'MONEY':''));
    return url;
   },
   choice:item=>{
    if(activity){
     if(activityIds().includes(item.id))return null;
     const name=window.VoucherSelect.activityLabel(item);
     return {value:item.id,label:extra&&selectedMode()?switchLabel(name):name};
    }
    if(mapping)return {value:item.templateKey+'|'+item.component,label:window.VoucherSelect.mappingLabel(item)};
    if(select.hasAttribute('data-money-only')&&!(item.moneyEligible===true||moneyOnly.has(item.purpose)))return null;
    return {value:item.id,label:item.label||(item.code?item.code+' · ':'')+item.name};
   },
   changed:(item,text)=>{
    if(activity){
     if(modes.has(item.id))setActivityMode(item.id);else addActivity(item);
     return;
    }
    if(mapping){row.querySelectorAll('[data-split-entry]').forEach(e=>e.remove());field(row,'transactionId').value=item.transactionId;field(row,'templateKey').value=item.templateKey;field(row,'component').value=item.component;const label=row.querySelector('[data-mapping-label]');label.textContent=text;label.dataset.activityId=item.activity.id;if(!field(row,'description').value)field(row,'description').value=item.transactionName;}
    else{
     holder.querySelector('[data-account-label]').textContent=text;
     if(select===clientChoice){
      if(payerInput&&payerClientId!==item.id)payerInput.value='';
      payerClientId=item.id;
      clientChoice.dataset.payerRequired=String(item.purpose==='ORGANIZATION'||item.purpose==='JOINT_GROUP');
      rows.querySelectorAll('input[name$=".loanId"]').forEach(input=>{input.value='';input.parentElement.querySelector('[data-account-label]').textContent='';});
      rows.querySelectorAll('[data-loan-choice="loans"]').forEach(loan=>pickers.get(loan)?.reset());
     }
    }
    form.dispatchEvent(new Event('input',{bubbles:true}));
   }
  }));
 });
}
form.addEventListener('click',e=>{
 const remove=e.target.closest('[data-remove-activity]');if(remove){removeActivity(remove);return;}
 const clearClient=e.target.closest('[data-client-clear]');
 if(clearClient&&!loanMode()){
  form.elements.clientId.value='';
  if(payerInput)payerInput.value='';
  payerClientId='';
  delete clientChoice.dataset.payerRequired;
  clearClient.closest('.voucher-account-choice').querySelector('[data-account-label]').textContent='';
  pickers.get(clientChoice)?.reset();
  form.dispatchEvent(new Event('input',{bubbles:true}));return;
 }
 const addEntry=e.target.closest('[data-add-entry]');if(addEntry&&!addEntry.disabled){
  const row=addEntry.closest('[data-voucher-row]'),list=row.querySelector('[data-split-list]');
  if(list.children.length<50)addPosting(row,addEntry.dataset.addEntry);
  update();const last=list.lastElementChild;(last?.querySelector('.neo-select-button')||last?.querySelector('select'))?.focus();form.dispatchEvent(new Event('input',{bubbles:true}));return;
 }
 const removeEntry=e.target.closest('button[data-remove-entry]');if(removeEntry&&!removeEntry.disabled){const row=removeEntry.closest('[data-voucher-row]');removeEntry.closest('[data-split-entry]').remove();update();row.querySelector('[data-add-entry]').focus();form.dispatchEvent(new Event('input',{bubbles:true}));return;}
 const removeRow=e.target.closest('[data-remove-row]');if(removeRow && rows.children.length>1){const previous=removeRow.closest('[data-voucher-row]').previousElementSibling;removeRow.closest('[data-voucher-row]').remove();update();(previous||rows.firstElementChild).querySelector('input[name$=".description"]').focus();form.dispatchEvent(new Event('input',{bubbles:true}));return;}


});
update();
pickers.get(extraActivity)?.reset();
window.VoucherBalance.bind(form);
const numberOutput=form.querySelector('[data-voucher-number]');
if(numberOutput){
 const numberValue=numberOutput.querySelector('[data-voucher-number-value]'),spinner=numberOutput.querySelector('[data-voucher-number-spinner]');
 const retry=form.querySelector('[data-retry-voucher-number]'),date=form.querySelector('[name="effectiveDate"]');
 let requestVersion=0,requestController=null;
 function finishNumber(value,failed=false){
  numberValue.textContent=value;numberValue.classList.remove('sr-only');
  spinner.hidden=true;numberOutput.setAttribute('aria-busy','false');retry.hidden=!failed;
 }
 async function loadNumber(){
  const version=++requestVersion;requestController?.abort();requestController=null;
  const url=new URL(form.dataset.base+'/number',location.origin),key=form.elements.namedItem('requestKey')?.value;
  if(!key||!date.value){finishNumber(form.dataset.numberError,true);return;}
  requestController=new AbortController();
  numberOutput.setAttribute('aria-busy','true');numberValue.classList.add('sr-only');numberValue.textContent=form.dataset.numberLoading;spinner.hidden=false;retry.hidden=true;
  url.searchParams.set('requestKey',key);url.searchParams.set('effectiveDate',date.value);
  const headers={'Accept':'application/json','Content-Type':'application/x-www-form-urlencoded;charset=UTF-8'};
  if(form.dataset.numberCsrfHeader&&form.dataset.numberCsrfToken)headers[form.dataset.numberCsrfHeader]=form.dataset.numberCsrfToken;
  try{
   const response=await fetch(url,{method:'POST',headers,body:new URLSearchParams({requestKey:key,effectiveDate:date.value}),credentials:'same-origin',cache:'no-store',signal:requestController.signal});
   if(version!==requestVersion)return;
   const denial=window.WorkspaceNavigation?.denial?.(response);
   if(denial){finishNumber('');window.WorkspaceNavigation.inlineDenial(numberValue,denial);return;}
   if(!response.ok)throw new Error('Voucher number request failed');
   const result=await response.json();if(version!==requestVersion)return;
   if(typeof result.number!=='string')throw new Error('Voucher number was not returned');
   finishNumber(result.number);
  }catch(error){if(version===requestVersion)finishNumber(form.dataset.numberError,true);}
  finally{if(version===requestVersion)requestController=null;}
 }
 window.addEventListener('pagehide',()=>{
  if(!requestController)return;
  ++requestVersion;requestController.abort();requestController=null;finishNumber(form.dataset.numberError,true);
 });
 date.addEventListener('change',loadNumber);retry.addEventListener('click',loadNumber);loadNumber();
}
})();
