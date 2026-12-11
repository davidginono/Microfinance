const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const {JSDOM} = require('jsdom');

test('shared confirmation does not lock the accepted teller submission',()=>{
  const dom=new JSDOM('<form data-loan-form><button type="submit">Disburse</button></form>',{runScripts:'outside-only'});
  const w=dom.window,form=w.document.querySelector('form');let confirmed=false;
  w.document.addEventListener('submit',event=>{if(!confirmed)event.preventDefault();});
  w.eval(fs.readFileSync('src/main/resources/static/js/loan-recording.js','utf8'));
  assert.equal(form.dispatchEvent(new w.Event('submit',{bubbles:true,cancelable:true})),false);
  confirmed=true;
  assert.equal(form.dispatchEvent(new w.Event('submit',{bubbles:true,cancelable:true})),true);
  assert.equal(form.dispatchEvent(new w.Event('submit',{bubbles:true,cancelable:true})),false);
  dom.window.close();
});

test('OTP validation can cancel a submission without locking the later verified submission',()=>{
  const dom=new JSDOM('<form data-loan-form><button type="submit">Disburse</button></form>',{runScripts:'outside-only'});
  const w=dom.window,form=w.document.querySelector('form');let verified=false;
  form.addEventListener('submit',event=>{if(!verified)event.preventDefault();});
  w.eval(fs.readFileSync('src/main/resources/static/js/loan-recording.js','utf8'));
  assert.equal(form.dispatchEvent(new w.Event('submit',{bubbles:true,cancelable:true})),false);
  verified=true;
  assert.equal(form.dispatchEvent(new w.Event('submit',{bubbles:true,cancelable:true})),true);
  assert.equal(form.dispatchEvent(new w.Event('submit',{bubbles:true,cancelable:true})),false);
  dom.window.close();
});

test('posted transactions export uses the chosen loan and keeps the full history',()=>{
  const url='http://localhost/finance/client-ledgers/client';
  const dom=new JSDOM(`<section data-loan-statement-base="/finance/client-ledgers/client">
    <a data-loan-statement-format="print">Print</a><a data-loan-statement-format="pdf">PDF</a>
    <form><input type="hidden" name="page" value="0">
      <input type="date" name="from" value="2026-11-01">
      <input type="date" name="through" value="2026-11-30" data-range-error="Date range is invalid">
      <select name="loanId"><option value="">All</option><option value="loan-1">1</option></select>
      <a data-table-query-for="client-statement-movements" href="?page=0">Clear</a>
    </form></section>`,{runScripts:'outside-only',url});
  const w=dom.window,d=w.document,form=d.querySelector('form');
  const links=[...d.querySelectorAll('[data-loan-statement-format]')];
  w.eval(fs.readFileSync('src/main/resources/static/js/loan-recording.js','utf8'));
  assert.ok(links.every(link=>link.getAttribute('aria-disabled')==='true' && !link.hasAttribute('href')));
  form.elements.loanId.value='loan-1';
  form.elements.loanId.dispatchEvent(new w.Event('change',{bubbles:true}));
  assert.deepEqual(links.map(link=>link.href),[url+'/loans/loan-1/statement/print',url+'/loans/loan-1/statement/pdf']);
  form.elements.through.value='2026-10-01';
  form.elements.through.dispatchEvent(new w.Event('input',{bubbles:true}));
  assert.equal(form.elements.through.validationMessage,'Date range is invalid');
  w.history.replaceState({},'',url+'?page=2');
  d.dispatchEvent(new w.Event('resource-table:query'));
  assert.equal(form.elements.page.value,'2');
  assert.equal(new URL(form.querySelector('[data-table-query-for]').href).searchParams.get('page'),'2');
  form.elements.loanId.value='';
  d.querySelector('section').dispatchEvent(new w.Event('resource-table:updated'));
  assert.ok(links.every(link=>link.getAttribute('aria-disabled')==='true' && !link.hasAttribute('href')));
  dom.window.close();
});

test('staff posting lookups use the scoped review endpoint and preserve the chosen account',async()=>{
  const dom=new JSDOM(`<form data-loan-form><div data-loan-choice data-category="money" data-choice-url="/disbursement/loan-applications/scoped-loan/posting-accounts/money"><select data-choice-select><option value="">Choose</option><option value="account" selected>Cash account</option></select><span data-choice-error data-search-label="Search accounts" data-error="Lookup failed"></span></div></form>`,{runScripts:'outside-only',url:'http://localhost/disbursement/loan-applications/scoped-loan'});
  const w=dom.window,input=w.document.createElement('input'),more=w.document.createElement('button');let requested;
  w.NeoSelect={search:()=>({input,more,setLoading:()=>{},setError:()=>{}})};w.AppSearch={bind:()=>({cancel:()=>{}})};
  w.fetch=async url=>{requested=url;return {ok:true,redirected:false,json:async()=>[{id:'account',label:'101 - Teller cash'}]};};
  w.eval(fs.readFileSync('src/main/resources/static/js/loan-recording.js','utf8'));
  await new Promise(resolve=>setImmediate(resolve));
  assert.equal(requested,'/disbursement/loan-applications/scoped-loan/posting-accounts/money?search=&page=0');
  assert.equal(w.document.querySelector('select').value,'account');assert.equal(w.document.querySelector('select').selectedOptions[0].textContent,'101 - Teller cash');
  dom.window.close();
});

function fixture(withCharges=false) {
  const dom = new JSDOM(`<html lang="en"><form data-loan-form>
    <input name="_csrf" value="token"><select id="loanMode" name="loanMode"><option>CONFIGURED</option><option>CUSTOM</option></select>
    <div data-configured-product><select id="productId" name="productId"><option value="product" data-tenure-unit="MONTHS" data-minimum-amount="1000.00" data-maximum-amount="9007199254740991.01" data-minimum-tenure="3" data-maximum-tenure="24">Business loan</option><option value="daily-product" data-tenure-unit="DAYS" data-minimum-amount="500.00" data-maximum-amount="5000.00" data-minimum-tenure="7" data-maximum-tenure="30">Day loan</option><option value="yearly-product" data-tenure-unit="YEARS">Year loan</option><option value="weekly-product" data-tenure-unit="WEEKS" data-minimum-tenure="2" data-maximum-tenure="8">Week loan</option></select></div>
    <p data-open-period hidden><span></span></p><label><input id="monthlyPrincipalMinimum" name="monthlyPrincipalMinimum"></label><input id="principal" name="principal"><small data-product-amount-limits data-unavailable="Unavailable" hidden><span data-limit-min></span> to <span data-limit-max></span></small><label data-tenure-type><select id="tenureUnit" name="tenureUnit"><option value=""></option><option>DAYS</option><option>WEEKS</option><option>BIWEEKS</option><option>MONTHS</option><option>YEARS</option></select></label>
    <label data-tenure-number><span data-tenure-label data-empty="Number of" data-days="Number of days" data-weeks="Number of weeks" data-months="Number of months" data-years="Number of years"></span><input id="tenureValue" name="tenureValue"><small data-product-tenure-limits hidden><span data-limit-min></span> to <span data-limit-max></span> <span data-limit-unit></span></small></label>
    <div data-custom-terms><select id="customMethod" name="customMethod"><option value="FLAT_RATE">Flat rate</option><option value="REDUCING_BALANCE">Reducing balance</option></select><select id="interestEntry" name="interestEntry"><option value="PERCENTAGE">PERCENTAGE</option><option value="AMOUNT">AMOUNT</option></select>
    <label data-custom-percentage><input id="interestPercent" name="interestPercent"></label>
    <label data-custom-percentage><select id="interestBasis" name="interestBasis"><option value="WHOLE_LOAN">For the whole loan</option><option value="ANNUAL">Annual rate</option></select><small data-reducing-terms-note hidden>Reducing balance uses an annual percentage. For whole-loan interest, select Flat rate.</small></label>
    <label data-custom-amount><input id="interestAmount" name="interestAmount"></label><select id="customFrequency" name="customFrequency"><option value="MONTHLY">Monthly</option><option value="WEEKLY">Weekly</option><option value="BIWEEKLY">Bi-weekly</option></select></div>
    <div data-interest-preview data-error="Check the loan terms" data-days="Days" data-weeks="Weeks" data-months="Months" data-years="Years"><span data-interest-spinner hidden><span class="app-loading-spinner" data-loading-size="small"></span></span><output data-interest-value></output><p data-interest-description></p></div>
    <section data-schedule-preview hidden><span data-schedule-summary data-biweekly="Bi-weekly" data-biweekly-period="Installment {0}" data-monthly="Monthly" data-weekly="Weekly" data-monthly-period="Month {0}" data-weekly-period="Week {0}"></span><table><tbody data-schedule-rows></tbody><tfoot><tr><td data-schedule-principal-total></td><td data-schedule-interest-total></td></tr></tfoot></table></section>
    ${withCharges ? '<section data-charge-preview data-custom-allowed="true"><h2>Charges<span data-charge-loading data-ui-loading-region hidden></span></h2><div data-charge-kind="APPLICATION"><input name="customApplicationCharge" data-charge-amount></div></section><p data-charge-error hidden></p>' : ''}
    <fieldset data-penalty-agreement disabled hidden><input name="penaltyPolicy"><p data-penalty-summary></p>
      <select name="penaltyAgreed"><option></option><option>true</option><option>false</option></select>
      <div id="penaltyEvidence"><input name="penaltyReference"><input name="penaltyClause">
        <input type="checkbox" name="penaltyPdf"><p data-penalty-upload hidden></p></div>
    </fieldset>
    <button name="action" value="save">Save</button><button disabled>Restricted</button>
  </form></html>`, {runScripts:'outside-only',url:'http://localhost/finance/loan-records/new'});
  const w=dom.window, timers=new Map(), requests=[];let next=0;
  w.document.body.dataset.navigationRetry='Retry';
  w.setTimeout=fn=>{timers.set(++next,fn);return next;};w.clearTimeout=id=>timers.delete(id);
  w.fetch=(url,options)=>new Promise(resolve=>requests.push({url,options,resolve}));
  if(withCharges)w.eval(fs.readFileSync('src/main/resources/static/js/ui-loading.js','utf8'));
  w.eval(fs.readFileSync('src/main/resources/static/js/loan-recording.js','utf8'));
  if(withCharges)w.eval(fs.readFileSync('src/main/resources/static/js/loan-charges.js','utf8'));
  const set=(id,value)=>{w.document.getElementById(id).value=value;w.document.getElementById(id).dispatchEvent(new w.Event('change',{bubbles:true}));};
  const run=()=>{const fn=[...timers.values()].at(-1);timers.clear();return fn();};
  const respond=(index,interest,ok=true,schedule=[],method='FLAT_RATE',frequency='MONTHLY',scheduleTotals={principal:'0.00',interest})=>requests[index].resolve({ok,redirected:false,json:async()=>ok?{interest,method,product:'Business loan',tenureUnit:'MONTHS',tenureValue:6,frequency,schedule,scheduleTotals}:{error:'Invalid loan terms'}});
  return {w,set,run,respond,requests,dom};
}

test('open-ended bi-weekly minimum replaces the term and sends the entered principal minimum',async()=>{
  const {w,set,run,requests,dom}=fixture();
  const d=w.document,product=d.getElementById('productId');
  product.selectedOptions[0].dataset.monthlyMinimum='true';
  product.selectedOptions[0].dataset.repaymentFrequency='BIWEEKLY';
  set('productId',product.value);set('principal','1000');set('monthlyPrincipalMinimum','100');
  assert.equal(d.getElementById('monthlyPrincipalMinimum').required,true);
  assert.equal(d.querySelector('[data-open-period] span').textContent,'Bi-weekly');
  assert.equal(d.getElementById('tenureValue').disabled,true);
  const pending=run();
  assert.equal(requests[0].options.body.get('monthlyPrincipalMinimum'),'100');
  assert.equal(requests[0].options.body.has('tenureValue'),false);
  requests[0].resolve({ok:true,json:async()=>({installment:'120.00',ratePercent:'24',schedule:[],tenureUnit:'OPEN',frequency:'BIWEEKLY'})});
  await pending;
  set('productId','daily-product');
  assert.equal(d.getElementById('monthlyPrincipalMinimum').disabled,true);
  assert.equal(d.getElementById('tenureValue').disabled,false);
  dom.window.close();
});

test('progressive tenure, custom modes and percentage basis send only active fields',async()=>{
  const {w,set,run,respond,requests,dom}=fixture();const d=w.document;
  assert.equal(d.querySelector('[data-tenure-type]').hidden,true);
  set('loanMode','CUSTOM');set('tenureUnit','DAYS');set('tenureValue','14');assert.equal(d.getElementById('tenureValue').disabled,false);assert.equal(d.getElementById('tenureValue').max,'18250');
  set('loanMode','CUSTOM');set('interestBasis','ANNUAL');set('interestPercent','12');set('principal','1000');
  const spinner=d.querySelector('[data-interest-spinner]');assert.equal(spinner.hidden,true);
  const calculation=run();assert.equal(spinner.hidden,false);assert.equal(d.querySelector('[data-interest-preview]').getAttribute('aria-busy'),'true');
  assert.equal(requests[0].options.body.get('productId'),null);assert.equal(requests[0].options.body.get('_csrf'),'token');assert.equal(requests[0].options.body.get('interestBasis'),'ANNUAL');
  respond(0,'60.00');await calculation;assert.equal(d.querySelector('[data-interest-value]').textContent,'60.00');assert.equal(spinner.hidden,true);
  set('interestEntry','AMOUNT');set('interestAmount','17.03');const amount=run();assert.equal(requests[1].options.body.get('interestPercent'),null);assert.equal(requests[1].options.body.get('interestAmount'),'17.03');respond(1,'17.03');await amount;
  assert.equal(d.querySelector('[data-interest-value]').textContent,'17.03');dom.window.close();
});

test('stale quotes cannot overwrite the latest amount and failures end the spinner',async()=>{
  const {w,set,run,respond,requests,dom}=fixture();set('tenureUnit','MONTHS');set('tenureValue','6');set('principal','1000');const first=run();set('principal','2000');const second=run();
  assert.equal(requests[0].options.signal.aborted,true);respond(0,'100.00');await first;assert.equal(w.document.querySelector('[data-interest-spinner]').hidden,false);
  respond(1,'200.00');await second;assert.equal(w.document.querySelector('[data-interest-value]').textContent,'200.00');
  set('principal','3000');const failed=run();respond(2,null,false);await failed;
  assert.equal(w.document.querySelector('[data-interest-description]').textContent,'Invalid loan terms');assert.equal(w.document.querySelector('[data-interest-spinner]').hidden,true);
  dom.window.close();
});

test('decimal interest strings retain exact cents when displayed',async()=>{
  const {w,set,run,respond,dom}=fixture();set('tenureUnit','MONTHS');set('tenureValue','6');set('principal','1000');const pending=run();respond(0,'9007199254740991.01');await pending;
  assert.equal(w.document.querySelector('[data-interest-value]').textContent,'9,007,199,254,740,991.01');dom.window.close();
});

test('schedule and interest stay visible during refresh and clear on error',async()=>{
  const {w,set,run,respond,dom}=fixture();const d=w.document,preview=d.querySelector('[data-schedule-preview]');
  set('tenureUnit','MONTHS');set('tenureValue','6');set('principal','1000');const pending=run();
  assert.equal(preview.hidden,true);
  respond(0,'17.03',true,[{number:1,principal:'9007199254740991.01',interest:'17.03',amount:'9007199254741008.04',beginningBalance:'9007199254741008.04',endingBalance:'0.00'}]);await pending;
  assert.equal(preview.hidden,false);
  assert.equal(d.querySelector('[data-schedule-summary]').textContent,'Monthly · 6 Months');
  assert.deepEqual([...d.querySelectorAll('[data-schedule-rows] td')].map(cell=>cell.textContent),['1','Month 1','9,007,199,254,741,008.04','9,007,199,254,741,008.04','9,007,199,254,740,991.01','17.03','0.00']);
  set('tenureValue','12');
  assert.equal(preview.hidden,false);assert.equal(d.querySelector('[data-schedule-rows]').children.length,1);
  assert.equal(d.querySelector('[data-interest-value]').textContent,'17.03');
  assert.equal(d.querySelector('[data-interest-preview]').getAttribute('aria-busy'),'false');
  const failed=run();assert.equal(d.querySelector('[data-interest-preview]').getAttribute('aria-busy'),'true');
  respond(1,null,false);await failed;assert.equal(preview.hidden,true);
  dom.window.close();
});

test('incomplete configuration does not request a misleading default schedule',()=>{
  const {set,requests,dom}=fixture();set('principal','1000');set('loanMode','CUSTOM');
  assert.equal(requests.length,0);assert.equal(dom.window.document.querySelector('[data-schedule-preview]').hidden,true);
  dom.window.close();
});

test('weekly estimates use localized repayment periods and principal-plus-interest balances',async()=>{
  const {w,set,run,respond,dom}=fixture();set('productId','daily-product');set('tenureValue','9');set('principal','10000');
  w.document.querySelector('[data-schedule-summary]').dataset.weeklyPeriod='Wiki {0}';
  const pending=run();respond(0,'183.45',true,[
    {number:1,beginningBalance:'10183.45',amount:'5091.73',principal:'4969.68',interest:'122.05',endingBalance:'5091.72'},
    {number:2,beginningBalance:'5091.72',amount:'5091.72',principal:'5030.32',interest:'61.40',endingBalance:'0.00'}
  ],'REDUCING_BALANCE','WEEKLY',{principal:'10000.00',interest:'183.45'});await pending;
  const rows=[...w.document.querySelectorAll('[data-schedule-rows] tr')].map(row=>[...row.cells].map(cell=>cell.textContent));
  assert.deepEqual(rows,[['1','Wiki 1','10,183.45','5,091.73','4,969.68','122.05','5,091.72'],['2','Wiki 2','5,091.72','5,091.72','5,030.32','61.40','0.00']]);
  assert.equal(w.document.querySelector('[data-schedule-principal-total]').textContent,'10,000.00');
  assert.equal(w.document.querySelector('[data-schedule-interest-total]').textContent,'183.45');
  dom.window.close();
});

test('reducing balance accepts either percentage basis and configured loans hide custom terms',async()=>{
  const {w,set,run,respond,requests,dom}=fixture();const d=w.document;
  set('loanMode','CUSTOM');set('tenureUnit','MONTHS');set('tenureValue','6');set('interestPercent','12');set('principal','1000');set('customMethod','REDUCING_BALANCE');
  assert.equal(d.getElementById('interestBasis').value,'WHOLE_LOAN');assert.equal(d.getElementById('interestEntry').value,'PERCENTAGE');
  assert.equal(d.querySelector('#interestEntry option[value="AMOUNT"]').disabled,true);
  assert.equal(d.querySelector('#interestBasis option[value="WHOLE_LOAN"]').disabled,false);
  assert.equal(d.querySelector('[data-reducing-terms-note]').hidden,false);
  const reducing=run();assert.equal(requests[0].options.body.get('customMethod'),'REDUCING_BALANCE');assert.equal(requests[0].options.body.get('interestBasis'),'WHOLE_LOAN');respond(0,'71.16',true,[],'REDUCING_BALANCE');await reducing;
  set('interestBasis','ANNUAL');assert.equal(d.getElementById('interestBasis').value,'ANNUAL');assert.equal(d.querySelector('[data-reducing-terms-note]').hidden,true);
  set('interestBasis','WHOLE_LOAN');assert.equal(d.getElementById('interestBasis').value,'WHOLE_LOAN');
  set('customMethod','FLAT_RATE');assert.equal(d.querySelector('#interestEntry option[value="AMOUNT"]').disabled,false);
  assert.equal(d.querySelector('#interestBasis option[value="WHOLE_LOAN"]').disabled,false);
  assert.equal(d.querySelector('[data-reducing-terms-note]').hidden,true);
  set('interestBasis','WHOLE_LOAN');const whole=run();assert.equal(requests[1].options.body.get('interestBasis'),'WHOLE_LOAN');respond(1,'120.00');await whole;
  set('loanMode','CONFIGURED');const configured=run();assert.equal(requests[2].options.body.get('customMethod'),null);respond(2,'50.00');await configured;
  assert.equal(d.querySelector('[data-custom-terms]').hidden,true);
  assert.equal(d.querySelector('[data-interest-value]').textContent,'50.00');dom.window.close();
});

test('tenure labels follow the selected unit in both loan modes and use localized text',()=>{
  const {w,set,dom}=fixture();const d=w.document,label=d.querySelector('[data-tenure-label]');
  for(const mode of ['CONFIGURED','CUSTOM']) {
    set('loanMode',mode);
    for(const [unit,text] of [['DAYS','Number of days'],['MONTHS','Number of months'],['YEARS','Number of years']]) {
      if(mode==='CONFIGURED')set('productId',unit==='DAYS'?'daily-product':unit==='YEARS'?'yearly-product':'product');
      else set('tenureUnit',unit);
      assert.equal(label.textContent,text);
      assert.equal(d.querySelector('[data-tenure-number]').hidden,false);
    }
  }
  label.dataset.days='Idadi ya siku';set('tenureUnit','DAYS');assert.equal(label.textContent,'Idadi ya siku');
  set('tenureUnit','');assert.equal(d.querySelector('[data-tenure-number]').hidden,true);
  dom.window.close();
});


test('configured products supply hidden tenure units while customised loans keep the selector',async()=>{
  const {w,set,run,respond,requests,dom}=fixture();const d=w.document,unit=d.getElementById('tenureUnit'),box=d.querySelector('[data-tenure-type]');
  assert.equal(box.hidden,true);assert.equal(unit.disabled,false);assert.equal(unit.required,false);
  set('tenureValue','6');set('principal','1000');const monthly=run();
  assert.equal(requests[0].options.body.get('tenureUnit'),'MONTHS');respond(0,'60.00');await monthly;
  set('productId','daily-product');assert.equal(unit.value,'DAYS');assert.equal(box.hidden,true);
  assert.equal(d.getElementById('tenureValue').value,'');assert.equal(d.querySelector('[data-tenure-label]').textContent,'Number of days');
  set('tenureValue','14');const daily=run();assert.equal(requests[1].options.body.get('tenureUnit'),'DAYS');respond(1,'12.00');await daily;
  set('loanMode','CUSTOM');assert.equal(box.hidden,false);assert.equal(unit.required,true);
  set('tenureUnit','YEARS');assert.equal(d.querySelector('[data-tenure-label]').textContent,'Number of years');
  set('loanMode','CONFIGURED');assert.equal(box.hidden,true);assert.equal(unit.value,'DAYS');
  set('productId','');assert.equal(unit.value,'');assert.equal(d.querySelector('[data-tenure-number]').hidden,true);
  dom.window.close();
});


test('weekly products use their unit and range and customised weeks require weekly payments',()=>{
  const {w,set,dom}=fixture();
  const document=w.document, duration=document.querySelector('#tenureValue');
  set('tenureValue','6');
  set('productId','weekly-product');
  assert.equal(document.querySelector('[data-tenure-type]').hidden,true);
  assert.equal(document.querySelector('#tenureUnit').value,'WEEKS');
  assert.equal(document.querySelector('[data-tenure-label]').textContent,'Number of weeks');
  assert.equal(duration.value,'');
  assert.equal(duration.min,'2');
  assert.equal(duration.max,'8');
  set('loanMode','CUSTOM');
  const frequency=document.querySelector('#customFrequency');
  assert.equal(frequency.value,'WEEKLY');
  assert.equal(frequency.options[0].disabled,true);
  set('tenureUnit','BIWEEKS');
  assert.equal(frequency.value,'BIWEEKLY');
  assert.equal(frequency.options[1].disabled,true);
  set('tenureUnit','MONTHS');
  assert.equal(frequency.options[0].disabled,false);
  dom.window.close();
});

test('configured amount and tenure limits follow product selection and hide for customised or empty selections',()=>{
  const {w,set,dom}=fixture(),d=w.document;
  const amount=d.querySelector('[data-product-amount-limits]'),tenure=d.querySelector('[data-product-tenure-limits]');
  assert.equal(amount.hidden,false);assert.equal(amount.textContent,'1,000.00 to 9,007,199,254,740,991.01');
  assert.equal(tenure.textContent,'3 to 24 Months');
  set('productId','daily-product');
  assert.equal(amount.textContent,'500.00 to 5,000.00');assert.equal(tenure.textContent,'7 to 30 Days');
  d.querySelector('[data-interest-preview]').dataset.days='Siku';set('tenureValue','10');
  assert.equal(tenure.textContent,'7 to 30 Siku');
  set('loanMode','CUSTOM');assert.equal(amount.hidden,true);assert.equal(tenure.hidden,true);
  set('loanMode','CONFIGURED');assert.equal(amount.hidden,false);assert.equal(tenure.hidden,false);
  set('productId','');assert.equal(amount.hidden,true);assert.equal(tenure.hidden,true);
  dom.window.close();
});

test('product lookup preserves exact decimal limits and updates a retained selection with the same tenure unit',async()=>{
  const dom=new JSDOM(`<div data-loan-choice data-category="products"><select data-choice-select><option value="product" data-tenure-unit="MONTHS" selected>Selected product</option></select><span data-choice-error data-search-label="Search products" data-error="Lookup failed"></span></div>`,{runScripts:'outside-only',url:'http://localhost/finance/loan-records/new'});
  const w=dom.window,input=w.document.createElement('input'),more=w.document.createElement('button'),select=w.document.querySelector('select');let changes=0;
  select.addEventListener('change',()=>changes++);
  w.NeoSelect={search:()=>({input,more,setLoading:()=>{},setError:()=>{}})};w.AppSearch={bind:()=>({cancel:()=>{}})};
  w.fetch=async()=>({ok:true,redirected:false,json:async()=>[{id:'product',label:'Business loan',tenureUnit:'MONTHS',minimumAmount:'1000.00',maximumAmount:'9007199254740991.01',minimumTenure:3,maximumTenure:24}]});
  w.eval(fs.readFileSync('src/main/resources/static/js/loan-recording.js','utf8'));
  await new Promise(resolve=>setImmediate(resolve));
  assert.equal(select.value,'product');assert.equal(select.selectedOptions[0].dataset.maximumAmount,'9007199254740991.01');
  assert.equal(select.selectedOptions[0].dataset.minimumTenure,'3');assert.equal(changes,1);
  dom.window.close();
});

test('Charges stays idle for incomplete terms and clears an interrupted quote without showing stale results',async()=>{
  const {w,set,run,respond,requests,dom}=fixture(true),d=w.document,region=d.querySelector('[data-charge-preview]');
  try{
    await new Promise(resolve=>w.addEventListener('load',resolve,{once:true}));
    const flush=()=>new Promise(resolve=>setImmediate(resolve));
    assert.equal(requests.length,0);assert.notEqual(region.getAttribute('aria-busy'),'true');assert.equal(region.querySelector('.app-loading-spinner'),null);
    set('principal','1000');await flush();assert.equal(requests.length,0);assert.equal(region.querySelector('.app-loading-spinner'),null);
    set('tenureValue','6');await flush();assert.equal(requests.length,0);assert.equal(region.querySelector('.app-loading-spinner'),null);
    const calculation=run();await flush();assert.equal(requests.length,1);assert.equal(region.querySelectorAll('.app-loading-spinner').length,1);assert.equal(region.querySelector('[data-charge-loading] .app-loading-spinner').dataset.loadingSize,'small');
    set('principal','');await flush();assert.equal(requests[0].options.signal.aborted,true);assert.equal(region.getAttribute('aria-busy'),'false');assert.equal(region.querySelector('.app-loading-spinner'),null);
    respond(0,'100.00');await calculation;await flush();assert.equal(region.querySelector('.app-loading-spinner'),null);assert.equal(d.querySelector('[data-interest-value]').textContent,'—');
  }finally{dom.window.close();}
});

test('Charges finishes loading on success, failure and cached-page restoration',async()=>{
  const {w,set,run,respond,requests,dom}=fixture(true),d=w.document,region=d.querySelector('[data-charge-preview]');
  try{
    await new Promise(resolve=>w.addEventListener('load',resolve,{once:true}));
    const flush=()=>new Promise(resolve=>setImmediate(resolve));
    set('tenureValue','6');set('principal','1000');let calculation=run();await flush();assert.equal(region.getAttribute('aria-busy'),'true');
    requests[0].resolve({ok:true,redirected:false,json:async()=>({interest:'100.00',product:'Business loan',tenureValue:6,tenureUnit:'MONTHS',charges:{terms:[{code:'APPLICATION',amount:'10.50',percentage:''}]}})});
    await calculation;await flush();assert.equal(region.querySelector('[data-charge-amount]').value,'10.50');assert.equal(region.querySelector('.app-loading-spinner'),null);
    set('principal','2000');calculation=run();respond(1,'0',false);await calculation;await flush();assert.equal(d.querySelector('[data-interest-description]').textContent,'Invalid loan terms');assert.equal(d.querySelector('[data-charge-error]').hidden,true);assert.equal(region.querySelector('[data-ui-loading-error]'),null);assert.equal(region.querySelector('.app-loading-spinner'),null);
    d.querySelector('form').dispatchEvent(new w.Event('loan:quote-retry'));calculation=run();assert.equal(requests[2].options.body.get('principal'),'2000');respond(2,'200.00');await calculation;await flush();assert.equal(region.querySelector('[data-ui-loading-error]'),null);
    set('principal','3000');calculation=run();await flush();w.dispatchEvent(new w.Event('pagehide'));await flush();
    assert.equal(requests[3].options.signal.aborted,true);assert.equal(region.getAttribute('aria-busy'),'false');assert.equal(region.querySelector('.app-loading-spinner'),null);
    set('principal','');w.dispatchEvent(new w.PageTransitionEvent('pageshow',{persisted:true}));await flush();assert.equal(region.querySelector('.app-loading-spinner'),null);
    respond(3,'300.00');await calculation;assert.equal(d.querySelector('[data-interest-value]').textContent,'—');
  }finally{dom.window.close();}
});

const recordingStepError = '<p data-recording-step-error role="alert" tabindex="-1" hidden></p>';

test('the recording wizard validates each step and preserves fields and uploads', async () => {
  const source = require('node:fs').readFileSync('src/main/resources/static/js/loan-recording-evidence.js','utf8');
  const dom = new JSDOM(`<form><input type="hidden" name="_csrf" value="test-token"><select name="clientId"></select><input name="loanMode" value="CUSTOM"><input name="productId">
    <div data-recording-evidence data-validate-url="/finance/loan-recording/validate-step">
      <nav data-recording-steps hidden><ol>
        <li><button type="button" data-recording-step-button aria-controls="recording-panel-loan">Loan details</button></li>
        <li><button type="button" data-recording-step-button aria-controls="recording-panel-guarantors">Guarantors</button></li>
        <li><button type="button" data-recording-step-button aria-controls="recording-panel-collateral">Collateral</button></li>
        <li><button type="button" data-recording-step-button aria-controls="recording-panel-attachments">Attachments</button></li>
      </ol></nav>
      <section id="recording-panel-loan" data-validation-step><h2 tabindex="-1" data-recording-step-heading>Loan details</h2><input name="purpose" required><div data-evidence-fields></div>${recordingStepError}</section>
      <section id="recording-panel-guarantors" data-validation-step><h2 tabindex="-1" data-recording-step-heading>Guarantors</h2>${recordingStepError}</section>
      <section id="recording-panel-collateral" data-validation-step><h2 tabindex="-1" data-recording-step-heading>Collateral</h2><div data-repeat-list="collateral"></div><button type="button" data-add-row="collateral">Add</button>${recordingStepError}</section>
      <section id="recording-panel-attachments" data-validation-step><h2 tabindex="-1" data-recording-step-heading>Attachments</h2><input type="file" name="attachments"><div data-evidence-documents></div>${recordingStepError}</section>
      <template data-row-template="collateral"><div data-repeat-row><div><label>Item</label><input data-field="itemName" required><input data-field="description"></div><div class="recording-row-photos"><label class="attachment-dropzone"><input type="file" data-row-photos><span class="attachment-dropzone-help">Choose a photo</span></label><div data-row-photo-list></div></div><div class="recording-item-actions"><button type="button" data-remove-row>Remove</button></div></div></template>
      <template data-evidence-document-template><div><span data-evidence-filename></span><label><input data-document-field="documentNames"></label><label><select data-document-field="documentTypes"><option>OTHER</option><option>COLLATERAL_PHOTO</option></select></label><label><select data-document-field="requiredAttachmentIds"><option value=""></option></select></label><button type="button" data-remove-upload>Remove</button></div></template>
      <div data-evidence-error hidden></div><div data-evidence-requirements></div>
    </div><button type="button" data-recording-previous hidden>Previous</button><button type="button" data-recording-next hidden>Next</button>
    <button type="submit" data-recording-submit>Save</button></form>`, {runScripts:'outside-only'});
  try {
    const w = dom.window, d = w.document, steps = d.querySelectorAll('[data-recording-step-button]');
    const next = d.querySelector('[data-recording-next]');
    const previous = d.querySelector('[data-recording-previous]');
    const save = d.querySelector('[data-recording-submit]');
    const input = d.querySelector('[type="file"]');
    const panel = step => d.getElementById('recording-panel-' + step);
    const settle = () => new Promise(resolve => setImmediate(resolve));
    const requests = [];
    Object.defineProperty(input,'files',{value:[],writable:true});
    w.DataTransfer = class {files=[]; items={add:file=>this.files.push(file)};};
    w.WorkspaceNavigation = {onReady:callback=>callback()};
    w.fetch = async (url, options) => {
      requests.push({url, ...options});
      return {status:204};
    };
    w.eval(source);
    assert.equal(steps[0].getAttribute('aria-current'),'step');
    assert.equal(steps[1].disabled,true);
    assert.equal(save.hidden,true);
    const purpose = d.querySelector('[name="purpose"]');
    let invalid = false;
    purpose.addEventListener('invalid', () => {invalid = true;});
    next.click();
    await settle();
    assert.equal(invalid,true);
    assert.equal(panel('loan').hidden,false);
    assert.equal(requests.length,0);
    purpose.value = 'Business stock';
    purpose.dispatchEvent(new w.KeyboardEvent('keydown',{key:'Enter',bubbles:true,cancelable:true}));
    await settle();
    assert.equal(steps[1].getAttribute('aria-current'),'step');
    next.click();
    await settle();
    assert.equal(steps[2].getAttribute('aria-current'),'step');
    assert.equal(d.querySelectorAll('[data-repeat-row]').length,1);
    assert.equal(d.querySelector('[data-field]').name,'');
    assert.equal(d.querySelector('[data-field]').required,false);
    next.click();
    await settle();
    assert.equal(steps[3].getAttribute('aria-current'),'step');
    previous.click();
    assert.ok(d.querySelector('[data-repeat-row] .recording-item-actions [data-add-row]'));
    d.querySelector('[data-field]').value = 'Motorcycle';
    d.querySelector('[data-field]').dispatchEvent(new w.Event('input',{bubbles:true}));
    d.querySelector('[data-add-row]').click();
    const first = d.querySelector('[data-remove-row]');
    first.click();
    assert.equal(d.querySelector('[data-field]').name,'');
    d.querySelector('[data-field]').value = 'Bicycle';
    d.querySelector('[data-field]').dispatchEvent(new w.Event('input',{bubbles:true}));
    assert.equal(d.querySelector('[data-field]').name,'applicationDetails.collateral[0].itemName');
    assert.equal(d.querySelector('[data-field]').required,true);
    next.click();
    await settle();
    assert.equal(steps[3].getAttribute('aria-current'),'step');
    assert.equal(save.hidden,false);
    assert.equal(next.hidden,true);
    const addFile = name => {
      input.files = [new w.File(['evidence'],name)];
      input.dispatchEvent(new w.Event('change',{bubbles:true}));
    };
    addFile('first.pdf'); addFile('second.pdf');
    d.querySelectorAll('[data-document-field="documentNames"]')[1].value = 'Signed form';
    d.querySelector('[data-remove-upload]').click();
    assert.deepEqual(Array.from(input.files,file=>file.name),['second.pdf']);
    const title = d.querySelector('[data-document-field="documentNames"]');
    assert.equal(title.name,'applicationDetails.documentNames[0]');
    assert.equal(title.value,'Signed form');
    previous.click();
    assert.equal(panel('attachments').hidden,true);
    assert.equal(d.querySelector('[data-field]').value,'Bicycle');
    assert.equal(d.activeElement,panel('collateral').querySelector('h2'));
    steps[0].click();
    assert.equal(panel('loan').hidden,false);
    assert.equal(purpose.value,'Business stock');
    panel('attachments').dispatchEvent(new w.Event('validation:reveal'));
    assert.equal(steps[3].getAttribute('aria-current'),'step');
    assert.deepEqual(Array.from(input.files,file=>file.name),['second.pdf']);
    let submitter;
    save.form.addEventListener('submit', event => {
      if (!event.defaultPrevented) submitter = event.submitter;
      event.preventDefault();
    });
    title.dispatchEvent(new w.KeyboardEvent('keydown',{key:'Enter',bubbles:true,cancelable:true}));
    assert.equal(submitter,undefined);
    await settle();
    assert.equal(submitter,save);
    assert.deepEqual(requests.map(({body}) => body.get('step')),['loan','guarantors','collateral','collateral','attachments']);
    assert.ok(requests.every(({url, method, body}) => url === '/finance/loan-recording/validate-step' && method === 'POST' && body.get('_csrf') === 'test-token'));
    assert.ok(requests.at(-1).body instanceof w.FormData);
    assert.equal(requests.at(-1).body.get(title.name),'Signed form');
    const photoPicker = d.querySelector('[data-row-photos]');
    Object.defineProperty(photoPicker,'files',{value:[],writable:true});
    photoPicker.files = [new w.File(['photo'],'bike.png',{type:'image/png'})];
    photoPicker.dispatchEvent(new w.Event('change',{bubbles:true}));
    assert.equal(d.querySelector('[data-row-photo-list] [data-document-field="documentTypes"]').value,'COLLATERAL_PHOTO');
    assert.equal(d.querySelector('[data-row-photo-list] [data-document-field="documentNames"]').value,'Bicycle - bike.png');
    assert.deepEqual(Array.from(input.files,file=>file.name),['second.pdf','bike.png']);
    photoPicker.files = [new w.File(['bad'],'script.svg',{type:'image/svg+xml'})];
    photoPicker.dispatchEvent(new w.Event('change',{bubbles:true}));
    assert.ok(d.querySelector('[data-photo-error]'));
    assert.equal(input.files.length,2);
    d.querySelector('[data-row-photo-list] [data-remove-upload]').click();
    assert.deepEqual(Array.from(input.files,file=>file.name),['second.pdf']);
    photoPicker.files = [new w.File(['photo'],'bike.jpg',{type:'image/jpeg'})];
    photoPicker.dispatchEvent(new w.Event('change',{bubbles:true}));
    d.querySelector('[data-remove-row]').click();
    assert.deepEqual(Array.from(input.files,file=>file.name),['second.pdf']);
    assert.equal(d.querySelector('[data-document-field="documentNames"]').name,'applicationDetails.documentNames[0]');
    assert.equal(d.querySelectorAll('[data-repeat-row]').length,1);
    assert.equal(d.querySelector('[data-field]').name,'');
    assert.equal(d.querySelector('[data-field]').required,false);
    d.querySelector('[data-add-row]').click();
    const second = d.querySelectorAll('[data-field=description]')[1];
    second.value = 'Needs a name';
    second.dispatchEvent(new w.Event('input',{bubbles:true}));
    assert.equal(second.name,'applicationDetails.collateral[0].description');
    assert.equal(d.querySelectorAll('[data-field=itemName]')[1].required,true);
    assert.equal(d.querySelector('[data-field]').name,'');
    assert.ok(d.querySelector('[data-repeat-row] .recording-item-actions [data-add-row]'));

  } finally {dom.window.close();}
});


test('typed guarantor names label photos and survive item reindexing', () => {
  const source = require('node:fs').readFileSync('src/main/resources/static/js/loan-recording-evidence.js','utf8');
  const row = '<div data-repeat-row><div><label>Name</label><input data-field="fullName" required></div><div class="recording-row-photos"><label class="attachment-dropzone"><input type="file" data-row-photos><span class="attachment-dropzone-help">Photo required</span></label></div><div class="recording-item-actions"><button type="button" data-remove-row>Remove</button></div><div data-row-photo-list></div></div>';
  const dom = new JSDOM(`<form><select name="clientId"></select><input name="loanMode" value="CUSTOM"><input name="productId">
    <div data-recording-evidence><nav data-recording-steps><ol><li><button type="button" data-recording-step-button aria-controls="recording-panel-guarantors">Guarantors</button></li></ol></nav>
      <section id="recording-panel-guarantors" data-validation-step><h2 data-recording-step-heading>Guarantors</h2><div data-repeat-list="guarantors"></div><button type="button" data-add-row="guarantors">Add</button>${recordingStepError}</section>
      <template data-row-template="guarantors">${row}</template><input type="file" name="attachments"><div data-evidence-documents></div>
      <template data-evidence-document-template><div><span data-evidence-filename></span><label><input data-document-field="documentNames" required></label><label><select data-document-field="documentTypes"><option>GUARANTOR_PHOTO</option></select></label><label><select data-document-field="requiredAttachmentIds"><option value=""></option></select></label><button type="button" data-remove-upload data-remove-label="Remove"></button></div></template>
      <div data-evidence-error></div><div data-evidence-requirements></div><div data-evidence-fields></div>
    </div><button type="button" data-recording-previous>Previous</button><button type="button" data-recording-next>Next</button><button type="submit" data-recording-submit>Save</button></form>`,{runScripts:'outside-only'});
  try {
    const w=dom.window,d=w.document,files=d.querySelector('[name=attachments]');
    Object.defineProperty(files,'files',{value:[],writable:true});
    w.DataTransfer=class {files=[];items={add:file=>this.files.push(file)};};
    w.WorkspaceNavigation={onReady:callback=>callback()};w.eval(source);
    const name=d.querySelector('[data-field=fullName]');name.value='Asha Example';name.dispatchEvent(new w.Event('input',{bubbles:true}));
    assert.equal(name.name,'applicationDetails.guarantors[0].fullName');
    const picker=d.querySelector('[data-row-photos]');
    Object.defineProperty(picker,'files',{value:[new w.File(['photo'],'guarantor.png',{type:'image/png'})],writable:true});
    picker.dispatchEvent(new w.Event('change',{bubbles:true}));
    const title=d.querySelector('[data-document-field=documentNames]');
    assert.equal(title.value,'Asha Example - guarantor.png');
    assert.equal(d.querySelector('[data-remove-upload]').getAttribute('aria-label'),'Remove guarantor.png');
    name.value='Asha Updated';name.dispatchEvent(new w.Event('input',{bubbles:true}));
    d.querySelector('form').dispatchEvent(new w.Event('submit',{cancelable:true}));
    assert.equal(title.value,'Asha Updated - guarantor.png');
    d.querySelector('[data-remove-row]').click();
    assert.equal(files.files.length,0);
    assert.equal(d.querySelector('[data-field=fullName]').name,'');
  } finally {dom.window.close();}
});

test('a penalty agreement follows the selected product and omits unused evidence',()=>{
  const {dom}=fixture(true);
  const w=dom.window,d=w.document,form=d.querySelector('form');
  const quote=policy=>form.dispatchEvent(new w.CustomEvent('loan:quote',{detail:{penalty:policy?{policy,summary:'TZS 10'}:null}}));
  const {penaltyAgreed,penaltyReference,penaltyPdf}=form.elements;
  const fields=()=>new w.FormData(form);
  try{
    assert.equal(fields().has('penaltyPolicy'),false);
    quote('10');
    assert.equal(fields().get('penaltyPolicy'),'10');
    assert.equal(d.querySelector('#penaltyEvidence').hidden,true);
    penaltyAgreed.value='true';penaltyAgreed.dispatchEvent(new w.Event('change'));
    penaltyReference.value='file.pdf';penaltyPdf.click();
    assert.equal(d.querySelector('[data-penalty-upload]').hidden,false);
    assert.equal(fields().get('penaltyReference'),'file.pdf');
    quote('10');assert.equal(penaltyReference.value,'file.pdf');
    penaltyAgreed.value='false';penaltyAgreed.dispatchEvent(new w.Event('change'));
    assert.equal(fields().has('penaltyReference'),false);
    quote('11');assert.equal(penaltyAgreed.value,'');assert.equal(penaltyReference.value,'');
    quote(null);assert.equal(fields().has('penaltyAgreed'),false);
  }finally{w.close();}
});
