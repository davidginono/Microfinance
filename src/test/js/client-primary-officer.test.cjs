const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const {JSDOM} = require('jsdom');

function fixture(read) {
    const dom = new JSDOM(`<form><select name="clientId"><option>A</option><option>B</option></select>
        <select name="loanFor"><option>INDIVIDUAL</option><option>GROUP</option></select>
        <div data-primary-officer data-root="/recording" data-loading="Loading" data-error="Failed" data-unassigned="Unassigned">
            <span data-current-officer></span><button type="button" data-officer-retry></button>
            <button type="button" data-change-officer></button><div data-officer-inputs>
                <input name="officerChange.clientId"><input name="officerChange.revision">
                <select name="officerChange.role"><option value=""></option><option>LOAN_OFFICER</option></select>
                <div data-loan-choice><select name="officerChange.officerId"><option value=""></option></select></div>
                <div data-officer-confirm><span data-officer-loans></span><input name="officerChange.confirmed" type="checkbox" value="true"></div>
            </div>
        </div></form>`, {runScripts:'outside-only'});
    const w = dom.window, form = w.document.querySelector('form');
    w.fetch = async (url, options) => ({ok:true, json:() => read(url,options)});
    const role = form.elements['officerChange.role'];
    w.eval(fs.readFileSync('src/main/resources/static/js/client-primary-officer.js','utf8'));
    return {w, form, role, fields:() => Object.fromEntries(new w.FormData(form)),
        choose:(field,value) => {field.value=value;field.dispatchEvent(new w.Event('change'));}};
}
const tick = () => new Promise(resolve => setImmediate(resolve));

test('the current officer stays in place until staff choose and confirm a handover', async () => {
    const {w,form,role,choose,fields} = fixture(() => ({revision:2, name:'Neema', activeLoans:3}));
    await tick();
    assert.equal(form.querySelector('[data-current-officer]').textContent, 'Neema');
    assert.deepEqual(fields(), {clientId:'A',loanFor:'INDIVIDUAL'});
    form.querySelector('[data-change-officer]').click();
    choose(role, 'LOAN_OFFICER');
    const officer = form.elements['officerChange.officerId'];
    officer.add(new w.Option('Juma','juma'));
    choose(officer,'juma');
    assert.equal(form.checkValidity(),false);
    form.elements['officerChange.confirmed'].checked=true;
    assert.deepEqual(fields(), {clientId:'A',loanFor:'INDIVIDUAL','officerChange.clientId':'A',
        'officerChange.revision':'2','officerChange.role':'LOAN_OFFICER','officerChange.officerId':'juma','officerChange.confirmed':'true'});
    choose(form.elements.loanFor,'GROUP');
    assert.deepEqual(fields(), {clientId:'A',loanFor:'GROUP'});
    w.close();
});

test('a slow earlier client response cannot assign the wrong portfolio', async () => {
    let finishFirst;
    const {w,form,role,choose,fields} = fixture(url => url.includes('/A/')
        ? new Promise(resolve => {finishFirst=resolve;}) : {revision:0,name:null,activeLoans:0});
    await tick();
    choose(form.elements.clientId,'B');
    await tick();
    finishFirst({revision:1,name:'Wrong client',activeLoans:4});
    await tick();
    assert.equal(form.querySelector('[data-current-officer]').textContent,'Unassigned');
    assert.deepEqual(fields(), {clientId:'B',loanFor:'INDIVIDUAL'});
    choose(role,'LOAN_OFFICER');
    assert.equal(fields()['officerChange.clientId'],'B');
    assert.equal(fields()['officerChange.revision'],'0');
    assert.equal(form.querySelector('[data-loan-choice]').dataset.choiceUrl,'/recording/officers/LOAN_OFFICER');
    w.close();
});
