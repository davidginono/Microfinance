const {test}=require('node:test');
const assert=require('node:assert/strict');
const {readFileSync}=require('node:fs');
const {JSDOM}=require('jsdom');
const source=readFileSync('src/main/resources/static/js/staff-office.js','utf8');
function setup(html){
    const dom=new JSDOM(html,{url:'http://localhost/finance/loan-records/1/review',runScripts:'outside-only'});
    dom.window.WorkspaceNavigation={onReady:callback=>callback()};dom.window.eval(source);return dom;
}
test('office return adds only navigation fields and preserves the native financial form',()=>{
    const dom=setup(`<main id="main-content"><template data-office-return-fields><input name="office" value="credit-officer" type="hidden"><input name="officeSource" value="loan-reviews" type="hidden"></template>
    <form method="post" action="/finance/loan-records/1/review"><input name="_csrf" value="token"><input name="reason" value="Checked evidence"><button name="decision" value="APPROVE">Approve</button></form></main>`);
    const form=dom.window.document.querySelector('form');
    assert.equal(form.getAttribute('action'),'/finance/loan-records/1/review');
    assert.equal(form.elements._csrf.value,'token');assert.equal(form.elements.reason.value,'Checked evidence');
    assert.equal(form.elements.office.value,'credit-officer');assert.equal(form.elements.decision.value,'APPROVE');
    dom.window.eval(source);assert.equal(form.querySelectorAll('[name=office]').length,1);dom.window.close();
});
test('office return joins the breadcrumb before the title without losing command context',()=>{
    const dom=setup(`<main id="main-content"><nav class="erp-page-path"><a href="/finance/loan-records">Loan Records</a><span>›</span><span aria-current="page">Loan details</span></nav><h1>Loan details</h1><div class="shell-content-frame"><nav data-office-return><a href="/staff/offices/credit-officer/queue?search=LN-2&page=2">Back to loan review queue</a><template data-office-return-fields><input name="office" value="credit-officer" type="hidden"></template></nav><form method="post"><input name="reason" value="Checked"></form></div></main>`);
    const d=dom.window.document,main=d.querySelector('main'),path=d.querySelector('.erp-page-path');
    assert.equal(path.firstElementChild.textContent,'Back to loan review queue');
    assert.match(path.firstElementChild.href,/search=LN-2&page=2/);assert.equal(main.children[0],path);assert.equal(main.children[1].tagName,'H1');
    assert.equal(d.querySelector('[data-office-return]'),null);assert.equal(d.querySelector('form').elements.office.value,'credit-officer');
    dom.window.eval(source);assert.equal(path.querySelectorAll('a').length,2);dom.window.close();
});
