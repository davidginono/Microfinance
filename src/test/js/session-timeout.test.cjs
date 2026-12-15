const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const {JSDOM} = require('jsdom');

function setup(warningEnabled = true, {requestStartedAt, navigationStartedAt, initializedAt = 0, broadcastChannel} = {}) {
    const dom = new JSDOM(`<form method="post" class="accounting-create-form"><input name="purpose" value="original"><a href="/finance/loan-records">Cancel</a></form>
        <div id="accounting-discard-modal" hidden><div role="dialog"><button data-accounting-keep>Close</button>
        <div class="app-modal-actions"><button data-accounting-keep>Continue editing</button><button data-accounting-discard>Discard</button></div></div></div>
        <div id="sessionInactivityPrompt" class="hidden" data-timeout-ms="120000" data-warning-ms="60000" data-warning-enabled="${warningEnabled}"
        data-keepalive-url="/session/keepalive" data-csrf-header="X-CSRF-TOKEN" data-csrf-token="masked-token" data-refresh-error-message="Please retry.">
        <p id="sessionInactivityMessage"></p>
        <span id="sessionInactivityCountdown"></span><div><div id="sessionInactivityProgress"></div></div>
        <input id="sessionInactivityPassword" type="password"><p id="sessionInactivityError" class="hidden"></p>
        <form id="sessionInactivityLogoutForm" action="/logout" method="post"><button type="submit">Logout Now</button></form>
        <button id="sessionInactivityStayButton">Stay Logged In</button></div>`, {url:'http://localhost/finance/loan-records/new', runScripts:'outside-only'});
    const w = dom.window, d = w.document;
    if (broadcastChannel) w.BroadcastChannel = broadcastChannel;
    Object.defineProperty(d, 'hidden', {configurable:true, value:false});
    let activityListener;
    const addListener = d.addEventListener.bind(d);
    d.addEventListener = (type, handler, options) => {
        if (handler.name === 'recordSessionActivity') activityListener = handler;
        return addListener(type, handler, options);
    };
    let now = initializedAt, nextId = 1, logouts = 0;
    if (requestStartedAt !== undefined) d.getElementById('sessionInactivityPrompt').dataset.clientRequestStartedAt = requestStartedAt;
    if (navigationStartedAt !== undefined) {
        Object.defineProperty(w.performance, 'timeOrigin', {value:navigationStartedAt});
        w.performance.getEntriesByType = () => [{requestStart:0}];
    }
    const timeouts = new Map(), intervals = new Map();
    w.Date.now = () => now;
    w.setTimeout = (fn, delay) => { const id = nextId++; timeouts.set(id, {fn, at:now + delay}); return id; };
    w.clearTimeout = id => timeouts.delete(id);
    w.setInterval = fn => { const id = nextId++; intervals.set(id, fn); return id; };
    w.clearInterval = id => intervals.delete(id);
    w.requestAnimationFrame = fn => fn();
    d.getElementById('sessionInactivityLogoutForm').submit = () => { logouts++; };
    w.eval(fs.readFileSync('src/main/resources/static/js/accounting-form-ux.js', 'utf8'));
    const shell = fs.readFileSync('src/main/resources/static/js/shell.js', 'utf8');
    const start = shell.indexOf('    const initSessionInactivityPrompt = function () {');
    const end = shell.indexOf("    onReady(", start);
    w.eval(shell.slice(start, end) + '\ninitSessionInactivityPrompt();');
    const advance = value => {
        now = value;
        for (const [id, timer] of [...timeouts]) if (timer.at <= now) { timeouts.delete(id); timer.fn(); }
        for (const fn of [...intervals.values()]) fn();
    };
    return {dom, w, d, advance, logouts:() => logouts,
        interact:(target = d.querySelector('.accounting-create-form input')) => activityListener?.({isTrusted:true, target}),
        prompt:d.getElementById('sessionInactivityPrompt'), password:d.getElementById('sessionInactivityPassword'),
        stay:d.getElementById('sessionInactivityStayButton'), form:d.querySelector('.accounting-create-form'),
        logout:d.getElementById('sessionInactivityLogoutForm')};
}
const settled = () => new Promise(resolve => setImmediate(resolve));

test('navigation never opens an audio device in the click handler and reuses the warning context', () => {
    for (const enabled of [true, false]) {
        const s = setup(enabled);
        try {
            let opened = 0;
            s.w.AudioContext = class { constructor() { opened++; this.state = 'running'; } };
            s.w.dispatchEvent(new s.w.Event('click'));
            s.w.dispatchEvent(new s.w.Event('keydown'));
            assert.equal(opened, 0);
            s.advance(10);
            assert.equal(opened, enabled ? 1 : 0);
            s.w.dispatchEvent(new s.w.Event('click'));
            s.advance(20);
            assert.equal(opened, enabled ? 1 : 0);
        } finally { s.dom.window.close(); }
    }
});

test('warning off batches trusted activity and extends only after server confirmation without sending a password', async () => {
    const s = setup(false);
    try {
        const requests = [];
        s.w.fetch = async (url, options) => { requests.push({url,options}); return {ok:true, status:200, json:async()=>({refreshed:true,timeoutMs:120000,warningEnabled:false})}; };
        s.advance(1000); s.interact();
        for (let i=0;i<100;i++) s.interact();
        assert.equal(requests.length,0);
        s.advance(30000); await settled();
        assert.equal(requests.length,1); assert.equal(requests[0].url,'/session/activity');
        assert.equal(requests[0].options.headers['X-CSRF-TOKEN'],'masked-token');
        assert.equal(new URLSearchParams(requests[0].options.body).has('password'),false);
        s.advance(121000); assert.equal(s.logouts(),1);
        assert.equal(requests.length,1);
    } finally { s.dom.window.close(); }
});

test('continued activity renews without opening the modal and stopping activity eventually logs out', async () => {
    const s = setup(false);
    try {
        let requests=0;
        s.w.fetch = async()=>{requests++;return {ok:true,status:200,json:async()=>({refreshed:true,timeoutMs:120000,warningEnabled:false})};};
        for (const now of [1000,31000,61000,91000,121000,151000]) {
            s.advance(now); s.interact(); s.advance(now+29000); await settled();
            assert.equal(s.prompt.classList.contains('hidden'),true);assert.equal(s.logouts(),0);
        }
        assert.equal(requests,6);
        s.advance(271000); assert.equal(s.logouts(),1); assert.equal(requests,6);
    } finally { s.dom.window.close(); }
});

test('confirmed renewal in one tab prevents an idle tab from logging out the shared session', async () => {
    const peers=new Set();
    class Channel {
        constructor(){peers.add(this);}
        postMessage(data){for(const peer of peers)if(peer!==this)peer.onmessage?.({data});}
        close(){peers.delete(this);}
    }
    const active=setup(false,{broadcastChannel:Channel}),idle=setup(false,{broadcastChannel:Channel});
    try {
        let idleRequests=0;idle.w.fetch=()=>{idleRequests++;return new Promise(()=>{});};
        active.w.fetch=async()=>({ok:true,status:200,json:async()=>({refreshed:true,timeoutMs:120000,warningEnabled:false})});
        active.advance(50000);idle.advance(50000);active.interact();active.advance(50000);await settled();
        active.advance(120000);idle.advance(120000);
        assert.equal(active.logouts(),0);assert.equal(idle.logouts(),0);assert.equal(idleRequests,0);
        active.advance(170000);idle.advance(170000);assert.equal(active.logouts(),1);assert.equal(idle.logouts(),1);
    } finally {active.dom.window.close();idle.dom.window.close();}
});

test('loading an authenticated workspace synchronizes its request timing with an older tab', () => {
    const peers=new Set();
    class Channel {
        constructor(){peers.add(this);}
        postMessage(data){for(const peer of peers)if(peer!==this)peer.onmessage?.({data});}
        close(){peers.delete(this);}
    }
    const old=setup(false,{broadcastChannel:Channel});old.advance(50000);
    const fresh=setup(false,{broadcastChannel:Channel,requestStartedAt:50000,initializedAt:50000});
    try {
        old.advance(120000);assert.equal(old.logouts(),0);
        old.advance(170000);assert.equal(old.logouts(),1);
    } finally {old.dom.window.close();fresh.dom.window.close();}
});

test('scripted input, background visibility, focus and idle timers do not renew sessions', () => {
    const s=setup(false);
    try {
        let requests=0;s.w.fetch=()=>{requests++;return new Promise(()=>{});};
        s.form.querySelector('input').dispatchEvent(new s.w.Event('input',{bubbles:true}));
        s.w.dispatchEvent(new s.w.Event('focus'));
        Object.defineProperty(s.d,'hidden',{configurable:true,value:true});s.interact();
        s.advance(60000);s.advance(120000);
        assert.equal(requests,0);assert.equal(s.logouts(),1);
    } finally {s.dom.window.close();}
});

test('warning on keeps password confirmation even during trusted activity', () => {
    const s=setup(true);
    try {
        let requests=0;s.w.fetch=()=>{requests++;return new Promise(()=>{});};
        s.advance(1000);s.interact();s.advance(30000);s.interact();s.advance(60000);
        assert.equal(requests,0);assert.equal(s.prompt.classList.contains('hidden'),false);
        s.interact(s.password);s.advance(120000);assert.equal(s.logouts(),1);
    } finally {s.dom.window.close();}
});

test('expired and failed activity renewals never extend the browser deadline', async () => {
    for(const expired of [true,false]) {
        const s=setup(false);
        try {
            s.w.fetch=async()=>{if(!expired)throw new TypeError('offline');return {ok:false,status:401,json:async()=>({refreshed:false})};};
            s.advance(1000);s.interact();s.advance(30000);await settled();
            assert.equal(s.logouts(),expired?1:0);
            s.advance(120000);assert.equal(s.logouts(),1);
        } finally {s.dom.window.close();}
    }
});

test('enabling warnings on the server stops activity renewal on an already open page', async () => {
    const s=setup(false);
    try {
        let requests=0;s.w.fetch=async()=>{requests++;return {ok:false,status:403,json:async()=>({refreshed:false,warningEnabled:true,timeoutMs:120000})};};
        s.advance(1000);s.interact();s.advance(30000);await settled();
        s.advance(31000);s.interact();s.advance(60000);
        assert.equal(requests,1);assert.equal(s.prompt.classList.contains('hidden'),false);
    } finally {s.dom.window.close();}
});

test('failed requests remain throttled while the user keeps interacting during the final minute', async () => {
    const s=setup(false);
    try {
        let requests=0;s.w.fetch=async()=>{requests++;throw new TypeError('offline');};
        s.advance(1000);s.interact();s.advance(30000);await settled();
        s.advance(61000);s.interact();s.advance(61000);await settled();
        assert.equal(requests,2);
        for(const now of [62000,63000,64000]) {s.advance(now);s.interact();await settled();}
        assert.equal(requests,2);
        s.advance(91000);await settled();assert.equal(requests,3);
    } finally {s.dom.window.close();}
});

test('leaving a workspace ignores its pending activity response and cancels its timers', async () => {
    const s=setup(false);
    try {
        let resolve;s.w.fetch=()=>new Promise(done=>{resolve=done;});
        s.advance(1000);s.interact();s.advance(30000);
        s.w.dispatchEvent(new s.w.PageTransitionEvent('pagehide',{persisted:false}));
        resolve({ok:true,status:200,json:async()=>({refreshed:true,timeoutMs:120000,warningEnabled:false})});await settled();
        s.advance(300000);assert.equal(s.logouts(),0);
    } finally {s.dom.window.close();}
});

test('slow page initialization does not restart the full timeout after the HTML request', () => {
    const s = setup(true, {requestStartedAt:0, initializedAt:30000});
    try {
        s.advance(60000); assert.equal(s.prompt.classList.contains('hidden'), false);
        s.advance(120000); assert.equal(s.logouts(), 1);
    } finally { s.dom.window.close(); }
});

test('a full-page load uses navigation request timing before scripts initialize', () => {
    const s = setup(true, {navigationStartedAt:1000, initializedAt:31000});
    try {
        s.advance(61000); assert.equal(s.prompt.classList.contains('hidden'), false);
        s.advance(121000); assert.equal(s.logouts(), 1);
    } finally { s.dom.window.close(); }
});

test('a renewal submitted before expiry can succeed after the old countdown reaches zero', async () => {
    const s = setup();
    try {
        let resolve;
        s.w.fetch = () => new Promise(done => { resolve = done; });
        s.advance(119000); s.password.value = 'current'; s.stay.click();
        s.advance(121000); assert.equal(s.logouts(), 0);
        resolve({ok:true, status:200, json:async () => ({refreshed:true, timeoutMs:120000})}); await settled();
        assert.equal(s.prompt.classList.contains('hidden'), true);
        assert.equal(s.stay.disabled, false); assert.equal(s.logouts(), 0);
        s.advance(239000); assert.equal(s.logouts(), 1);
    } finally { s.dom.window.close(); }
});

test('renewal uses the server timeout and request start rather than response arrival', async () => {
    const s = setup();
    try {
        let resolve;
        s.w.fetch = () => new Promise(done => { resolve = done; });
        s.advance(60000); s.password.value = 'current'; s.stay.click();
        s.advance(65000);
        resolve({ok:true, status:200, json:async () => ({refreshed:true, timeoutMs:180000})}); await settled();
        s.advance(179999); assert.equal(s.prompt.classList.contains('hidden'), true);
        s.advance(180000); assert.equal(s.prompt.classList.contains('hidden'), false);
        s.advance(240000); assert.equal(s.logouts(), 1);
    } finally { s.dom.window.close(); }
});

test('warning off logs out untouched pages automatically without showing the modal', () => {
    const s = setup(false);
    try {
        s.advance(60000);
        assert.equal(s.prompt.classList.contains('hidden'), true);
        assert.equal(s.logouts(), 0);
        s.advance(120000);
        assert.equal(s.prompt.classList.contains('hidden'), true);
        assert.equal(s.logouts(), 1);
    } finally { s.dom.window.close(); }
});

test('warning off never shows a modal for edited forms, validation errors or selected uploads', () => {
    const cases = [
        ['edited text', s => {s.form.querySelector('input').value='unfinished';}],
        ['unsaved financial form', s => {s.form.dataset.unsavedFinancialForm='true';}],
        ['validation error', s => {s.form.insertAdjacentHTML('beforeend','<p data-workspace-form-error>Correct this value</p>');}],
        ['checkbox', s => {s.form.insertAdjacentHTML('beforeend','<input type="checkbox" name="enabled">');s.form.lastElementChild.checked=true;}],
        ['multi-select', s => {s.form.insertAdjacentHTML('beforeend','<select name="documents" multiple><option>A</option><option>B</option></select>');s.form.lastElementChild.options[1].selected=true;}],
        ['pending upload', s => {
            const upload=s.d.createElement('input');upload.type='file';upload.name='document';upload.disabled=true;
            Object.defineProperty(upload,'files',{value:[new s.w.File(['document'],'evidence.pdf')]});s.form.append(upload);
            s.d.dispatchEvent(new s.w.CustomEvent('workspace:form-pending',{detail:{form:s.form}}));s.form.remove();
        }]
    ];
    for (const [name, edit] of cases) {
        const s=setup(false);
        try {edit(s);s.advance(60000);assert.equal(s.prompt.classList.contains('hidden'),true,name);s.advance(120000);assert.equal(s.logouts(),1,name);}
        finally {s.dom.window.close();}
    }
});

test('warning off remains off when a field changes during the final minute', () => {
    const s=setup(false);
    try {
        s.advance(60000);s.advance(90000);
        const input=s.form.querySelector('input');input.value='unfinished';input.dispatchEvent(new s.w.Event('input',{bubbles:true}));
        assert.equal(s.prompt.classList.contains('hidden'),true);assert.equal(input.value,'unfinished');
        s.advance(120000);assert.equal(s.logouts(),1);
    } finally {s.dom.window.close();}
});

test('trusted activity still renews an edited form when warnings are disabled', async () => {
    const s=setup(false);
    try {
        let requests=0;s.w.fetch=async()=>{requests++;return {ok:true,status:200,json:async()=>({refreshed:true,timeoutMs:120000,warningEnabled:false})};};
        s.form.querySelector('input').value='unfinished';s.advance(1000);s.interact();s.advance(30000);await settled();
        assert.equal(requests,1);s.advance(61000);assert.equal(s.prompt.classList.contains('hidden'),true);assert.equal(s.logouts(),0);
        assert.equal(s.form.querySelector('input').value,'unfinished');s.advance(121000);assert.equal(s.logouts(),1);
    } finally {s.dom.window.close();}
});

test('a confirmed warning-off policy closes an already open warning in another tab', () => {
    let channel;
    class Channel {constructor(){channel=this;}postMessage(){}close(){}}
    const s=setup(true,{broadcastChannel:Channel});
    try {
        s.advance(60000);assert.equal(s.prompt.classList.contains('hidden'),false);s.advance(61000);
        channel.onmessage({data:{startedAt:61000,timeoutMs:120000,warningEnabled:false}});
        assert.equal(s.prompt.classList.contains('hidden'),true);assert.equal(s.d.body.classList.contains('session-timeout-active'),false);
        s.advance(121000);assert.equal(s.prompt.classList.contains('hidden'),true);assert.equal(s.logouts(),0);
        s.advance(181000);assert.equal(s.logouts(),1);
    } finally {s.dom.window.close();}
});

test('late wake after expiry logs out without granting extra time for unfinished work', () => {
    const s = setup(false);
    try {
        s.form.querySelector('input').value = 'unfinished';
        s.advance(125000); assert.equal(s.logouts(), 1);
        assert.equal(s.prompt.classList.contains('hidden'), true);
    } finally { s.dom.window.close(); }
});

test('verification sends the password and CSRF token, restores focus and retains unsaved values', async () => {
    const s = setup();
    try {
        const input = s.form.querySelector('input'); input.value = 'unsaved'; input.focus();
        let request;
        s.w.fetch = async (url, options) => { request = {url, options}; return {ok:true, status:200, json:async () => ({refreshed:true})}; };
        s.advance(60000); s.advance(60000);
        assert.equal(s.d.activeElement, s.password);
        s.password.value = ' password+&= ';
        s.stay.click(); await settled();
        assert.equal(request.url, '/session/keepalive');
        assert.equal(new URLSearchParams(request.options.body).get('password'), ' password+&= ');
        assert.equal(request.options.headers['X-CSRF-TOKEN'], 'masked-token');
        assert.equal(s.prompt.classList.contains('hidden'), true);
        assert.equal(s.password.value, ''); assert.equal(input.value, 'unsaved');
        assert.equal(s.d.activeElement, input); assert.equal(s.logouts(), 0);
        s.advance(119999); assert.equal(s.prompt.classList.contains('hidden'), true);
    } finally { s.dom.window.close(); }
});

test('failed verification leaves the warning usable for a successful retry', async () => {
    const s = setup();
    try {
        s.advance(60000); s.password.value = 'incorrect';
        s.w.fetch = async () => ({ok:false, status:403, json:async () => ({refreshed:false, message:'Wrong password'})});
        s.stay.click(); await settled();
        assert.equal(s.d.getElementById('sessionInactivityError').textContent, 'Wrong password');
        assert.equal(s.stay.disabled, false); assert.equal(s.password.disabled, false);
        assert.equal(s.d.activeElement, s.password);
        s.w.fetch = async () => ({ok:true, status:200, json:async () => ({refreshed:true})});
        s.password.value = 'correct'; s.stay.click(); await settled();
        assert.equal(s.prompt.classList.contains('hidden'), true);
    } finally { s.dom.window.close(); }
});

test('Logout Now bypasses dirty-form confirmation and beforeunload, including an already open discard dialog', () => {
    const s = setup();
    try {
        s.form.querySelector('input').value = 'unsaved';
        s.form.querySelector('a').click();
        assert.equal(s.d.getElementById('accounting-discard-modal').hidden, false);
        s.advance(60000);
        s.logout.querySelector('button').click();
        assert.equal(s.logouts(), 1);
        assert.equal(s.d.getElementById('accounting-discard-modal').hidden, true);
        const unload = new s.w.Event('beforeunload', {cancelable:true});
        s.w.dispatchEvent(unload); assert.equal(unload.defaultPrevented, false);
        s.logout.querySelector('button').click(); assert.equal(s.logouts(), 1);
    } finally { s.dom.window.close(); }
});

test('a stalled renewal has a bounded wait and a late response cannot undo logout', async () => {
    const s = setup();
    try {
        s.form.querySelector('input').value = 'unsaved';
        let resolve;
        s.w.fetch = () => new Promise(done => { resolve = done; });
        s.advance(119000); s.password.value = 'correct'; s.stay.click();
        s.advance(120000); assert.equal(s.logouts(), 0);
        s.advance(134000); await settled(); assert.equal(s.logouts(), 1);
        const unload = new s.w.Event('beforeunload', {cancelable:true}); s.w.dispatchEvent(unload);
        assert.equal(unload.defaultPrevented, false);
        resolve({ok:true, status:200, json:async () => ({refreshed:true})}); await settled();
        assert.equal(s.stay.disabled, true); assert.equal(s.prompt.classList.contains('hidden'), false);
        s.advance(240000); assert.equal(s.logouts(), 1);
    } finally { s.dom.window.close(); }
});

test('a renewal timeout before session expiry keeps the warning usable for retry', async () => {
    const s = setup();
    try {
        let signal;
        s.w.fetch = (_, options) => { signal = options.signal; return new Promise(() => {}); };
        s.advance(60000); s.password.value = 'correct'; s.stay.click();
        s.advance(75000); await settled();
        assert.equal(signal.aborted, true); assert.equal(s.logouts(), 0);
        assert.equal(s.stay.disabled, false); assert.equal(s.password.disabled, false);
        assert.equal(s.d.getElementById('sessionInactivityError').textContent, 'Please retry.');
        s.w.fetch = async () => ({ok:true, status:200, json:async () => ({refreshed:true, timeoutMs:120000})});
        s.stay.click(); await settled();
        assert.equal(s.prompt.classList.contains('hidden'), true);
    } finally { s.dom.window.close(); }
});

test('a delayed warning keeps the original expiry deadline', () => {
    const s = setup();
    try {
        s.advance(75000);
        assert.equal(s.d.getElementById('sessionInactivityCountdown').textContent, '45');
        s.advance(120000); assert.equal(s.logouts(), 1);
    } finally { s.dom.window.close(); }
});

test('a server-expired session exits without opening a discard confirmation', async () => {
    const s = setup();
    try {
        s.form.querySelector('input').value = 'unsaved'; s.advance(60000);
        s.w.fetch = async () => ({ok:false, status:401, json:async () => ({refreshed:false})});
        s.password.value = 'current'; s.stay.click(); await settled();
        assert.equal(s.logouts(), 1);
        assert.equal(s.d.getElementById('accounting-discard-modal').hidden, true);
    } finally { s.dom.window.close(); }
});

test('network and stale-page failures show recovery text rather than claiming a wrong password', async () => {
    const s = setup();
    try {
        s.advance(60000); s.password.value = 'current';
        s.w.fetch = async () => { throw new TypeError('Failed to fetch'); };
        s.stay.click(); await settled();
        assert.equal(s.d.getElementById('sessionInactivityError').textContent, 'Please retry.');
        s.w.fetch = async () => ({ok:false, status:403, json:async () => { throw new SyntaxError(); }});
        s.stay.click(); await settled();
        assert.equal(s.d.getElementById('sessionInactivityError').textContent, 'Please retry.');
        assert.equal(s.logouts(), 0); assert.equal(s.stay.disabled, false);
    } finally { s.dom.window.close(); }
});

test('the session warning contains keyboard focus above other dialogs', () => {
    const s = setup();
    try {
        s.advance(60000); s.advance(60000);
        s.form.querySelector('input').focus(); assert.equal(s.d.activeElement, s.password);
        s.password.dispatchEvent(new s.w.KeyboardEvent('keydown', {key:'Tab', shiftKey:true, bubbles:true, cancelable:true}));
        assert.equal(s.d.activeElement, s.stay);
        s.stay.dispatchEvent(new s.w.KeyboardEvent('keydown', {key:'Tab', bubbles:true, cancelable:true}));
        assert.equal(s.d.activeElement, s.password);
    } finally { s.dom.window.close(); }
});
