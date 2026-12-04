const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const { JSDOM } = require('jsdom');

const script = fs.readFileSync('src/main/resources/static/js/disbursement-batch.js', 'utf8');

function fixture() {
  const dom = new JSDOM(`<div data-funding-queue data-batch-url="/disbursement/batches"
    data-retry="Try again" data-blocked="Check the loans" data-posted="Posted" data-first="First instalment">
    <button data-batch-open disabled>Disburse</button><button data-fee-open disabled>Record fee</button>
    <p data-batch-result hidden></p>
    <table><thead><tr><th><input type="checkbox" data-batch-all></th></tr></thead><tbody>
      <tr><td><input type="checkbox" data-batch-loan value="loan-1" data-fundable="true"></td></tr>
      <tr><td><input type="checkbox" data-batch-loan value="loan-2" data-fundable="true"></td></tr>
      <tr><td><input type="checkbox" data-batch-loan value="loan-3" data-fee-due="true" data-fees="APPLICATION"></td></tr>
      <tr hidden><td><input type="checkbox" data-batch-loan value="other" data-fundable="true"></td></tr>
    </tbody></table>
    <dialog data-batch-dialog><h2></h2><form>
      <input type="hidden" name="key" value="batch-key">
      <div data-funding-inputs><select name="account"><option value="cash">Cash</option></select>
        <input name="reference" value="NMB-12"></div>
      <label data-upfront-method><select name="fee"><option value="APPLICATION">Application</option></select></label>
      <label data-upfront-date><input type="date" name="feeDate"></label>
      <label data-funding-reason><input name="returnReason"></label>
      <p data-funding-error hidden></p><div data-funding-preview hidden>
        <span data-preview-date></span><span data-preview-account></span><span data-preview-count></span>
        <span data-preview-principal></span><span data-preview-deductions></span><span data-preview-payout></span>
        <ul data-preview-rows></ul>
      </div>
      <div data-funding-vouchers data-link-vouchers="true" data-voucher-root="/finance/vouchers/payments/"><ul data-voucher-list></ul></div>
      <button type="button" data-funding-close></button><button data-funding-quote></button>
      <button data-funding-confirm></button><button data-funding-return></button><button data-funding-fee></button>
    </form></dialog></div>`, {url:'https://localhost/disbursement/loan-applications',runScripts:'outside-only'});
  const w = dom.window, requests = [];
  const find = key => w.document.querySelector('[data-' + key + ']');
  find('batch-dialog').showModal = function () { this.setAttribute('open', ''); };
  find('batch-dialog').close = function () {
    this.removeAttribute('open');
    this.dispatchEvent(new w.Event('close'));
  };
  w.WorkspaceNavigation = { onReady: init => init() };
  w.fetch = (url, options) => new Promise(resolve => requests.push({url, body:options.body, resolve}));
  w.eval(script);
  const submit = key => w.document.querySelector('dialog form')
    .dispatchEvent(new w.SubmitEvent('submit', {cancelable:true, submitter:find(key)}));
  const respond = async (index, value, status=200) => {
    requests[index].resolve({ok:status===200,status,headers:{get:()=> 'application/json'},json:async()=>value});
    await new Promise(resolve=>setImmediate(resolve));
  };
  return {dom,find,requests,submit,respond};
}

const quote = {accountName:'NMB',date:'2026-12-03',principal:'9999999999999999.99',deductions:'10.00',
  payout:'9999999999999989.99',fingerprint:'current',rows:[
    {loan:'loan-1',number:'L1',client:'A',firstDate:'2026-12-10',payout:'19.99'},
    {loan:'loan-2',number:'L2',client:'B',firstDate:'2027-01-03',payout:'9999999999999970.00'}
  ]};

test('one account applies to the selected visible ready loans and confirmation keeps the same request',async()=>{
  const f=fixture();
  let refreshes=0;
  f.find('funding-queue').addEventListener('resource-table:refresh',()=>refreshes++);
  f.find('batch-all').click();
  assert.equal(f.find('batch-open').disabled,false);
  f.find('batch-open').click();
  f.submit('funding-quote');
  assert.deepEqual(f.requests[0].body.getAll('selected'),['loan-1','loan-2']);
  assert.equal(f.requests[0].body.get('account'),'cash');
  await f.respond(0,{quote,issues:{}});
  assert.equal(f.find('preview-payout').textContent,'9999999999999989.99');
  f.submit('funding-confirm');
  assert.equal(f.requests[1].body.get('key'),f.requests[0].body.get('key'));
  assert.equal(f.requests[1].body.get('fingerprint'),'current');
  await f.respond(1,{reference:'BD-1',vouchers:[{journal:'pv-1',number:'PV-1',loan:'L1',amount:'19.99'}]});
  assert.equal(f.find('voucher-list').querySelector('a').getAttribute('href'),'/finance/vouchers/payments/pv-1');
  assert.equal(refreshes,0);
  f.find('funding-close').click();
  assert.equal(refreshes,1);
  f.dom.window.close();
});

test('a stale confirmation requires a fresh preview and displays the server message',async()=>{
  const f=fixture();
  f.find('batch-all').click();
  f.find('batch-open').click();
  f.submit('funding-quote');
  await f.respond(0,{quote,issues:{}});
  f.submit('funding-confirm');
  await f.respond(1,{error:'The payout changed'},400);
  assert.equal(f.find('funding-confirm').hidden,true);
  assert.equal(f.find('funding-preview').hidden,true);
  assert.equal(f.find('funding-error').textContent,'The payout changed');
  f.dom.window.close();
});
