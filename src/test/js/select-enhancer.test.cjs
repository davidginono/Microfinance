const {test} = require('node:test');
const assert = require('node:assert/strict');
const {readFileSync} = require('node:fs');
const {JSDOM} = require('jsdom');
const source = readFileSync('src/main/resources/static/js/select-enhancer.js','utf8');
const remote = readFileSync('src/main/resources/static/js/loan-recording.js','utf8');
const tick = () => new Promise(resolve=>setTimeout(resolve,0));
async function setup(html, fetch) {
    const dom = new JSDOM(`<body class="aws-console" data-select-search="Search options" data-select-no-matches="No matching options." data-select-load-more="Load more" data-shell-select="Select an option" data-shell-no-options="No options available" data-shell-loading="Loading results...">${html}</body>`,{url:'http://localhost/finance/loan-recording/new',runScripts:'outside-only',pretendToBeVisual:true});
    const w=dom.window;let now=0,serial=0;const timers=new Map();
    w.setTimeout=(fn,delay=0)=>{const id=++serial;timers.set(id,{fn,at:now+delay});return id;};w.clearTimeout=id=>timers.delete(id);
    w.requestAnimationFrame=fn=>{fn();return 0;};w.HTMLElement.prototype.scrollIntoView=function(){};
    w.eval(readFileSync('src/main/resources/static/js/live-search.js','utf8'));w.eval(source);
    if(fetch){w.fetch=fetch;w.eval(remote);}
    if(w.document.readyState!=='complete')await new Promise(resolve=>w.addEventListener('load',resolve,{once:true}));
    await tick();
    const advance=ms=>{now+=ms;for(const [id,timer] of [...timers])if(timer.at<=now){timers.delete(id);timer.fn();}};
    return {dom,w,d:w.document,advance};
}
const options = ['Client One','Client Two','Client Three'].map((name,n)=>`<option value="C${n+1}" ${n===0?'selected':''}>${name}</option>`).join('');
const local = `<form method="post"><label for="client">Client</label><select id="client" name="clientId" data-searchable="true"><option value="">Select an option</option>${options}</select><input name="purpose" value="Working capital"></form>`;
const loan = `<form method="post"><div data-loan-choice data-category="clients"><label for="client">Client</label><select id="client" name="clientId" data-choice-select><option value="">Select an option</option><option value="C1" selected>Client One</option></select><span data-choice-error data-error="Lookup unavailable" data-search-label="Search clients"></span></div><input name="purpose" value="Working capital"></form>`;
const response = choices => ({ok:true,redirected:false,json:async()=>choices});
const labels = d => [...d.querySelectorAll('.neo-select-option')].map(item=>item.firstChild.textContent);

test('an enhanced select in a modal opens inside the dialog and closes with it', async () => {
    const {dom, w, d} = await setup(`<dialog>${local}</dialog>`);
    try {
        const dialog = d.querySelector('dialog');
        const button = dialog.querySelector('.neo-select-button');
        const menu = d.querySelector('.neo-select-menu');
        dialog.open = true;
        button.click();
        assert.equal(menu.parentElement, dialog);
        assert.equal(d.activeElement, menu.querySelector('input[type=search]'));
        assert.equal(menu.closest('form'), null);
        menu.querySelector('[data-option-index="2"]').click();
        assert.equal(dialog.querySelector('select').value, 'C2');
        assert.equal(d.activeElement, button);

        button.click();
        dialog.open = false;
        dialog.dispatchEvent(new w.Event('close'));
        assert.equal(menu.hidden, true);
        assert.equal(button.getAttribute('aria-expanded'), 'false');
    } finally {
        dom.window.close();
    }
});

test('searching to a single option reserves a full row below the fixed search, irrespective of old popup height',async()=>{
    const {dom,w,d}=await setup(local);const menu=d.querySelector('.neo-select-menu');
    Object.defineProperty(menu,'scrollHeight',{value:54});d.querySelector('.neo-select-button').getBoundingClientRect=()=>({top:100,bottom:132,left:30,width:400});
    d.querySelector('.neo-select-button').click();const search=d.querySelector('.neo-select-search input');search.value='Two';search.dispatchEvent(new w.Event('input'));
    assert.ok(parseFloat(menu.style.height)>=86);assert.equal(labels(d)[0],'Client Two');assert.equal(d.querySelector('.neo-select-option-label').textContent,'Client Two');dom.window.close();
});
test('remote option requests show an inline spinner while retaining authorized matches and native selection',async()=>{
    const {dom,d}=await setup(local);const select=d.querySelector('select'),picker=dom.window.NeoSelect.search(select);
    picker.setLoading(true);assert.equal(d.querySelector('.neo-select-options').getAttribute('aria-busy'),'true');assert.equal(d.querySelectorAll('.neo-select-loading .app-loading-spinner').length,1);
    assert.equal(select.value,'C1');assert.equal(labels(d).length,3);picker.setLoading(false);assert.equal(d.querySelector('.neo-select-loading'),null);assert.equal(select.value,'C1');dom.window.close();
});

test('searchable options filter immediately without altering native values or submitting forms',async()=>{
    const {dom,w,d}=await setup(local);let submits=0;d.querySelector('form').addEventListener('submit',event=>{event.preventDefault();submits++;});
    d.querySelector('.neo-select-button').click();const search=d.querySelector('.neo-select-search input');assert.equal(d.activeElement,search);
    assert.equal(search.closest('form'),null);assert.equal(d.querySelector('.neo-select-options').getAttribute('role'),'listbox');
    search.value='tWo';search.dispatchEvent(new w.Event('input',{bubbles:true}));assert.deepEqual(labels(d),['Client Two']);
    assert.equal(d.querySelector('select').value,'C1');assert.equal(d.querySelector('[name=purpose]').value,'Working capital');
    const enter=new w.KeyboardEvent('keydown',{key:'Enter',bubbles:true,cancelable:true});search.dispatchEvent(enter);assert.equal(enter.defaultPrevented,true);assert.equal(submits,0);
    search.value='missing';search.dispatchEvent(new w.Event('input'));assert.equal(d.querySelector('.neo-select-empty').textContent,'No matching options.');
    search.value='';search.dispatchEvent(new w.Event('input'));assert.equal(labels(d).length,3);dom.window.close();
});

test('clicking an associated label opens the dropdown and focuses its search',async()=>{
    const {dom,d}=await setup(local);
    d.querySelector('label[for=client]').click();
    assert.equal(d.querySelector('.neo-select-button').getAttribute('aria-expanded'),'true');
    assert.equal(d.activeElement,d.querySelector('.neo-select-search input'));
    d.querySelector('[name=purpose]').click();
    assert.equal(d.querySelector('.neo-select-menu').hidden,true);
    dom.window.close();
});

test('keyboard navigation advances from the focused option and selection emits original form events',async()=>{
    const {dom,w,d}=await setup(local);const select=d.querySelector('select');let changes=0;select.addEventListener('change',()=>changes++);
    d.querySelector('.neo-select-button').click();const search=d.querySelector('.neo-select-search input');
    search.dispatchEvent(new w.KeyboardEvent('keydown',{key:'ArrowDown',bubbles:true}));assert.equal(d.activeElement.dataset.optionIndex,'1');
    d.activeElement.dispatchEvent(new w.KeyboardEvent('keydown',{key:'ArrowDown',bubbles:true}));assert.equal(d.activeElement.dataset.optionIndex,'2');
    d.activeElement.click();assert.equal(select.value,'C2');assert.equal(changes,1);assert.equal(d.querySelector('.neo-select-menu').hidden,true);assert.equal(d.activeElement,d.querySelector('.neo-select-button'));
    d.querySelector('.neo-select-button').click();search.dispatchEvent(new w.KeyboardEvent('keydown',{key:'Escape',bubbles:true}));assert.equal(d.querySelector('.neo-select-menu').hidden,true);dom.window.close();
});

test('large static lists acquire search automatically, while small enums and native opt-outs retain their contracts',async()=>{
    const {dom,d}=await setup(`<select id="large">${Array.from({length:8},(_,n)=>`<option>${n}</option>`).join('')}</select><select id="small"><option>Active</option><option>Inactive</option></select><select id="native" data-native-select="true"><option>Native</option></select>`);
    assert.equal(d.querySelectorAll('.neo-select-search').length,1);assert.equal(d.querySelectorAll('.neo-select-button').length,2);assert.equal(d.querySelector('#native').dataset.neoEnhanced,undefined);
    dom.window.close();
});

test('searchable multiple selects toggle accounts without losing other selections or native form values',async()=>{
    const {dom,w,d}=await setup('<form><label for="accounts">Accounts</label><select id="accounts" name="accounts" multiple size="4" data-searchable="true"><option value="capital">Capital</option><option value="reserve">Reserve</option><option value="bank">Bank</option></select><input name="reason" value="Keep this reason"></form>');
    try{
        const select=d.querySelector('select'),button=d.querySelector('.neo-select-button');let changes=0,submits=0;
        select.addEventListener('change',()=>changes++);d.querySelector('form').addEventListener('submit',event=>{event.preventDefault();submits++;});
        assert.equal(button.textContent.trim(),'Select an option');assert.equal(d.querySelector('.neo-select-options').getAttribute('aria-multiselectable'),'true');
        button.click();const search=d.querySelector('.neo-select-search input');
        for(const query of ['capital','reserve']){search.value=query;search.dispatchEvent(new w.Event('input'));d.querySelector('.neo-select-option').click();assert.equal(button.getAttribute('aria-expanded'),'true');assert.equal(d.activeElement.getAttribute('aria-selected'),'true');}
        assert.deepEqual(Array.from(new w.FormData(d.querySelector('form')).getAll('accounts')),['capital','reserve']);
        assert.deepEqual([...d.querySelectorAll('.neo-select-selection>span')].map(label=>label.textContent),['Capital','Reserve']);assert.equal(changes,2);assert.equal(submits,0);
        search.value='capital';search.dispatchEvent(new w.Event('input'));d.querySelector('.neo-select-option').click();
        assert.deepEqual(Array.from(select.selectedOptions,option=>option.value),['reserve']);assert.equal(d.querySelector('.neo-select-selection>span').textContent,'Reserve');
        search.dispatchEvent(new w.KeyboardEvent('keydown',{key:'Escape',bubbles:true,cancelable:true}));assert.equal(d.querySelector('.neo-select-menu').hidden,true);assert.equal(d.activeElement,button);assert.equal(d.querySelector('[name=reason]').value,'Keep this reason');
    }finally{dom.window.close();}
});

test('multiple selects retain saved values, disabled choices and reset state through the shared control',async()=>{
    const {dom,w,d}=await setup('<form><select name="accounts" multiple data-searchable="true"><option value="capital" selected>Capital</option><option value="reserve" selected>Reserve</option><optgroup disabled label="Unavailable"><option value="bank">Bank</option></optgroup></select></form>');
    try{
        const select=d.querySelector('select'),button=d.querySelector('.neo-select-button');assert.equal(d.querySelectorAll('.neo-select-selection').length,2);button.click();
        const bank=d.querySelector('[data-option-index="2"]');assert.equal(bank.disabled,true);bank.click();assert.equal(select.selectedOptions.length,2);
        d.querySelector('[data-option-index="0"]').click();assert.equal(d.querySelector('.neo-select-selection>span').textContent,'Reserve');
        d.querySelector('form').reset();w.refreshEnhancedSelects();assert.equal(d.querySelectorAll('.neo-select-selection').length,2);
        select.disabled=true;await tick();assert.equal(button.disabled,true);assert.equal(d.querySelector('.neo-select-menu').hidden,true);
    }finally{dom.window.close();}
});

test('selected accounts have individual remove buttons that preserve search, native values and keyboard focus',async()=>{
    const {dom,w,d}=await setup('<form><select name="accounts" multiple data-searchable="true" data-remove-label="Ondoa"><option value="capital" selected>Mtaji</option><option value="reserve" selected>Akiba</option><option value="bank" selected>Benki</option></select><input name="reason" value="Keep this reason"></form>');
    try{
        const select=d.querySelector('select'),button=d.querySelector('.neo-select-button');let changes=0;select.addEventListener('change',()=>changes++);
        assert.equal(button.textContent.trim(),'Select an option');assert.equal(d.querySelectorAll('.neo-select-remove').length,3);
        button.click();const search=d.querySelector('.neo-select-search input');search.value='benki';search.dispatchEvent(new w.Event('input'));
        d.querySelectorAll('.neo-select-remove')[1].click();
        assert.deepEqual(Array.from(new w.FormData(d.querySelector('form')).getAll('accounts')),['capital','bank']);
        assert.equal(d.activeElement.getAttribute('aria-label'),'Ondoa Benki');assert.equal(search.value,'benki');assert.equal(button.getAttribute('aria-expanded'),'true');
        d.activeElement.click();assert.deepEqual(Array.from(select.selectedOptions,option=>option.value),['capital']);
        d.querySelector('.neo-select-remove').click();assert.equal(d.querySelectorAll('.neo-select-selection').length,0);assert.equal(d.activeElement,button);
        assert.equal(new w.FormData(d.querySelector('form')).getAll('accounts').length,0);assert.equal(changes,3);assert.equal(d.querySelector('[name=reason]').value,'Keep this reason');
    }finally{dom.window.close();}
});

test('disabled or loading selected accounts cannot be removed',async()=>{
    const {dom,w,d}=await setup('<select name="accounts" multiple data-searchable="true"><option value="capital" selected>Capital</option><option value="reserve" selected disabled>Reserve</option></select>');
    try{
        const select=d.querySelector('select');assert.equal(d.querySelectorAll('.neo-select-remove')[1].disabled,true);
        const picker=w.NeoSelect.search(select);picker.setLoading(true);assert.equal([...d.querySelectorAll('.neo-select-remove')].every(button=>button.disabled),true);
        d.querySelector('.neo-select-remove').click();assert.equal(select.selectedOptions.length,2);picker.setLoading(false);
        select.disabled=true;await tick();assert.equal([...d.querySelectorAll('.neo-select-remove')].every(button=>button.disabled),true);
    }finally{dom.window.close();}
});

test('multiple native lists remain unchanged unless searchable enhancement is requested',async()=>{
    const {dom,d}=await setup('<select id="native-multiple" multiple><option>Capital</option><option>Reserve</option></select><select id="opt-out" multiple data-searchable="true" data-native-select="true"><option>Bank</option></select>');
    try{assert.equal(d.querySelector('.neo-select'),null);assert.equal(d.querySelector('#native-multiple').dataset.neoEnhanced,undefined);assert.equal(d.querySelector('#opt-out').dataset.neoEnhanced,undefined);}finally{dom.window.close();}
});

test('an explicit All choice remains selectable after remote payment account loading and restores an empty filter',async()=>{
    const markup=loan.replace('data-category="clients"','data-choice-url="/reports/financial/bank-disbursements/accounts"')
        .replace('<option value="">Select an option</option>','<option value="" data-empty-option="true">All payment accounts</option>');
    const {dom,d}=await setup(markup,async()=>response([{id:'C1',label:'Bank account One'},{id:'C2',label:'Bank account Two'}]));
    try{
        const select=d.querySelector('select');d.querySelector('.neo-select-button').click();await tick();
        [...d.querySelectorAll('.neo-select-option')].find(option=>option.textContent.includes('Bank account Two')).click();
        assert.equal(select.value,'C2');d.querySelector('.neo-select-button').click();
        [...d.querySelectorAll('.neo-select-option')].find(option=>option.textContent.includes('All payment accounts')).click();
        assert.equal(select.value,'');assert.equal(d.querySelector('.neo-select-button').classList.contains('is-placeholder'),false);
        assert.equal(d.querySelector('[name="purpose"]').value,'Working capital');
    }finally{dom.window.close();}
});

test('remote selects show immediate cached matches and issue one request after rapid typing stops',async()=>{
    const calls=[];const {dom,w,d,advance}=await setup(loan,async url=>{calls.push(url);return response([{id:'C1',label:'Client One'},{id:'C2',label:'Client Two'},{id:'C3',label:'Client Three'}]);});
    d.querySelector('.neo-select-button').click();const search=d.querySelector('.neo-select-search input');
    for(const query of ['t','tw','two']){search.value=query;search.dispatchEvent(new w.Event('input'));advance(100);}
    assert.deepEqual(labels(d),['Client Two']);assert.equal(calls.length,1);advance(249);assert.equal(calls.length,1);advance(1);await tick();assert.equal(calls.length,2);
    assert.equal(new URL(calls[1],'http://localhost').searchParams.get('search'),'two');assert.equal(d.querySelector('select').value,'C1');assert.equal(d.querySelector('[name=purpose]').value,'Working capital');
    dom.window.close();
});

test('out-of-order server responses cannot overwrite a newer query; closing cancels pending searches',async()=>{
    const pending=[];let initial=true;const {dom,w,d,advance}=await setup(loan,url=>{if(initial){initial=false;return Promise.resolve(response([{id:'C1',label:'Client One'}]));}return new Promise(resolve=>pending.push({url,resolve}));});
    d.querySelector('.neo-select-button').click();const search=d.querySelector('.neo-select-search input');
    search.value='old';search.dispatchEvent(new w.Event('input'));advance(350);
    search.value='new';search.dispatchEvent(new w.Event('input'));advance(350);
    pending[1].resolve(response([{id:'C3',label:'Newest result'}]));await tick();pending[0].resolve(response([{id:'C2',label:'Stale result'}]));await tick();assert.deepEqual(labels(d),['Newest result']);
    search.value='cancelled';search.dispatchEvent(new w.Event('input'));d.querySelector('.neo-select-button').click();advance(350);assert.equal(pending.length,2);dom.window.close();
});

test('Load more replaces arrow paging and keeps server pages and retained options bounded',async()=>{
    const calls=[];const {dom,d}=await setup(loan,async url=>{const page=Number(new URL(url,'http://localhost').searchParams.get('page'));calls.push(page);return response(Array.from({length:26},(_,n)=>({id:'C'+(page*25+n+1),label:'Client '+(page*25+n+1)})));});
    const more=d.querySelector('.neo-select-more');assert.equal(more.hidden,false);assert.equal(d.querySelector('.loan-choice-controls'),null);
    for(let page=1;page<=5;page++){more.click();await tick();}
    assert.deepEqual(calls,[0,1,2,3,4,5]);assert.ok(d.querySelector('select').options.length<=102);assert.equal(d.querySelector('select').value,'C1');dom.window.close();
});

test('body-mounted menus fit the viewport and are removed with dynamic controls',async()=>{
    const {dom,w,d}=await setup(local);const button=d.querySelector('.neo-select-button');button.getBoundingClientRect=()=>({top:730,bottom:762,left:10,width:320});
    button.click();const menu=d.querySelector('.neo-select-menu');assert.ok(Number.parseFloat(menu.style.top)<730);assert.equal(menu.style.width,'320px');
    d.querySelector('form').remove();await tick();assert.equal(d.querySelector('.neo-select-menu'),null);dom.window.close();
});


test('product lookups retain tenure metadata when the saved selection returns in results',async()=>{
    const html=loan.replace('data-category="clients"','data-category="products"');
    const {dom,d}=await setup(html,async()=>response([{id:'C1',label:'Day loan',tenureUnit:'DAYS'}]));
    assert.equal(d.querySelector('select').value,'C1');
    assert.equal(d.querySelector('select').selectedOptions[0].dataset.tenureUnit,'DAYS');
    dom.window.close();
});

test('manual activity choice survives remote searching and remains selectable alongside All',async()=>{
 const markup=loan.replace('<option value="">Select an option</option>','<option value="" data-empty-option="true">All activities</option><option value="UNASSIGNED" data-choice-pinned="true">Unassigned / manual</option>');
 const {dom,w,d,advance}=await setup(markup,async()=>response([{id:'C1',label:'Configured activity'}]));
 try{
  const select=d.querySelector('select');d.querySelector('.neo-select-button').click();
  [...d.querySelectorAll('.neo-select-option')].find(o=>o.textContent.includes('Unassigned / manual')).click();assert.equal(select.value,'UNASSIGNED');
  d.querySelector('.neo-select-button').click();const search=d.querySelector('.neo-select-search input');search.value='configured';search.dispatchEvent(new w.Event('input'));advance(350);await tick();
  assert.equal(select.value,'UNASSIGNED');assert.equal([...select.options].filter(o=>o.value==='UNASSIGNED').length,1);
  search.value='';search.dispatchEvent(new w.Event('input'));advance(350);await tick();
  [...d.querySelectorAll('.neo-select-option')].find(o=>o.textContent.includes('All activities')).click();assert.equal(select.value,'');
 }finally{dom.window.close();}
});

test('payment-account setup guidance differs from a search with no matches',async()=>{
    const html=`<form><div data-loan-choice data-category="money" data-choice-url="/disbursement/loan/posting-accounts/money"><label for="money">Payment account</label><select id="money" data-choice-select data-empty-message="Ask your accountant to check the cash group"><option value="">Choose</option></select><span data-choice-error data-error="Lookup unavailable" data-search-label="Search accounts"></span></div></form>`;
    const {dom,w,d,advance}=await setup(html,async()=>response([]));await tick();
    d.querySelector('.neo-select-button').click();await tick();
    assert.equal(d.querySelector('.neo-select-empty').textContent,'Ask your accountant to check the cash group');
    const search=d.querySelector('.neo-select-search input');search.value='missing';search.dispatchEvent(new w.Event('input'));advance(350);await tick();
    assert.equal(d.querySelector('.neo-select-empty').textContent,'No matching options.');dom.window.close();
});

test('a failed account lookup shows its error in the menu and reopening recovers the real options',async()=>{
    let fail=true;
    const html=`<form><input name="_csrf" value="fixture"><div data-loan-choice data-category="money" data-choice-url="/disbursement/loan/posting-accounts/money"><label for="money">Payment account</label><select id="money" name="moneyAccountId" data-choice-select><option value="">Choose</option></select><span data-choice-error data-error="Lookup unavailable" data-search-label="Search accounts"></span></div></form>`;
    const {dom,d}=await setup(html,async()=>fail?{ok:false,redirected:false}:response([{id:'bank',label:'111001 - Bank'}]));await tick();
    d.querySelector('.neo-select-button').click();await tick();
    assert.equal(d.querySelector('.neo-select-empty[role="alert"]').textContent,'Lookup unavailable');
    d.querySelector('.neo-select-button').click();fail=false;d.querySelector('.neo-select-button').click();await tick();await tick();
    assert.deepEqual(labels(d),['111001 - Bank']);
    d.querySelector('.neo-select-option').click();assert.equal(d.querySelector('select').value,'bank');
    assert.equal(d.querySelector('[name="_csrf"]').value,'fixture');dom.window.close();
});
