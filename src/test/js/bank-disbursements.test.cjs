const assert = require('node:assert/strict');
const fs = require('node:fs');
const {test} = require('node:test');
const {JSDOM} = require('jsdom');

const base = '/reports/financial/bank-disbursements';
const query = '?search=NMB%20%26%20Co&accountId=bank&run=true&cutoff=2026-12-04T08%3A00Z&page=3';
const summary = base + query;
const details = base + '/batch' + query + '&detailPage=0';
const settle = () => new Promise(resolve => setImmediate(resolve));

function preview(detail) {
    return `<div data-bank-preview data-url="${detail ? details : summary}" data-batch="${detail ? 'batch' : ''}"
        data-export-base="${detail ? base + '/batch' : base}" data-query="${query}">
        <div role="region" tabindex="0"><table class="reference-table"></table></div>
        ${detail ? `<a data-bank-link href="${summary}">Back</a>` :
            `<a data-bank-link data-bank-id="batch" href="${base}/batch${query}">Details</a>`}
    </div>`;
}

function setup(t) {
    const dom = new JSDOM(`<main data-bank-report><a data-bank-export="pdf" href="${base}/pdf${query}">PDF</a>
        ${preview(false)}</main>`, {runScripts: 'outside-only', url: 'https://local.test' + base + '?run=true'});
    t.after(() => dom.window.close());
    const w = dom.window;
    const requests = [];
    const get = selector => w.document.querySelector(selector);
    w.AbortSignal = AbortSignal;
    w.AbortController = AbortController;
    w.WorkspaceNavigation = {onReady: fn => fn()};
    w.AppLoading = {
        begin: node => node.setAttribute('aria-busy', 'true'),
        end: node => node.removeAttribute('aria-busy'),
        fail(node, options) { this.end(node); this.retry = options.retry; }
    };
    w.fetch = (url, options) => new Promise(resolve => requests.push({url, options, resolve}));
    w.eval(fs.readFileSync('src/main/resources/static/js/bank-disbursements.js', 'utf8'));
    async function respond(index, detail) {
        requests[index].resolve({ok: true, text: async () => preview(detail)});
        await settle();
    }
    return {w, get, requests, respond};
}

test('Details, return and browser history keep the frozen summary page and switch export targets', async t => {
    const {w, get, requests, respond} = setup(t);
    const pdf = get('[data-bank-export]');
    assert.equal(w.location.search, query);
    get('[data-bank-link]').click();
    assert.equal(requests[0].options.headers['X-Statement-Fragment'], 'report');
    assert.equal(pdf.inert, true);
    await respond(0, true);
    assert.equal(w.location.href, w.location.origin + details);
    assert.equal(pdf.getAttribute('href'), base + '/batch/pdf' + query);
    assert.equal(w.document.activeElement, get('[role="region"]'));
    get('[data-bank-link]').click();
    await respond(1, false);
    assert.equal(w.document.activeElement, get('[data-bank-id]'));
    assert.equal(w.location.href, w.location.origin + summary);
    assert.equal(pdf.getAttribute('href'), base + '/pdf' + query);
    const pop = new Promise(resolve => w.addEventListener('popstate', resolve, {once: true}));
    w.history.back();
    await pop;
    assert.equal(requests[2].url, w.location.origin + details);
    await respond(2, true);
    assert.equal(get('[data-bank-preview]').dataset.batch, 'batch');
    assert.equal(pdf.inert, false);
});

test('failed or superseded previews cannot replace the report or change its exports', async t => {
    const {w, get, requests, respond} = setup(t);
    const original = get('[data-bank-preview]');
    get('[data-bank-link]').click();
    requests[0].resolve({ok: true, redirected: true});
    await settle();
    assert.equal(get('[data-bank-preview]'), original);
    assert.equal(get('[data-bank-export]').inert, false);
    w.AppLoading.retry();
    w.dispatchEvent(new w.PopStateEvent('popstate', {state: w.history.state}));
    assert.equal(requests[1].options.signal.aborted, true);
    await respond(1, true);
    assert.equal(get('[data-bank-preview]'), original);
    assert.equal(get('[data-bank-export]').getAttribute('href'), base + '/pdf' + query);
    assert.equal(original.hasAttribute('aria-busy'), false);
});
