const test=require('node:test');
const assert=require('node:assert/strict');
const fs=require('node:fs');
const {JSDOM}=require('jsdom');
const source=name=>fs.readFileSync('src/main/resources/static/js/'+name+'.js','utf8');
const tick=()=>new Promise(resolve=>setTimeout(resolve,0));
const page=`<html><body class="aws-console" data-navigation-loading="Loading" data-navigation-error="Failed">
<span id="workspace-network-labels" data-check-url="/workspace/submissions/check"
 data-wait="Wait" data-offline="Offline" data-unsent="Unsent" data-safe="Safe" data-uncertain="Unknown"
 data-checking="Checking" data-confirmed="Confirmed" data-reference="Reference" data-check="Check" data-pending="Pending"></span>
<aside id="appSidebar"></aside><main class="shell-main"><form action="/finance/loan-records/submit" method="post">
<input type="hidden" name="_csrf" value="token"><input name="notes" value="Entered"><input type="file" name="proof">
<button name="action" value="record">Send</button></form></main></body></html>`;
function setup(send=()=>Promise.reject(new Error('Unexpected request')),historyState={}){
 const dom=new JSDOM(page,{url:'https://test.local/finance/loan-records',runScripts:'outside-only',pretendToBeVisual:true});
 const w=dom.window,d=w.document;
 w.history.replaceState(historyState,'');
 w.fetch=send;w.Headers=Headers;w.HTMLElement.prototype.scrollTo=()=>{};
 w.eval(source('workspace-navigation'));w.eval(source('ui-loading'));w.eval(source('workspace-network'));
 const form=d.querySelector('form'),button=d.querySelector('button');
 return {w,d,form,button,net:w.WorkspaceNetwork,submit:()=>form.requestSubmit(button),
   online:value=>{Object.defineProperty(w.navigator,'onLine',{value,configurable:true});w.dispatchEvent(new w.Event(value?'online':'offline'));},
   close:()=>{w.dispatchEvent(new w.PageTransitionEvent('pagehide'));w.close();}};
}

test('delayed messages follow actual pending time and clear on completion and reconnect',async t=>{
 const s=setup();t.after(s.close);
 s.w.eval(source('console-resource-details'));
 let now=0;
 Object.defineProperty(s.w.performance,'now',{value:()=>now});
 const text=()=>s.d.querySelector('.workspace-network-status')?.textContent || '';
 const finish=s.w.AppLoading.action(s.button);await tick();
 assert.equal(text(),'');
 now=3000;s.w.dispatchEvent(new s.w.Event('online'));await tick();assert.equal(text(),'Wait');
 const live=s.d.querySelector('.workspace-network-status');
 assert.equal(s.button.nextElementSibling,live);
 assert.equal(s.button.textContent,'Send');
 assert.equal(live.getAttribute('role'),'status');
 assert.equal(live.classList.contains('console-message'),false);
 assert.equal(live.childElementCount,0);
 now=8000;s.w.dispatchEvent(new s.w.Event('online'));assert.equal(text(),'Wait');
 s.online(false);assert.equal(text(),'Offline');
 s.online(true);assert.equal(text(),'Wait');
 finish();await tick();assert.equal(text(),'');
});

test('one plain message follows the current spinner and resets when work changes',async t=>{
 const s=setup();t.after(s.close);
 s.w.eval(source('console-resource-details'));
 const main=s.d.querySelector('main');
 let now=0;
 Object.defineProperty(s.w.performance,'now',{value:()=>now});
 const advance=async time=>{now=time;s.w.dispatchEvent(new s.w.Event('online'));await tick();};
 const live=()=>s.d.querySelector('.workspace-network-status');
 main.insertAdjacentHTML('beforeend','<table><tbody></tbody></table>');
 const table=main.querySelector('table');
 s.w.AppLoading.begin(table);await tick();
 await advance(2999);assert.equal(live(),null);
 await advance(3000);
 assert.ok(table.querySelector('.app-loading-spinner + .workspace-network-status'));
 assert.equal(table.querySelector('.console-message'),null);
 main.insertAdjacentHTML('afterbegin','<div class="workspace-loading-status" role="status"><span class="app-loading-spinner"></span></div>');
 await tick();assert.equal(live(),null);
 await advance(6000);
 const status=main.firstElementChild;
 assert.equal(status.querySelector('.app-loading-spinner').nextElementSibling,live());
 assert.equal(status.classList.contains('console-message'),false);
 assert.equal(live().textContent,'Wait');
 assert.equal(s.d.querySelectorAll('.workspace-network-status').length,1);
 s.online(false);await tick();assert.equal(status.lastElementChild.textContent,'Offline');
 s.online(true);status.remove();await tick();
 assert.ok(table.contains(live()));
 main.insertAdjacentHTML('afterend','<dialog open><div class="app-loading-status" role="status"><span class="app-loading-spinner"></span></div></dialog>');
 await tick();await advance(9000);
 const dialog=s.d.querySelector('dialog');
 assert.equal(dialog.querySelector('.app-loading-spinner').nextElementSibling,live());
 assert.equal(live().textContent,'Wait');
 dialog.remove();await tick();assert.ok(table.contains(live()));
 s.w.AppLoading.end(table);await tick();assert.equal(live(),null);
});

test('offline submissions stay local and are never automatically sent after reconnect',async t=>{
 let calls=0;
 const s=setup(()=>calls++);t.after(s.close);
 s.online(false);s.submit();await tick();
 assert.equal(s.form.querySelector('.submission-outcome').textContent,'Unsent');
 s.online(true);await tick();
 const leaving=new s.w.Event('beforeunload',{cancelable:true});
 s.w.dispatchEvent(leaving);
 assert.equal(leaving.defaultPrevented,true);
 s.w.confirm=()=>false;
 await s.w.WorkspaceNavigation.visit('/finance/accounts');
 assert.equal(calls,0);assert.equal(s.button.disabled,false);
 assert.equal(s.form.elements.notes.value,'Entered');
});

test('a dropped redirect is reconciled with the exact ID and CSRF, without posting again',async t=>{
 let rejectPost;
 const calls=[];
 const s=setup((url,options)=>{
    calls.push({url,options});
    if(calls.length===1)return new Promise((_,reject)=>{rejectPost=reject;});
    return Promise.resolve(Response.json({state:'CONFIRMED'}));
 });t.after(s.close);
 const proof=s.form.elements.proof;
 s.submit();s.submit();
 await s.w.WorkspaceNavigation.visit('/finance/accounts');
 assert.equal(calls.length,1);assert.equal(s.button.disabled,true);
 assert.equal(calls[0].options.body.get('action'),'record');
 rejectPost(new TypeError('lost'));await tick();await tick();
 const check=calls[1];
 assert.equal(check.url,'/workspace/submissions/check');
 assert.equal(check.options.body.get('_csrf'),'token');
 assert.equal(check.options.body.get('submissionId'),calls[0].options.headers['X-Submission-Id']);
 assert.equal(check.options.body.has('notes'),false);
 assert.equal(s.form.querySelector('.submission-outcome').dataset.state,'CONFIRMED');
 assert.equal(s.form.elements.proof,proof);assert.equal(s.form.elements.notes.value,'Entered');
 s.submit();await tick();assert.equal(calls.length,2);
});

test('only a fenced missing request permits a new explicit submission',async t=>{
 const ids=[];
 const s=setup(async (url,options)=>{
    if(url.endsWith('/check'))return Response.json({state:'NOT_RECEIVED'});
    ids.push(options.headers['X-Submission-Id']);throw new TypeError('offline');
 });t.after(s.close);
 s.submit();await tick();await tick();
 assert.equal(s.form.querySelector('.submission-outcome').textContent,'Safe');
 assert.equal(ids.length,1);
 assert.equal(s.w.history.state.pendingSubmissions,undefined);
 s.submit();await tick();await tick();
 assert.equal(ids.length,2);assert.notEqual(ids[0],ids[1]);
});

test('reload checks only the opaque reference and blocks a fresh submit after confirmation',async t=>{
 let calls=0;
 const s=setup(async url=>{
    if(url.endsWith('/check'))return Response.json({state:'UNCERTAIN'});
    throw new TypeError('lost');
 });
 s.submit();
 const state=s.w.history.state;
 assert.equal(state.pendingSubmissions.length,1);
 assert.doesNotMatch(JSON.stringify(state),/token|Entered|notes|proof/);
 await tick();await tick();
 assert.equal(s.form.hasAttribute('aria-busy'),false);
 s.close();
 const next=setup(async(url,init)=>{
    calls++;assert.ok(url.endsWith('/check'));
    assert.equal(init.body.get('submissionId'),state.pendingSubmissions[0]);
    return Response.json({state:'CONFIRMED'});
 },state);
 t.after(next.close);await tick();await tick();
 assert.equal(next.d.querySelector('.submission-outcome').dataset.state,'CONFIRMED');
 next.submit();await tick();assert.equal(calls,1);
});

test('offline after dispatch releases the form and resumes only the check',async t=>{
 let posts=0,checks=0;
 const s=setup(async url=>{
    if(url.endsWith('/check')){checks++;return Response.json({state:'CONFIRMED'});}
    posts++;s.online(false);throw new TypeError('connection dropped');
 });t.after(s.close);
 s.submit();await tick();await tick();
 assert.equal(s.form.inert,false);assert.equal(s.button.disabled,false);
 assert.equal(s.form.querySelector('.submission-outcome').dataset.state,'UNCERTAIN');
 s.w.confirm=()=>false;
 await s.w.WorkspaceNavigation.visit('/finance/accounts');
 assert.equal(checks,0);s.online(true);await tick();await tick();
 assert.equal(s.form.querySelector('.submission-outcome').dataset.state,'CONFIRMED');
 assert.equal(posts,1);assert.equal(checks,1);
});

test('a new register can start its read while the old scripts are being replaced',async t=>{
 const s=setup();t.after(s.close);
 s.w.dispatchEvent(new s.w.PageTransitionEvent('pagehide'));
 const controller=new s.w.AbortController();
 const result=await s.net.read(async()=>new Response('fresh'),'/finance/accounts',{signal:controller.signal});
 assert.equal(await result.text(),'fresh');
});

test('a failed status service cannot release or duplicate a write',async t=>{
 let posts=0;
 const s=setup(async url=>{
    if(url.endsWith('/check'))return new Response('',{status:503});
    posts++;throw new TypeError('lost');
 });t.after(s.close);
 s.submit();await tick();await tick();
 assert.equal(s.form.querySelector('.submission-outcome').dataset.state,'UNCERTAIN');
 s.submit();await tick();assert.equal(posts,1);
 assert.equal(s.form.elements.notes.value,'Entered');
});

test('public sign-in shows waiting feedback but never attempts a staff receipt or retry',async t=>{
 const dom=new JSDOM(page.replace('data-check-url','data-public'),{url:'https://test.local/login',runScripts:'outside-only'});
 const w=dom.window;t.after(()=>w.close());
 let now=0,calls=0,done;
 Object.defineProperty(w.performance,'now',{value:()=>now});
 w.fetch=()=>{calls++;return new Promise(resolve=>{done=resolve;});};
 w.eval(source('workspace-network'));
 assert.equal(w.WorkspaceNetwork,undefined);
 const request=w.authFetch('/login/mfa/check',{method:'POST'});
 now=8500;w.dispatchEvent(new w.Event('online'));
 assert.equal(w.document.querySelector('.workspace-network-status').textContent,'Wait');
 done(new Response('',{status:503}));await request;
 assert.equal(w.document.querySelector('.workspace-network-status'),null);
 assert.equal(calls,1);
});

test('uncertain outcome allows checking again but never replays the command',async t=>{
 let posts=0,checks=0;
 const s=setup(async url=>{
    if(url.endsWith('/check'))return Response.json({state:++checks===1?'RETURNED':'CONFIRMED'});
    posts++;return new Response('',{status:503});
 });t.after(s.close);
 s.submit();await tick();await tick();
 const notice=s.form.querySelector('.submission-outcome');
 assert.equal(notice.dataset.state,'UNCERTAIN');
 s.submit();await tick();assert.equal(posts,1);
 notice.querySelector('button').click();await tick();await tick();
 assert.equal(notice.dataset.state,'CONFIRMED');assert.equal(checks,2);assert.equal(posts,1);
});

test('safe reads resume once online, ignore cancelled work and never retry a denial',async t=>{
 const s=setup();t.after(s.close);let sends=0;
 const send=async()=>{sends++;return new Response('',{status:403});};
 s.online(false);
 const controller=new s.w.AbortController();
 const old=s.net.read(send,'/finance/accounts',{signal:controller.signal});
 const current=s.net.read(send,'/finance/loan-records',{});
 controller.abort();await assert.rejects(old,{name:'AbortError'});
 assert.equal(sends,0);s.online(true);assert.equal((await current).status,403);assert.equal(sends,1);
});

test('transient read failures back off, while write and download failures are never replayed',async t=>{
 const s=setup();t.after(s.close);let sends=0;
 const send=async()=>{sends++;return new Response('',{status:503});};
 await s.net.read(send,'/finance/accounts',{});assert.equal(sends,3);
 await s.net.read(send,'/finance/accounts',{method:'POST'});assert.equal(sends,4);
 await s.net.read(send,'/finance/accounts/export',{});assert.equal(sends,5);
 await s.net.read(send,'/staff/notifications/123/open',{});assert.equal(sends,6);
});

test('JSON actions preserve one active command and check a broken response body',async t=>{
 let checks=0,writes=0;
 const s=setup(async url=>{assert.ok(url.endsWith('/check'));checks++;return Response.json({state:'CONFIRMED'});});
 t.after(s.close);
 const send=async()=>{writes++;return new Response('{"partial"');};
 const command=()=>s.net.command(send,'/finance/batches/receipts/123/post',{method:'POST'});
 const results=await Promise.allSettled([command(),command()]);
 assert.ok(results.every(result=>result.reason.submissionReported));
 assert.equal(writes,1);assert.equal(checks,1);
 await assert.rejects(command(),{submissionReported:true});assert.equal(writes,1);
});
