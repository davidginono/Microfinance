const {test} = require('node:test');
const assert = require('node:assert/strict');
const {readFileSync} = require('node:fs');
const {JSDOM} = require('jsdom');

const base = '/finance/overdue-penalties';
const keys = ['ELIGIBLE', 'REVIEW', 'POSTED', 'STOPPED'];
const tick = () => new Promise(resolve => setTimeout(resolve, 0));

function register(key) {
    return `<section data-resource-table="penalty-register" data-table-workspace data-penalty-register="${key}">
        <div class="app-table-titlebar"><h2>Overdue penalties</h2><button data-table-command data-penalty-details disabled>View</button></div>
        <form><input name="tab" type="hidden" value="${key}"><input name="search"></form>
        <p data-selection-status data-selected="Selected" data-empty="Select a row"></p>
        <table><thead><tr><th>Loan ID</th><th>Date</th>${['REVIEW','POSTED'].includes(key) ? '<th>TZS</th>' : ''}</tr></thead>
        <tbody><tr><td><a class="resource-table-id-link" href="${base}/42?requestId=57">LN42</a></td><td>Date</td>
        ${['REVIEW','POSTED'].includes(key) ? '<td>20</td>' : ''}</tr></tbody></table></section>`;
}

async function setup() {
    const tabs = keys.map(key => `<a role="tab" id="tab-${key}" data-tab="${key}" href="?tab=${key}" aria-controls="panel"
        aria-selected="${key === 'ELIGIBLE'}">${key}</a>`).join('');
    const dom = new JSDOM(`<body class="aws-console" data-navigation-retry="Try again"><header></header><aside></aside>
        <main class="shell-main"><div class="erp-page-path">Dashboard / Overdue penalties</div>
        <div data-penalty-tabs data-load-error="Could not load the table"><div role="tablist">${tabs}</div>
        <div id="panel" role="tabpanel" data-ui-loading-region>${register('ELIGIBLE')}</div></div></main></body>`,
        {url: 'http://localhost' + base, runScripts: 'outside-only', pretendToBeVisual: true});
    const w = dom.window, d = w.document, requests = [];
    w.fetch = (url, options) => new Promise(resolve => requests.push({url: String(url), options, resolve}));
    for (const name of ['workspace-navigation', 'ui-loading', 'resource-table', 'penalty-tabs']) {
        w.eval(readFileSync('src/main/resources/static/js/' + name + '.js', 'utf8'));
    }
    await new Promise(resolve => w.addEventListener('load', resolve, {once: true}));
    const show = async (request, key) => { request.resolve(new Response(register(key))); await tick(); };
    return {dom, w, d, requests, show, tab: key => d.getElementById('tab-' + key)};
}

test('penalty tabs replace only the register, support history and restore the selected record action', async () => {
    const {dom, w, d, requests, tab, show} = await setup();
    try {
        const stable = ['header', 'aside', '.erp-page-path', 'main', '[role=tablist]', '#panel'].map(s => d.querySelector(s));
        tab('REVIEW').click();
        assert.equal(requests.length, 1);
        assert.equal(requests[0].options.headers['X-Penalty-Fragment'], 'register');
        assert.equal(requests[0].options.headers['X-Workspace-Request'], '1');
        assert.ok(d.querySelector('#panel [data-ui-loading-indicator]'));
        assert.equal(d.querySelector('#workspace-navigation-feedback'), null);
        tab('REVIEW').dispatchEvent(new w.KeyboardEvent('keydown', {key: 'End', bubbles: true}));
        assert.equal(d.activeElement, tab('STOPPED'));
        assert.equal(requests[0].options.signal.aborted, true);
        await show(requests[1], 'STOPPED');
        await show(requests[0], 'REVIEW');
        assert.ok(d.querySelector('[data-penalty-register="STOPPED"]'));
        assert.equal(d.querySelector('[aria-selected=true]'), tab('STOPPED'));
        assert.equal(d.querySelector('#panel').getAttribute('aria-labelledby'), tab('STOPPED').id);
        w.history.back();
        for (let i = 0; i < 50 && requests.length < 3; i++) await tick();
        await show(requests[2], 'REVIEW');
        assert.equal(w.location.search, '?tab=REVIEW');
        assert.deepEqual([...d.querySelectorAll('[role=tab]')].map(el => el.tabIndex), [-1,0,-1,-1]);
        for (const node of stable) assert.equal(node.isConnected, true);

        const button = d.querySelector('[data-penalty-details]');
        assert.equal(button.disabled, true);
        d.querySelector('#panel tbody input[type=checkbox]').click();
        assert.equal(button.disabled, false);
        const idLink = d.querySelector('#panel .resource-table-id-link');
        let opened;
        idLink.addEventListener('click', event => { event.preventDefault(); opened = idLink.href; });
        button.click();
        assert.equal(opened, 'http://localhost' + base + '/42?requestId=57');
        const filters = d.querySelector('#panel form');
        filters.elements.search.value = 'LN42';
        filters.requestSubmit();
        const query = new URL(requests[3].url);
        assert.equal(query.searchParams.get('tab'), 'REVIEW');
        assert.equal(query.searchParams.get('search'), 'LN42');
        await show(requests[3], 'REVIEW');
        assert.ok(filters.isConnected);
        assert.equal(button.disabled, true);
        tab('POSTED').click();
        await show(requests[4], 'POSTED');
        assert.equal(d.querySelector('[data-penalty-details]').disabled, true);
    } finally { dom.window.close(); }
});

test('penalty register retries a failed read and shows a revoked permission inside the panel', async () => {
    const {dom, d, requests, tab, show} = await setup();
    try {
        tab('POSTED').click();
        requests[0].resolve(new Response('', {status: 500}));
        await tick();
        d.querySelector('#panel [role=alert] button').click();
        await show(requests[1], 'POSTED');
        assert.ok(d.querySelector('[data-penalty-register="POSTED"]'));
        tab('REVIEW').click();
        const message = 'You need the Overdue penalties – View permission to continue.';
        requests[2].resolve(new Response(JSON.stringify({code: 'MISSING_PERMISSION', title: 'You need permissions', message}),
            {status: 403, headers: {'Content-Type': 'application/problem+json'}}));
        for (let i = 0; i < 50 && !d.querySelector('#panel [role=alert]'); i++) await tick();
        const denial = d.querySelector('#panel [data-workspace-denial="MISSING_PERMISSION"]');
        assert.ok(denial.textContent.includes(message));
        assert.equal(denial.querySelector('button'), null);
        assert.equal(d.querySelector('#panel table, #panel [data-ui-loading-indicator], #workspace-navigation-feedback'), null);
    } finally { dom.window.close(); }
});
