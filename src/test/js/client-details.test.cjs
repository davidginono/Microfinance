const {test} = require('node:test');
const assert = require('node:assert/strict');
const {readFileSync} = require('node:fs');
const {JSDOM} = require('jsdom');

async function setup() {
    const panels = ['profile', 'documents', 'history'].map(name => `
        <div id="client-${name}" data-detail-panel><h2>${name}</h2>
        ${name === 'profile' ? 'Recorded profile' : '<div data-client-panel data-ui-loading-region data-loading="Loading" data-load-error="Could not load"></div>'}
        </div>`).join('');
    const dom = new JSDOM(`<body class="aws-console" data-navigation-retry="Try again"><main class="shell-main">
        <div class="shell-content-frame"><div data-client-details data-resource-details-page data-detail-default="client-profile">
        <section class="erp-resource-section"><h2>Client</h2><dl class="erp-detail-facts"></dl></section>${panels}</div></div></main></body>`,
        {url:'http://localhost/finance/clients/onboarding/1', runScripts:'outside-only', pretendToBeVisual:true});
    const w = dom.window, d = w.document, requests = [];
    w.sessionStorage.setItem('workspace-detail-tab:v1:' + w.location.pathname, 'client-history');
    w.fetch = (url, options) => new Promise(resolve => requests.push({url:String(url), options, resolve}));
    for (const script of ['workspace-navigation','ui-loading','console-resource-details','client-details']) {
        w.eval(readFileSync('src/main/resources/static/js/' + script + '.js','utf8'));
    }
    await new Promise(resolve => w.addEventListener('load',resolve,{once:true}));
    const tab = name => d.getElementById('client-' + name + '-tab');
    const region = name => d.querySelector('#client-' + name + ' [data-client-panel]');
    const respond = async (i, response) => {
        requests[i].resolve(response);
        await new Promise(resolve => setTimeout(resolve,20));
    };
    return {dom,d,w,requests,tab,region,respond};
}

test('profile opens first and only the selected panel can show its response or change history pages', async () => {
    const {dom,d,w,requests,tab,region,respond} = await setup();
    try {
        const profile = d.getElementById('client-profile');
        assert.equal(profile.hidden,false);
        assert.equal(requests.length,0);
        tab('documents').click();
        assert.ok(region('documents').querySelector('.app-loading-spinner'));
        assert.equal(requests[0].options.headers['X-Requested-With'],'XMLHttpRequest');
        tab('documents').dispatchEvent(new w.KeyboardEvent('keydown',{key:'End',bubbles:true}));
        assert.equal(d.activeElement,tab('history'));
        assert.equal(requests[0].options.signal.aborted,true);
        await respond(0,new Response('<div data-client-panel-content="client-documents">Late</div>'));
        assert.equal(region('documents').textContent,'');
        const page = '<a data-history-page href="?detailTab=client-history&amp;page=1">Next</a>';
        await respond(1,new Response('<div data-client-panel-content="client-history">' + page + '</div>'));
        region('history').querySelector('a').click();
        assert.equal(requests.length,3);
        assert.match(requests[2].url,/page=1/);
        await respond(2,new Response('<div data-client-panel-content="client-history">Older entry</div>'));
        assert.match(w.location.search,/page=1/);
        assert.equal(region('history').getAttribute('aria-busy'),null);
        assert.equal(d.getElementById('client-profile'),profile);
        assert.equal(d.querySelector('#workspace-navigation-feedback'),null);
    } finally {dom.window.close();}
});

test('errors and retries stay in the tab and a permission denial ends loading', async () => {
    const {dom,tab,region,respond,requests} = await setup();
    try {
        tab('documents').click();
        await respond(0,new Response('',{status:503}));
        const panel = region('documents');
        assert.equal(panel.querySelector('button').textContent,'Try again');
        panel.querySelector('button').click();
        await respond(1,new Response(JSON.stringify({code:'MISSING_PERMISSION',title:'You need permissions',message:'Client onboarding – View'}),{
            status:403,headers:{'Content-Type':'application/problem+json'}
        }));
        assert.match(panel.querySelector('[role=alert]').textContent,/Client onboarding – View/);
        assert.equal(panel.querySelector('button,.app-loading-spinner'),null);
        assert.equal(requests.length,2);
    } finally {dom.window.close();}
});
