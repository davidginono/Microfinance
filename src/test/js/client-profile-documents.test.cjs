
const {test} = require('node:test');
const assert = require('node:assert/strict');
const {readFileSync} = require('node:fs');
const {JSDOM} = require('jsdom');

const script = readFileSync('src/main/resources/static/js/client-profile-documents.js', 'utf8');

function setup() {
    const dom = new JSDOM('<form data-onboarding-form="create"><input name="_csrf" value="csrf"><input name="profile.address" value="Unsaved address">' +
        '<template data-profile-wizard-labels data-done="Done" data-cancel="Cancel" data-close="Close" data-choose-files="Choose files" data-upload-error="Could not select files" data-file-label="Images" data-drop-images="Drop images" data-selected-images="Selected images" data-empty="None" data-no-documents="No documents" data-file-size="Size" data-file-modified="Modified" data-remove-selected="Remove file {0}: {1}"></template>' +
        '<div data-profile-document-list></div><button type="button" data-profile-add-documents hidden>Add document</button>' +
        '<div data-profile-creation-files><label><span>Category</span><select><option value="IDENTITY">Identity</option><option value="PROFILE_PHOTO">Photo</option></select></label>' +
        '<label><span>Expiry</span><input type="date"></label>' +
        '<input type="file" data-upload-max-bytes="50" data-upload-remaining-files="2" data-upload-remaining-bytes="70" data-upload-file-error="Choose JPG or PNG" data-upload-limit-error="Selection is full"></div></form>',
        {url:'http://localhost/finance/clients/onboarding/new', runScripts:'outside-only'});
    const w = dom.window;
    const d = w.document;
    const client = d.querySelector('form');
    w.WorkspaceNavigation = {onReady: callback => callback()};
    w.HTMLDialogElement.prototype.showModal = function () {this.setAttribute('open','');};
    w.HTMLDialogElement.prototype.close = function () {
        this.removeAttribute('open');
        this.dispatchEvent(new w.Event('close'));
    };
    Object.defineProperty(w.HTMLInputElement.prototype, 'files', {
        get() {return this.testFiles || [];},
        set(files) {this.testFiles = files;},
    });
    w.DataTransfer = class {
        files = [];
        items = {add: file => this.files.push(file)};
    };
    w.fetch = () => assert.fail('File staging must use the native client creation form');
    w.eval(script);
    const add = client.querySelector('[data-profile-add-documents]');
    const choose = (...files) => {
        const input = d.querySelector('dialog input[type="file"]');
        input.files = files.map(name => new w.File(['fixture'], name));
        input.dispatchEvent(new w.Event('change'));
    };
    const done = () => d.querySelector('dialog form').dispatchEvent(
        new w.SubmitEvent('submit', {bubbles:true, cancelable:true})
    );
    return {dom,d,client,add,choose,done};
}

test('staff stage named files and metadata on the client form without posting', () => {
    const {dom,d,client,add,choose,done} = setup();
    try {
        assert.equal(add.hidden, false);
        add.click();
        choose('id.png','photo.jpg');
        const rows = d.querySelectorAll('dialog li');
        rows[1].querySelector('input[type="date"]').value = '2028-01-31';
        const photo = rows[0].querySelector('select');
        photo.value = 'PROFILE_PHOTO';
        photo.dispatchEvent(new dom.window.Event('change'));
        assert.equal(rows[0].querySelector('input[type="date"]').disabled, true);
        done();
        assert.equal(d.querySelector('dialog'), null);
        assert.equal(d.activeElement, add);
        assert.equal(client.elements['profile.address'].value,'Unsaved address');
        assert.equal(client.elements['_csrf'].value,'csrf');
        assert.equal(client.elements['documents[0].file'].files[0].name,'id.png');
        assert.equal(client.elements['documents[0].expiresOn'].value,'2028-01-31');
        assert.equal(client.elements['documents[1].category'].value,'PROFILE_PHOTO');
        add.click();
        assert.equal(d.querySelectorAll('dialog li').length, 2);
        d.querySelector('dialog li button').click();
        done();
        assert.equal(client.elements['documents[1].file'], undefined);
    } finally {dom.window.close();}
});

test('invalid selections and cancel preserve the staged document and unsaved form', () => {
    const {dom,d,client,add,choose,done} = setup();
    try {
        add.click();
        choose('id.png');
        done();
        add.click();
        choose('file.pdf');
        assert.match(d.querySelector('dialog [data-upload-error]').textContent,/Choose JPG or PNG/);
        choose('two.png','three.jpg');
        assert.match(d.querySelector('dialog [data-upload-error]').textContent,/Selection is full/);
        d.querySelector('.app-modal-close').click();
        assert.equal(client.elements['documents[0].file'].files[0].name,'id.png');
        assert.equal(client.elements['profile.address'].value,'Unsaved address');
    } finally {dom.window.close();}
});
