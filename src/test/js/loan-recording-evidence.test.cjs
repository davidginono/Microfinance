const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const {JSDOM} = require('jsdom');

const script = name => fs.readFileSync(`src/main/resources/static/js/${name}.js`, 'utf8');
const settle = () => new Promise(resolve => setImmediate(resolve));

function recordingForm(model = 'SHARED', borrower = 'GROUP') {
    const steps = ['loan', 'guarantors', 'collateral', 'attachments'];
    return new JSDOM(`<form data-group-loan-model="${model}"><input type="hidden" name="_csrf" value="test-token"><input type="hidden" name="applicationId">
        <div data-recording-evidence data-root="/evidence" data-validate-url="/validate-step">
        <nav data-recording-steps><ol>${steps.map(step => `<li><button type="button" data-recording-step-button aria-controls="recording-panel-${step}"></button></li>`).join('')}</ol></nav>
        ${steps.map(step => `<section data-validation-step id="recording-panel-${step}"><h2 data-recording-step-heading tabindex="-1">${step}</h2>
        ${step === 'loan' ? `<select name="loanFor"><option ${borrower === 'INDIVIDUAL' ? 'selected' : ''}>INDIVIDUAL</option><option ${borrower === 'GROUP' ? 'selected' : ''}>GROUP</option></select><input name="groupApplication.groupId" value="group-1"><a href="/finance/loan-records/new" data-reload-group-form hidden>Reload form</a><select name="loanMode"><option>CONFIGURED</option></select><select name="productId"><option value=""></option></select>` : ''}
        ${step === 'guarantors' ? `<div data-repeat-list="guarantors"><div data-repeat-row><label>Client number<input data-field="clientNumber" value="C123"></label><label>Guarantee limit<input data-field="guaranteeBudget" value="100"></label></div></div>` : ''}
        ${step === 'collateral' ? '<input name="collateral">' : ''}
        <p data-recording-step-error tabindex="-1" hidden></p></section>`).join('')}
        <p data-evidence-error hidden></p><div data-evidence-fields></div><p data-evidence-requirements></p><input type="file" name="attachments">
        <button type="button" data-recording-previous>Previous</button><button type="button" data-recording-next>Next</button>
        <button type="submit" name="action" value="send" data-recording-submit>Send application</button><button type="submit" name="action" value="draft" formnovalidate>Save draft</button></div></form>`,
        {runScripts:'outside-only', url:'http://localhost/loan-records/new'});
}

test('switching borrower labels preserves the group allocation fields', () => {
    const dom = recordingForm();
    const {window} = dom;
    try {
        const root = window.document.querySelector('[data-recording-evidence]');
        root.insertAdjacentHTML('beforeend', `<span data-guarantor-label data-individual-label="Guarantors" data-group-label="Members"></span>
            <div data-guarantor-label="Guarantors"><input data-member-amounts value="1200"></div>`);
        const amounts = root.querySelector('[data-member-amounts]');
        window.DataTransfer = class {constructor() {this.files = root.querySelector('[name=attachments]').files;}};
        window.WorkspaceNavigation = {onReady: initialise => initialise()};
        window.eval(script('loan-recording-evidence'));
        assert.equal(root.querySelector('[data-group-label]').textContent, 'Members');
        const borrower = root.querySelector('[name=loanFor]');
        borrower.value = 'INDIVIDUAL';
        borrower.dispatchEvent(new window.Event('change', {bubbles:true}));
        assert.equal(root.querySelector('[data-group-label]').textContent, 'Guarantors');
        assert.equal(root.querySelector('[data-member-amounts]'), amounts);
        assert.equal(amounts.value, '1200');
    } finally { dom.window.close(); }
});

test('Next keeps a rejected guarantor row in view and a correction allows recording', async () => {
    const dom = recordingForm();
    const {window} = dom;
    const {document} = window;
    try {
        const form = document.querySelector('form');
        const budget = form.querySelector('[data-field="guaranteeBudget"]');
        const field = 'applicationDetails.guarantors[0].guaranteeBudget';
        const next = form.querySelector('[data-recording-next]');
        const calls = [];
        window.DataTransfer = class {constructor() {this.files = form.elements.attachments.files;}};
        window.WorkspaceNavigation = {onReady: initialise => initialise()};
        window.fetch = async (url, {body}) => {
            assert.equal(url, '/validate-step');
            assert.equal(body.get('_csrf'), 'test-token');
            const step = body.get('step');
            calls.push(step);
            return step === 'guarantors' && body.get(field) === '100'
                ? {status:422, json:async () => ({errors:[{field,message:'The available guarantee limit is too low.'},
                    {field:'collateral',message:'Check the collateral evidence.'}]})}
                : {status:204};
        };
        window.eval(script('form-validation'));
        window.eval(script('loan-recording-evidence'));
        const current = () => document.querySelector('[aria-current="step"]').getAttribute('aria-controls');
        next.click();
        await settle();
        assert.equal(current(), 'recording-panel-guarantors');
        next.click();
        await settle();
        assert.equal(current(), 'recording-panel-guarantors');
        assert.equal(document.activeElement, budget);
        assert.equal(budget.nextElementSibling.textContent, 'The available guarantee limit is too low.');
        assert.equal(budget.value, '100');
        assert.equal(form.elements.collateral.hasAttribute('aria-invalid'), false);
        assert.equal(budget.closest('[data-validation-step]').querySelector('[data-recording-step-error]').textContent, 'Check the collateral evidence.');

        budget.value = '10000';
        budget.dispatchEvent(new window.Event('input', {bubbles:true}));
        next.click();
        await settle();
        assert.equal(current(), 'recording-panel-collateral');
        next.click();
        await settle();
        assert.equal(current(), 'recording-panel-attachments');
        const commands = [];
        form.addEventListener('submit', event => {
            if (!event.defaultPrevented) commands.push([event.submitter.value, form.elements.applicationId.value]);
            event.preventDefault();
        });
        form.querySelector('[data-recording-submit]').click();
        await settle();
        assert.deepEqual(commands, [['send', '']]);
        assert.deepEqual(calls, ['loan','guarantors','guarantors','collateral','attachments']);
    } finally {await settle(); dom.window.close();}
});

test('selecting a group in a member-loan branch validates only the loan step before sending once', async () => {
    const dom = recordingForm('MEMBER', 'INDIVIDUAL');
    const {window} = dom;
    const form = window.document.querySelector('form');
    const borrower = form.elements.loanFor;
    const submit = form.querySelector('[data-recording-submit]');
    const calls = [], commands = [];
    try {
        window.DataTransfer = class {constructor() {this.files = form.elements.attachments.files;}};
        window.WorkspaceNavigation = {onReady: initialise => initialise()};
        window.fetch = async (url, {body}) => { calls.push(body.get('step')); return {status:204}; };
        window.eval(script('loan-recording-evidence'));
        assert.equal(submit.hidden, true);
        borrower.value = 'GROUP';
        borrower.dispatchEvent(new window.Event('change', {bubbles:true}));
        assert.equal(form.querySelector('[data-recording-next]').hidden, true);
        assert.equal(submit.hidden, false);
        assert.equal(form.querySelectorAll('nav li:not([hidden])').length, 1);
        form.addEventListener('submit', event => {
            if (!event.defaultPrevented) commands.push(event.submitter.value);
            event.preventDefault();
        });
        submit.click();
        assert.deepEqual(commands, []);
        await settle();
        assert.deepEqual(calls, ['loan']);
        assert.deepEqual(commands, ['send']);
    } finally {dom.window.close();}
});

test('a stale model keeps the selection and links to the same group on reload', async () => {
    const dom = recordingForm('MEMBER');
    const {window} = dom;
    const form = window.document.querySelector('form');
    try {
        window.DataTransfer = class {constructor() {this.files = form.elements.attachments.files;}};
        window.WorkspaceNavigation = {onReady: initialise => initialise()};
        window.fetch = async () => ({status:422, json:async () => ({groupModelChanged:true, errors:[{message:'Reload the form.'}]})});
        window.eval(script('loan-recording-evidence'));
        form.querySelector('[data-recording-submit]').click();
        await settle();
        const reload = form.querySelector('[data-reload-group-form]');
        assert.equal(reload.hidden, false);
        assert.equal(new URL(reload.href).searchParams.get('groupId'),'group-1');
        assert.equal(form.elements['groupApplication.groupId'].value,'group-1');
    } finally {dom.window.close();}
});
