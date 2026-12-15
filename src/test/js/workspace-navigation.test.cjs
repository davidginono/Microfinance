const {test}=require('node:test'),assert=require('node:assert/strict'),fs=require('node:fs');
const {JSDOM,requestInterceptor,VirtualConsole}=require('jsdom');
const read=name=>fs.readFileSync('src/main/resources/static/js/'+name,'utf8');
const runtime=read('workspace-navigation.js');
const init=`(()=>{const label=document.querySelector('h1').textContent;
window.initialized.push(label);
document.addEventListener('workspace:test',()=>window.commands.push(label));
document.addEventListener('DOMContentLoaded',()=>window.ready.push(label));
window.addEventListener('load',()=>window.loaded.push(label));
window.addEventListener('pagehide',()=>window.hidden.push(label));
window.__neoSelectEnhancerLoaded=true;
setTimeout(()=>window.late.push(label),200);
fetch('/pending').catch(()=>{});
document.querySelector('#command').onclick=()=>window.commands.push(label);
})();
`;
const discard=`<div id="accounting-discard-modal" hidden><div role="dialog" tabindex="-1"><button data-accounting-keep>Keep editing</button><div class="app-modal-actions"><button data-accounting-keep>Keep</button><button data-accounting-discard>Discard</button></div></div></div>`;
function html(title,guard=false){return `<!doctype html><html lang="en"><head><title>${title}</title><meta name="_csrf" content="${title}-csrf"><script src="/js/workspace-navigation.js" data-workspace-navigation></script><script src="/js/shell.js" defer></script><script src="/js/page.js" defer></script>${guard?'<script src="/js/accounting-form-ux.js" defer></script>':''}</head><body class="aws-console" data-navigation-loading="Loading workspace" data-navigation-error="Could not load" data-navigation-retry="Try again"><nav id="shellTopNav">Header</nav><aside id="appSidebar"><a href="/admin/dashboard">Dashboard</a><a href="/admin/users">Users</a><a href="/admin/settings-controls?section=loan">Products</a></aside><main class="shell-main"><h1 class="erp-page-title">${title}</h1><form class="accounting-create-form"><input name="name" value="Original"><button type="submit">Save</button></form><button id="command">Command</button></main>${guard?discard:''}</body></html>`;}
async function setup({guard=false,holdNavigation=false,pageScript=init,assets={},render=html}={}){
 const requests=[],failures=[],pages=new Map([['/admin/dashboard',render('Dashboard',guard)],['/admin/users',render('Users')],['/admin/settings-controls?section=loan',render('Products')]]);
 const resources={interceptors:[requestInterceptor(request=>{const name=new URL(request.url).pathname.split('/').pop();if(assets[name])return assets[name](request);return new Response(name==='page.js'?pageScript:read(name),{headers:{'Content-Type':'application/javascript'}});})]};
 const console=new VirtualConsole();console.on('jsdomError',error=>failures.push(error));
 const dom=new JSDOM(pages.get('/admin/dashboard'),{url:'http://localhost/admin/dashboard',runScripts:'dangerously',resources,pretendToBeVisual:true,virtualConsole:console,beforeParse(w){
   for(const key of ['initialized','commands','ready','loaded','hidden','late'])w[key]=[];
   w.matchMedia=()=>({matches:false,addEventListener(){}});w.scrollTo=()=>{};w.HTMLElement.prototype.scrollTo=()=>{};
   w.fetch=(url,options={})=>{const target=new URL(url,w.location.href),item={url:target,options};requests.push(item);if(target.pathname.startsWith('/card/') || (holdNavigation && (target.pathname==='/admin/users' || options.method==='POST')))return new Promise(resolve=>item.resolve=resolve);if(target.pathname==='/pending')return new Promise(()=>{});return Promise.resolve({ok:pages.has(target.pathname+target.search),url:target.href,headers:{get:()=> 'text/html'},text:async()=>pages.get(target.pathname+target.search) || '<h1>Denied</h1>'});};
 }});
 await new Promise(resolve=>dom.window.addEventListener('load',resolve,{once:true}));
 return {dom,w:dom.window,d:dom.window.document,requests,pages,failures};
}
const until=async predicate=>{for(let i=0;i<100;i++){if(predicate())return;await new Promise(resolve=>setTimeout(resolve,10));}assert.fail('Navigation did not settle');};

test('changing a workflow action or year loads its rule without submitting the editor',async()=>{
 for(const [area,name,current,next] of [['ADJUSTMENTS','operation','PROVISION','WRITE_OFF'],['YEAR_CLOSE','year','2026','2025']]){
  const path='/finance/approval-workflows/'+area;
  const render=title=>html(title).replace('</main>',`
   <form method="get" action="${path}" data-rule-filter><select name="${name}">
    <option selected>${current}</option><option>${next}</option>
   </select></form>
   <form method="post" action="/finance/approval-workflows/rule" data-workflow-rule>
    <input type="hidden" name="${name}" value="${current}"><select name="mode"><option>STAFF</option></select>
   </form></main>`);
  const {dom,w,d,requests,pages}=await setup({render,pageScript:read('workflow-settings.js')});
  try{
   const select=d.querySelector('[data-rule-filter] select');
   const change=()=>{select.value=next;select.dispatchEvent(new w.Event('change',{bubbles:true}));};
   const target=path+'?'+name+'='+next;
   change();
   await until(()=>d.querySelector('#workspace-navigation-feedback[role="alert"]'));
   assert.equal(select.value,current);
   assert.equal(d.querySelector('[data-workflow-rule] input').value,current);
   pages.set(target,html('New rule'));
   change();
   await until(()=>d.querySelector('h1').textContent==='New rule');
   assert.deepEqual(requests.map(r=>r.url.pathname+r.url.search),[target,target]);
   assert.ok(requests.every(r=>(r.options.method || 'GET')==='GET'));
  }finally{dom.window.close();}
 }
});

test('pending table rows start while the workspace initializes and have a single owner',async()=>{
 const {dom,w,d,requests}=await setup({holdNavigation:true});
 try{
  const visit=w.WorkspaceNavigation.visit('/admin/users');
  const page=requests.find(r=>r.url.pathname==='/admin/users');
  const view=html('Users').replace('</main>','<section data-table-fragment data-table-await-load></section></main>');
  page.resolve({ok:true,url:page.url.href,headers:{get:()=> 'text/html'},text:async()=>view});
  await visit;
  const region=d.querySelector('[data-table-fragment]');
  const rows=requests.filter(r=>r.url.href===page.url.href && r!==page);
  assert.equal(rows.length,1);
  assert.equal(new w.Headers(rows[0].options.headers).get('X-Requested-With'),'XMLHttpRequest');
  const pending=w.WorkspaceNavigation.takeTableRows(region);
  assert.ok(pending);assert.equal(w.WorkspaceNavigation.takeTableRows(region),undefined);
  rows[0].resolve({status:200,ok:true,headers:{get:()=> 'text/html'}});
  assert.equal((await pending.response).status,200);
 }finally{dom.window.close();}
});

test('session timing retains the workspace request start across delayed responses and initialization', async()=>{
 const {dom,w,d,requests}=await setup({holdNavigation:true});
 try{
  let now=10000;w.Date.now=()=>now;
  const oldPrompt=d.createElement('div');oldPrompt.id='sessionInactivityPrompt';oldPrompt.dataset.warningEnabled='true';d.body.append(oldPrompt);
  const visit=w.WorkspaceNavigation.visit('/admin/users');
  const pending=requests.find(r=>r.url.pathname==='/admin/users');
  now=20000;
  pending.resolve({ok:true,url:'http://localhost/admin/users',headers:{get:()=> 'text/html'},text:async()=>html('Users').replace('</main>','<div id="sessionInactivityPrompt" data-warning-enabled="false"></div></main>')});
  await visit;
  assert.equal(d.getElementById('sessionInactivityPrompt').dataset.clientRequestStartedAt,'10000');
  assert.equal(d.getElementById('sessionInactivityPrompt').dataset.warningEnabled,'false');assert.equal(oldPrompt.isConnected,false);
 }finally{dom.window.close();}
});

test('user access saves refresh the main content without replacing the shell or animating feedback',async()=>{
 const pageScript=init+`document.getElementById('header-child')?.addEventListener('click',()=>window.commands.push('header:'+document.querySelector('h1').textContent));`;
 const {dom,w,d,requests,failures}=await setup({guard:true,holdNavigation:true,pageScript});
 try{
  const main=d.querySelector('main'),form=d.querySelector('form'),button=form.querySelector('button'),header=d.getElementById('shellTopNav'),sidebar=d.getElementById('appSidebar'),link=sidebar.querySelector('a');
  header.insertAdjacentHTML('beforeend','<button id="header-child">Menu</button>');const headerChild=d.getElementById('header-child');
  headerChild.addEventListener('click',()=>w.commands.push('old-header'));
  const scrolls=[];w.scrollTo=options=>scrolls.push(options);w.HTMLElement.prototype.scrollTo=function(options){scrolls.push(options);};w.HTMLElement.prototype.scrollIntoView=function(options){scrolls.push(options);};
  Object.defineProperty(w,'scrollY',{value:700,configurable:true});
  form.method='post';form.action='/admin/users/USER1';form.dataset.accessEditForm='';
  form.insertAdjacentHTML('beforeend','<input type="hidden" name="_csrf" value="csrf-token"><input type="checkbox" name="claims" value="ONE" checked><input type="checkbox" name="claims" value="TWO" checked>');
  button.name='command';button.value='save';form.requestSubmit(button);
  await until(()=>requests.some(r=>r.options.method==='POST'));
  const post=requests.find(r=>r.options.method==='POST');assert.equal(form.dataset.workspaceSubmit,'recover');assert.equal(post.url.pathname,'/admin/users/USER1');
  assert.equal(post.options.body.get('_csrf'),'csrf-token');assert.deepEqual(post.options.body.getAll('claims'),['ONE','TWO']);assert.equal(post.options.body.get('command'),'save');
  const destination=html('Saved access').replace('<nav id="shellTopNav">Header</nav>','<nav id="shellTopNav">Updated header<button id="header-child">Menu</button></nav>').replace('</main>','<div data-workspace-flashbar><div data-toast-message="User updated." data-toast-type="success"></div></div></main>');
  post.resolve({ok:true,url:'http://localhost/admin/users/USER1',headers:{get:()=> 'text/html'},text:async()=>destination});
  await until(()=>d.querySelector('[data-app-toast]'));
  await new Promise(resolve=>setTimeout(resolve,180));
  assert.equal(w.document,d);assert.notEqual(d.querySelector('main'),main);assert.equal(d.getElementById('shellTopNav'),header);assert.equal(d.getElementById('appSidebar'),sidebar);assert.equal(sidebar.querySelector('a'),link);assert.equal(d.getElementById('header-child'),headerChild);
  assert.match(header.textContent,/Updated header/);headerChild.click();assert.deepEqual(w.commands,['header:Saved access']);
  assert.ok(scrolls.length);assert.ok(scrolls.every(call=>call.behavior==='instant'));assert.match(d.querySelector('[data-workspace-flashbar]').textContent,/User updated/);assert.deepEqual(failures,[]);
 }finally{dom.window.close();}
});

for(const action of ['/staff/settings/language','/app/settings/payment-details','/admin/settings-controls/otp-delivery','/admin/platform-settings/email'])test('settings save is handled in place: '+action,async()=>{
 const {dom,w,d,requests}=await setup({holdNavigation:true});
 try{
  const form=d.querySelector('form');form.method='post';form.action=action;form.requestSubmit(form.querySelector('button'));
  await until(()=>requests.some(r=>r.options.method==='POST'));assert.equal(form.dataset.workspaceSubmit,'recover');assert.equal(requests.filter(r=>r.options.method==='POST').length,1);
 }finally{dom.window.close();}
});

test('settings transport does not acquire native financial, external or opt-out commands',async()=>{
 const {dom,w,d,requests}=await setup();
 try{
  const form=d.querySelector('form');form.method='post';
  for(const action of ['/finance/vouchers/payment','/app/loan-applications','https://example.test/staff/settings/language']){
   form.action=action;const event=new w.SubmitEvent('submit',{bubbles:true,cancelable:true,submitter:form.querySelector('button')});form.dispatchEvent(event);
   assert.equal(event.defaultPrevented,false);assert.equal(form.hasAttribute('data-workspace-submit'),false);
  }
  form.action='/staff/settings/language';form.target='_blank';form.dispatchEvent(new w.SubmitEvent('submit',{bubbles:true,cancelable:true}));assert.equal(form.hasAttribute('data-workspace-submit'),false);
  form.target='_self';form.dataset.nativeNavigation='';form.dispatchEvent(new w.SubmitEvent('submit',{bubbles:true,cancelable:true}));
  assert.equal(form.hasAttribute('data-workspace-submit'),false);assert.equal(requests.some(r=>r.options.method==='POST'),false);
 }finally{dom.window.close();}
});

test('recoverable platform POST keeps values on a server error, then commits only the successful destination',async()=>{
 const {dom,w,d,requests,failures}=await setup({guard:true,holdNavigation:true});
 try{
  const main=d.querySelector('main'),form=d.querySelector('form'),input=form.querySelector('input'),button=form.querySelector('button');
  form.method='post';form.action='/admin/users';form.dataset.workspaceSubmit='recover';
  input.value='Edited platform setting';input.dispatchEvent(new w.Event('input',{bubbles:true}));
  // The guard binds opted-in forms during page initialization (this fixture already has its shared class).
  form.insertAdjacentHTML('beforeend','<input type="hidden" name="_csrf" value="csrf-token"><input type="password" name="password" value="still-here">');
  button.name='command';button.value='save';
  form.requestSubmit(button);form.dispatchEvent(new w.SubmitEvent('submit',{bubbles:true,cancelable:true,submitter:button}));
  await until(()=>requests.some(r=>r.options.method==='POST'));
  const posts=()=>requests.filter(r=>r.options.method==='POST');assert.equal(posts().length,1);
  assert.equal(posts()[0].options.body.get('_csrf'),'csrf-token');assert.equal(posts()[0].options.body.get('command'),'save');
  posts()[0].resolve({ok:true,url:'http://localhost/admin/dashboard',headers:{get:()=> 'text/html'},text:async()=>html('Dashboard').replace('</main>','<div data-workspace-response-error>Host is unavailable</div></main>')});
  await until(()=>!form.hasAttribute('aria-busy'));
  assert.equal(d.querySelector('main'),main);assert.equal(form.elements.name.value,'Edited platform setting');assert.equal(form.elements.password.value,'still-here');
  assert.match(form.querySelector('[data-workspace-form-error]').textContent,/Host is unavailable/);assert.equal(d.activeElement,form.querySelector('[data-workspace-form-error]'));
  assert.ok(form.querySelector('[data-workspace-form-error]').compareDocumentPosition(button)&w.Node.DOCUMENT_POSITION_FOLLOWING);
  assert.equal(button.disabled,false);assert.equal(w.location.pathname,'/admin/dashboard');assert.equal(d.querySelector('#workspace-navigation-feedback'),null);
  form.requestSubmit(button);await until(()=>posts().length===2);
  posts()[1].resolve({ok:true,url:'http://localhost/admin/users',headers:{get:()=> 'text/html'},text:async()=>html('Users')});
  await until(()=>w.location.pathname==='/admin/users');assert.equal(d.querySelector('h1').textContent,'Users');assert.deepEqual(failures,[]);
 }finally{dom.window.close();}
});

for(const notice of [
 '<p class="coa-error" role="alert">Payment date is closed.</p>',
 '<p class="coa-error" role="alert">Enter a reason to cancel.</p>',
 '<p class="coa-error" role="alert">Enter a reason to withdraw.</p>',
 '<p id="groupSetupForm.errors" class="coa-error">Check the group account.</p>',
 '<p class="field-error" role="alert">Choose a valid document.</p>'
])test('recoverable forms retain their live controls for an uninitialized server error: '+notice,async()=>{
 const {dom,w,d,requests}=await setup({holdNavigation:true});
 try{
  const main=d.querySelector('main'),form=d.querySelector('form'),button=form.querySelector('button');
  form.method='post';form.action='/disbursement/loan-applications/loan/finalize';form.enctype='multipart/form-data';form.dataset.workspaceSubmit='recover';
  form.insertAdjacentHTML('beforeend','<input type="hidden" name="requestKey" value="same-key"><input type="hidden" name="_csrf" value="csrf-token"><input type="date" name="date" value="2026-11-17"><textarea name="notes">Changed notes</textarea><select name="account"><option value="cash" selected>Cash</option></select><input type="checkbox" name="charge" value="one" checked><input type="file" name="attachments">');
  const upload=form.elements.attachments,files=[new w.File(['proof'],'proof.pdf',{type:'application/pdf'})];
  Object.defineProperty(upload,'files',{value:files});form.elements.name.value='Changed value';
  form.requestSubmit(button);await until(()=>requests.some(r=>r.options.method==='POST'));
  const destination=html('Returned form').replace('</main>','<dialog><p class="coa-error" role="alert">Print failed</p></dialog><p class="coa-error" role="alert" hidden>Unused error</p><p class="coa-error" role="alert"></p>'+notice+'</main>');
  requests.find(r=>r.options.method==='POST').resolve({ok:true,url:'http://localhost/admin/dashboard',headers:{get:()=> 'text/html'},text:async()=>destination});
  await until(()=>!form.hasAttribute('aria-busy'));
  assert.equal(d.querySelector('main'),main);assert.equal(form.elements.name.value,'Changed value');
  assert.equal(form.elements.date.value,'2026-11-17');assert.equal(form.elements.notes.value,'Changed notes');assert.equal(form.elements.account.value,'cash');assert.equal(form.elements.charge.checked,true);
  assert.equal(form.elements.attachments,upload);assert.equal(upload.files,files);assert.equal(upload.files[0].name,'proof.pdf');
  assert.equal(form.elements.requestKey.value,'same-key');assert.equal(form.elements._csrf.value,'csrf-token');
  assert.equal(form.querySelector('[data-workspace-form-error]').textContent,new w.DOMParser().parseFromString(notice,'text/html').body.textContent);
  assert.equal(button.disabled,false);assert.equal(form.inert,false);assert.equal(requests.filter(r=>r.options.method==='POST').length,1);
 }finally{dom.window.close();}
});

for(const mode of ['create','profile'])test('staff client '+mode+' passes validation to its live wizard without replacing values',async()=>{
 const {dom,w,d,requests}=await setup({holdNavigation:true});
 try{
  const form=d.querySelector('form');form.dataset.onboardingForm=mode;form.dataset.workspaceSubmit='recover';form.method='post';form.action='/finance/clients/onboarding/new';form.elements.name.value='Edited client';
  let returned;form.addEventListener('profile:validation-response',event=>{returned=event.detail;event.preventDefault();});
  form.requestSubmit(form.querySelector('button'));await until(()=>requests.some(r=>r.options.method==='POST'));
  const destination=html('Client form').replace('<form class="accounting-create-form">','<form data-onboarding-form="'+mode+'" class="accounting-create-form">').replace('</form>','<span class="field-error" id="name.errors">Check the name.</span></form>');
  requests.find(r=>r.options.method==='POST').resolve({ok:true,url:'http://localhost/finance/clients/onboarding/new',headers:{get:()=> 'text/html'},text:async()=>destination});
  await until(()=>!form.hasAttribute('aria-busy'));
  assert.equal(d.querySelector('form'),form);assert.equal(form.elements.name.value,'Edited client');assert.equal(returned?.dataset.onboardingForm,mode);assert.equal(returned.querySelector('.field-error').textContent,'Check the name.');assert.equal(form.querySelector('[data-workspace-form-error]'),null);
 }finally{dom.window.close();}
});

test('loan review submission shows its server validation error instead of a hidden print preview error',async()=>{
 const {dom,w,d,requests}=await setup({holdNavigation:true});
 try{
  const main=d.querySelector('main'),form=d.querySelector('form'),button=form.querySelector('button');
  form.method='post';form.action='/finance/loan-records/loan/submit-for-review';form.dataset.workspaceSubmit='recover';
  form.insertAdjacentHTML('beforeend','<input type="hidden" name="requestKey" value="review-request"><input type="hidden" name="_csrf" value="csrf-token">');
  const actions=d.createElement('div');actions.className='accounting-actions loan-form-actions';actions.dataset.formActions='';
  actions.innerHTML='<a href="/finance/loan-records/loan/edit">Edit</a>';actions.append(button);form.append(actions);
  form.requestSubmit(button);await until(()=>requests.some(r=>r.options.method==='POST'));
  const post=requests.find(r=>r.options.method==='POST');
  const destination=html('Loan details').replace('</main>','<dialog><div data-message-type="error" hidden>Could not open the print preview. Refresh</div></dialog><div class="loan-error-summary" data-workspace-response-error>Complete the client checks first.</div></main>');
  post.resolve({ok:true,url:'http://localhost/finance/loan-records/loan',headers:{get:()=> 'text/html'},text:async()=>destination});
  await until(()=>!form.hasAttribute('aria-busy'));
  assert.equal(d.querySelector('main'),main);
  const alert=form.querySelector('[data-workspace-form-error]');
  assert.equal(alert.textContent,'Complete the client checks first.');
  assert.equal(alert.nextElementSibling,actions);assert.equal(actions.children.length,2);assert.equal(d.activeElement,alert);
  assert.equal(post.options.body.get('requestKey'),'review-request');assert.equal(post.options.body.get('_csrf'),'csrf-token');
  assert.equal(requests.filter(r=>r.options.method==='POST').length,1);assert.equal(button.disabled,false);
 }finally{dom.window.close();}
});

for(const container of ['<div hidden>','<dialog>'])test('successful submission ignores unused error messages inside '+container,async()=>{
 const {dom,w,d,requests,failures}=await setup({holdNavigation:true});
 try{
  const form=d.querySelector('form');form.method='post';form.action='/finance/loan-records/loan/submit-for-review';form.dataset.workspaceSubmit='recover';
  form.requestSubmit(form.querySelector('button'));await until(()=>requests.some(r=>r.options.method==='POST'));
  const destination=html('Sent for review').replace('</main>',container+'<div class="coa-error" role="alert" data-message-type="error">Could not open the print preview. Refresh</div>'+(container==='<dialog>'?'</dialog>':'</div>')+'<p class="coa-error" role="alert"></p><p data-message-type="warning" role="alert">Keep the signed paper.</p></main>');
  requests.find(r=>r.options.method==='POST').resolve({ok:true,url:'http://localhost/finance/loan-records/loan',headers:{get:()=> 'text/html'},text:async()=>destination});
  await until(()=>w.location.pathname==='/finance/loan-records/loan');
  assert.equal(d.querySelector('h1').textContent,'Sent for review');assert.equal(d.querySelector('[data-workspace-form-error]'),null);
  assert.equal(requests.filter(r=>r.options.method==='POST').length,1);assert.deepEqual(failures,[]);
 }finally{dom.window.close();}
});

test('successful modal submission to the same register closes the dialog and reveals the saved notice',async()=>{
 const {dom,w,d,requests,pages,failures}=await setup({guard:true,holdNavigation:true});
 try{
  const form=d.querySelector('form'),button=form.querySelector('button'),modal=d.createElement('div');
  modal.className='app-modal-overlay is-open';modal.id='create-staff';
  modal.append(form);d.body.append(modal);form.method='post';form.action='/admin/users';form.dataset.workspaceSubmit='recover';
  w.sessionStorage.setItem('Saccos:open-modal',JSON.stringify({path:'/admin/users',modal:{type:'id',value:'create-staff'},at:Date.now()}));
  form.requestSubmit(button);await until(()=>requests.some(r=>r.options.method==='POST'));
  const destination=html('Users').replace('</main>','<div data-workspace-flashbar><div data-toast-message="Staff invitation sent" data-toast-type="success"></div></div></main><div id="create-staff" class="app-modal-overlay hidden" aria-hidden="true"><section class="app-modal-panel"><h2>Create staff</h2></section></div>');
  pages.set('/admin/users',destination);
  requests.find(r=>r.options.method==='POST').resolve({ok:true,url:'http://localhost/admin/users',headers:{get:()=> 'text/html'},text:async()=>destination});
  await until(()=>w.location.pathname==='/admin/users' && d.querySelector('[data-app-toast]'));
  assert.equal(d.querySelector('#create-staff').classList.contains('is-open'),false);
  assert.notEqual(d.getElementById('create-staff'),modal);
  assert.equal(d.querySelector('#create-staff').getAttribute('aria-hidden'),'true');
  assert.equal(d.body.classList.contains('overflow-hidden'),false);
  assert.equal(w.sessionStorage.getItem('Saccos:open-modal'),null);
  assert.match(d.querySelector('[data-workspace-flashbar]').textContent,/Staff invitation sent/);
  assert.equal(d.querySelector('[data-modal-toast-container]'),null);
  assert.deepEqual(failures,[]);
 }finally{dom.window.close();}
});

test('a platform modal without a dialog role stays open after a failed command and retains discard protection',async()=>{
 const {dom,w,d,requests}=await setup({guard:true,holdNavigation:true});
 try{
  const form=d.querySelector('form'),button=form.querySelector('button'),modal=d.createElement('div');
  modal.className='app-modal-overlay is-open';modal.append(form);d.body.append(modal);
  form.method='post';form.action='/admin/users';form.dataset.workspaceSubmit='recover';form.elements.name.value='Changed admin';
  form.elements.name.dispatchEvent(new w.Event('input',{bubbles:true}));
  form.requestSubmit(button);await until(()=>requests.some(r=>r.options.method==='POST'));
  requests.find(r=>r.options.method==='POST').resolve({ok:true,url:'http://localhost/admin/dashboard',headers:{get:()=> 'text/html'},text:async()=>html('Dashboard').replace('</main>','<div hidden data-toast-type="error" data-toast-message="Email is already used"></div></main>')});
  await until(()=>!form.hasAttribute('aria-busy'));
  assert.equal(form.closest('.app-modal-overlay'),modal);assert.ok(modal.classList.contains('is-open'));assert.equal(form.elements.name.value,'Changed admin');
  let closed=false;assert.equal(d.dispatchEvent(new w.CustomEvent('resource:before-close',{cancelable:true,detail:{modal,close:()=>closed=true}})),false);
  assert.equal(d.querySelector('#accounting-discard-modal').hidden,false);d.querySelector('.app-modal-actions [data-accounting-keep]').click();assert.equal(closed,false);assert.equal(form.elements.name.value,'Changed admin');
 }finally{dom.window.close();}
});

test('platform multipart and uncertain responses retain the form without an automatic POST retry',async()=>{
 const {dom,w,d,requests}=await setup({holdNavigation:true});
 try{
  const form=d.querySelector('form'),button=form.querySelector('button');form.method='post';form.action='/admin/users';form.enctype='multipart/form-data';form.dataset.workspaceSubmit='recover';
  form.insertAdjacentHTML('beforeend','<input type="file" name="logoFile"><input type="hidden" name="_csrf" value="csrf-token">');
  d.body.dataset.submissionError='Check whether the change was saved before submitting again.';
  form.requestSubmit(button);await until(()=>requests.some(r=>r.options.method==='POST'));
  const posts=requests.filter(r=>r.options.method==='POST');assert.ok(posts[0].options.body instanceof w.FormData);assert.equal(posts[0].options.body.get('_csrf'),'csrf-token');assert.ok(posts[0].options.body.get('logoFile') instanceof w.File);
  posts[0].resolve({ok:false,status:500,headers:{get:()=> 'text/html'}});
  await until(()=>!form.hasAttribute('aria-busy'));
  assert.ok(form.isConnected);assert.equal(button.disabled,false);assert.match(form.querySelector('[data-workspace-form-error]').textContent,/Check whether/);
  assert.equal(requests.filter(r=>r.options.method==='POST').length,1);assert.equal(d.querySelector('#workspace-navigation-feedback'),null);
 }finally{dom.window.close();}
});

test('page-edit return links retain the requested section fragment after fetching HTML',async()=>{
 const {dom,w,d,pages}=await setup();
 try{
  w.HTMLElement.prototype.scrollIntoView=function(){};
  pages.set('/admin/users',html('Settings').replace('</main>','<section id="email">Email delivery</section></main>'));
  await w.WorkspaceNavigation.visit('/admin/users#email');assert.equal(w.location.hash,'#email');assert.ok(d.querySelector('#email'));
 }finally{dom.window.close();}
});

test('focused form destinations enter with desktop navigation collapsed',async()=>{
 const {dom,w,d,pages}=await setup();
 try{
  w.matchMedia=()=>({matches:true,addEventListener(){}});d.documentElement.classList.remove('shell-sidebar-collapsed');
  pages.set('/admin/users',html('Edit settings').replace('</main>','<template data-resource-form-page></template></main>'));
  await w.WorkspaceNavigation.visit('/admin/users');assert.equal(d.documentElement.classList.contains('shell-sidebar-collapsed'),true);
 }finally{dom.window.close();}
});

const statementUrl=kind=>'/reports/financial/statements/example?kind='+kind;
function statementPage(kind){
 return html('Reports Preview').replace('</head>','<script src="/js/ui-loading.js" defer></script><script src="/js/financial-statements.js" defer></script><style>'+fs.readFileSync('src/main/resources/static/css/financial-statements.css','utf8')+'</style></head>')
 .replace('</main>',`<header class="erp-page-header"><form data-fs-export class="report-page-actions" action="/reports/financial/statements/example/export"><input type="hidden" name="kind" value="${kind}"><a data-print-action href="/reports/financial/statements/example/print?kind=${kind}">Print</a><button name="format" value="PDF">PDF</button></form></header>
 <div class="fs-workspace" data-tab-loading="Loading statement" data-tab-error="Could not load statement">
 <nav class="fs-tabs">${['POSITION','INCOME','TRIAL'].map(k=>`<a data-fs-tab="${k}" data-no-page-preloader="true" href="${statementUrl(k)}" ${kind===k?'aria-current="page"':''}>${k}</a>`).join('')}</nav>
 <div class="fs-toolbar"><details class="fs-view-settings"><summary>Settings</summary><select data-fs-font><option value="reference">Reference</option><option value="sans">Arial</option><option value="serif">Times</option><option value="mono">Courier</option></select><select data-fs-density><option value="compact">Compact</option><option value="comfortable">Comfortable</option></select><label data-fs-comparison-setting><input type="checkbox" data-fs-comparison checked>Comparison</label></details>
</div>
 <div data-fs-report-section data-ui-loading-region data-print-url="/reports/financial/statements/example/print?kind=${kind}" data-selection-kind="${kind==='TRIAL'?'POSITION':''}" data-line="${kind==='TRIAL'?'assets':''}">
  <article class="fs-paper-scroll" tabindex="0" data-fs-paper data-kind="${kind}"><h2>${kind}</h2><a data-fs-drilldown data-no-page-preloader="true" href="/reports/financial/statements/example/trial?kind=POSITION&line=assets">Details</a></article>
 </div>
 <div class="fs-preview-footer"><form data-fs-save class="fs-save-report" method="post" action="/reports/financial/statements/example/save"><input type="hidden" name="_csrf" value="token"><input type="hidden" name="kind" value="${kind}">${["selectionKind","line","account","page"].map(name=>`<input type="hidden" name="${name}">`).join("")}<button>Save Draft</button></form></div></div></main>`);
}

test('statement tabs load only the report section while preserving workspace, tabs, settings and page actions',async()=>{
 const {dom,w,d,pages,failures}=await setup();
 try{
  pages.set(statementUrl('POSITION'),statementPage('POSITION'));await w.WorkspaceNavigation.visit(statementUrl('POSITION'));
  const main=d.querySelector('main'),workspace=d.querySelector('.fs-workspace'),tabs=d.querySelector('.fs-tabs'),settings=d.querySelector('.fs-view-settings'),font=d.querySelector('[data-fs-font]'),save=d.querySelector('[data-fs-save]'),exportForm=d.querySelector('[data-fs-export]');
  settings.open=true;font.value='serif';font.dispatchEvent(new w.Event('change'));
  let release;const fetch=w.fetch;w.fetch=(url,options)=>new URL(url,w.location.href).searchParams.get('kind')==='INCOME'?new Promise(resolve=>{release=()=>resolve({ok:true,text:async()=>statementPage('INCOME')});}):fetch(url,options);
  tabs.querySelector('a[href*="INCOME"]').click();await until(()=>release);
  assert.equal(d.querySelector('main'),main);assert.equal(main.hasAttribute('aria-busy'),false);assert.equal(d.querySelector('#workspace-navigation-feedback'),null);
  assert.equal(d.querySelector('[data-fs-report-section]').getAttribute('aria-busy'),'true');assert.equal(w.getComputedStyle(d.querySelector('[data-fs-paper]')).visibility,'hidden');assert.ok(d.querySelector('[data-ui-loading-indicator] .app-loading-spinner'));assert.equal(d.querySelector('[data-ui-loading-indicator]').textContent,'');
  release();await until(()=>d.querySelector('[data-fs-paper]').dataset.kind==='INCOME');
  for(const [selector,node] of [['.fs-workspace',workspace],['.fs-tabs',tabs],['.fs-view-settings',settings],['[data-fs-font]',font],['[data-fs-save]',save],['[data-fs-export]',exportForm]])assert.equal(d.querySelector(selector),node);
  assert.equal(settings.open,true);assert.equal(save.querySelector('[name=kind]').value,'INCOME');assert.equal(save.querySelector('[name=_csrf]').value,'token');assert.equal(exportForm.querySelector('[name=kind]').value,'INCOME');assert.match(exportForm.querySelector('a').href,/kind=INCOME/);
  assert.equal(w.location.search,'?kind=INCOME');assert.equal(d.querySelector('.fs-tabs [aria-current]').textContent,'INCOME');assert.equal(d.querySelector('[data-ui-loading-indicator]'),null);
  font.value='sans';font.dispatchEvent(new w.Event('change'));assert.equal(d.querySelector('[data-fs-paper]').dataset.font,'sans');
  w.history.back();await until(()=>d.querySelector('[data-fs-paper]').dataset.kind==='POSITION');assert.equal(d.querySelector('main'),main);assert.equal(font.value,'serif');
  w.history.forward();await until(()=>release && d.querySelector('[data-ui-loading-indicator]'));release();await until(()=>d.querySelector('[data-fs-paper]').dataset.kind==='INCOME');assert.equal(font.value,'sans');assert.deepEqual(failures,[]);
 }finally{dom.window.close();}
});

test('Details requests a statement fragment and carries its selection into export and Save Draft',async()=>{
 const {dom,w,d,pages,requests}=await setup();
 try{
  const base='/reports/financial/statements/example';
  const trial=base+'/trial?kind=POSITION&line=assets',ledger=base+'/ledger/account';
  const nav='<a data-fs-nav="ledger" href="/reports/financial/statements/ledger">General ledger</a><a data-fs-nav="statements" href="/reports/financial/statements">Financial statements</a>';
  pages.set(statementUrl('POSITION'),statementPage('POSITION').replace('</aside>',nav+'</aside>').replace('<div class="fs-workspace"','<a data-fs-parent></a><div class="fs-workspace"'));
  pages.set(trial,statementPage('TRIAL').replace('href="'+trial+'"','href="'+ledger+'"'));
  pages.set(ledger,statementPage('LEDGER'));
  await w.WorkspaceNavigation.visit(statementUrl('POSITION'));
  const main=d.querySelector('main'), tabs=d.querySelector('.fs-tabs');
  d.querySelector('[data-fs-drilldown]').click();
  await until(()=>d.querySelector('[data-fs-paper]').dataset.kind==='TRIAL');
  const request=requests.find(entry=>entry.url.pathname===base+'/trial');
  assert.equal(request.options.headers['X-Statement-Fragment'],'report');
  assert.equal(d.querySelector('main'),main);
  assert.equal(d.querySelector('.fs-tabs'),tabs);
  assert.equal(d.querySelector('[data-fs-export] [name=line]').value,'assets');
  assert.equal(d.querySelector('[data-fs-save] [name=selectionKind]').value,'POSITION');
  d.querySelector('[data-fs-drilldown]').click();
  await until(()=>d.querySelector('[data-fs-paper]').dataset.kind==='LEDGER');
  assert.equal(d.querySelector('[data-fs-nav][aria-current="page"]').dataset.fsNav,'ledger');
  assert.equal(d.querySelector('[data-fs-parent]').textContent,'General ledger');
  w.history.back();
  await until(()=>d.querySelector('[data-fs-paper]').dataset.kind==='TRIAL');
  assert.equal(d.querySelector('[data-fs-nav][aria-current="page"]').dataset.fsNav,'statements');
  assert.equal(d.querySelector('[data-fs-parent]').textContent,'Financial statements');
  w.history.back();
  await until(()=>d.querySelector('[data-fs-paper]').dataset.kind==='POSITION');
  assert.equal(d.querySelector('[data-fs-export] [name=line]'),null);
 }finally{dom.window.close();}
});

test('failed or superseded statement requests retain the last report and support local retry',async()=>{
 const {dom,w,d,pages}=await setup();
 try{
  pages.set(statementUrl('POSITION'),statementPage('POSITION'));await w.WorkspaceNavigation.visit(statementUrl('POSITION'));
  const workspace=d.querySelector('.fs-workspace'),original=d.querySelector('[data-fs-paper]'),fetch=w.fetch;
  const requests=[];w.fetch=(url,options)=>new Promise(resolve=>requests.push({url,options,resolve}));
  d.querySelector('[data-fs-tab][href*="INCOME"]').click();await until(()=>requests.length===1);
  d.querySelector('[data-fs-tab][href*="TRIAL"]').click();await until(()=>requests.length===2);
  assert.equal(requests[0].options.signal.aborted,true);requests[0].resolve({ok:true,text:async()=>statementPage('INCOME')});requests[1].resolve({ok:false});
  await until(()=>d.querySelector('[data-ui-loading-error][role=alert]'));assert.equal(d.querySelector('.fs-workspace'),workspace);assert.equal(d.querySelector('[data-fs-paper]'),original);assert.equal(w.getComputedStyle(original).visibility,'visible');assert.equal(w.location.search,'?kind=POSITION');
  d.querySelector('[data-fs-tab][href*="TRIAL"]').click();await until(()=>requests.length===3);requests[2].resolve({ok:true,text:async()=>statementPage('TRIAL')});
  await until(()=>d.querySelector('[data-fs-paper]').dataset.kind==='TRIAL');assert.equal(d.querySelector('[data-fs-comparison-setting]').hidden,true);assert.equal(d.querySelector('[data-ui-loading-indicator]'),null);assert.equal(d.querySelector('#workspace-navigation-feedback'),null);
  w.fetch=fetch;
 }finally{dom.window.close();}
});

test('dashboard navigation reveals only initialized widgets and charts on first and repeat visits',async()=>{
 const {dom,w,d,pages,failures}=await setup();
 try{
  const board='<div data-dashboard-board="staff"><section data-dashboard-widget="review"><div class="erp-panel-header"><h2>Review</h2></div><div class="erp-panel-body"><div data-dashboard-chart><table data-chart-source><thead><tr><th>Status</th><th>Applications</th></tr></thead><tbody><tr><th>Waiting</th><td>2</td></tr></tbody></table></div></div></section></div>';
  pages.set('/accountant/dashboard',html('Accountant').replace('</head>','<style>'+fs.readFileSync('src/main/resources/static/css/ui-loading.css','utf8')+'</style></head>').replace('</main>',board+'</main>').replace('</body>','<template id="dashboard-labels" data-icons="/icons/"></template><script src="/js/dashboard-board.js" defer></script><script src="/js/dashboard-charts.js" defer></script></body>'));
  for(let visit=0;visit<2;visit++){
   await w.WorkspaceNavigation.visit('/accountant/dashboard');
   const root=d.querySelector('[data-dashboard-board]');assert.equal(root.hasAttribute('aria-busy'),false);
   assert.equal(d.querySelector('[data-chart-source]'),null);assert.ok(root.querySelector('.dashboard-chart svg'));assert.equal(w.getComputedStyle(root.querySelector('.dashboard-widget')).visibility,'visible');assert.equal(d.querySelectorAll('.dashboard-toolbar').length,1);
   await w.WorkspaceNavigation.visit('/admin/users');
  }
  assert.deepEqual(failures,[]);
 }finally{dom.window.close();}
});

test('a saved configuration initialized after its guard stays clean on an in-place workspace visit',async()=>{
 const {dom,w,d,pages}=await setup({pageScript:init+`if(document.querySelector('[data-normalize]'))document.querySelector('[name=name]').value='Saved configuration';`});
 try{
  pages.set('/admin/users',html('Users',true).replace('<script src="/js/page.js" defer></script><script src="/js/accounting-form-ux.js" defer></script>',
   '<script src="/js/accounting-form-ux.js" defer></script><script src="/js/page.js" defer></script>').replace('<main class="shell-main">','<main class="shell-main" data-normalize>'));
  await w.WorkspaceNavigation.visit('/admin/users');
  assert.equal(d.querySelector('[name=name]').value,'Saved configuration');
  await w.WorkspaceNavigation.visit('/admin/settings-controls?section=loan');
  assert.equal(d.querySelector('h1').textContent,'Products');
  await w.WorkspaceNavigation.visit('/admin/users');d.querySelector('[name=name]').value='Unsaved edit';
  await w.WorkspaceNavigation.visit('/admin/settings-controls?section=loan');
  assert.equal(d.querySelector('#accounting-discard-modal').hidden,false);
  assert.equal(d.querySelector('[name=name]').value,'Unsaved edit');
 }finally{dom.window.close();}
});

test('sidebar switches JSP documents in place, initializes destination controls once and keeps the preloader hidden',async()=>{
 const {dom,w,d,requests,failures}=await setup();
 try{
  const original=d,header=d.querySelector('#shellTopNav'),sidebar=d.querySelector('#appSidebar'),oldPending=requests.find(r=>r.url.pathname==='/pending');
  const integration={enabled:true};w.hostIntegration=integration;
  d.querySelector('a[href="/admin/users"]').click();await until(()=>w.loaded.includes('Users'));
  assert.equal(w.document,original);assert.equal(w.location.pathname,'/admin/users');assert.equal(d.title,'Users');
  assert.equal(d.querySelector('#shellTopNav'),header);assert.equal(d.querySelector('#appSidebar'),sidebar);
  assert.equal(w.hostIntegration,integration);
  assert.equal(d.querySelector('meta[name=_csrf]').content,'Users-csrf');assert.equal(d.querySelector('#pageSubmitPreloader'),null);
  assert.equal(oldPending.options.signal.aborted,true);assert.deepEqual([...w.ready],['Dashboard','Users']);assert.deepEqual([...w.loaded],['Dashboard','Users']);
  d.dispatchEvent(new w.Event('workspace:test'));d.querySelector('#command').click();assert.deepEqual([...w.commands],['Users','Users']);
  await w.WorkspaceNavigation.visit('/admin/dashboard');d.dispatchEvent(new w.Event('workspace:test'));
  assert.deepEqual([...w.commands],['Users','Users','Dashboard']);assert.deepEqual([...w.hidden],['Dashboard','Users']);assert.equal(failures.length,0);
 }finally{dom.window.close();}
});

test('shared scripts mount fresh controls without downloading again and respect version changes',async()=>{
 const loads=[];
 const shared=request=>{
  loads.push(new URL(request.url).pathname);
  return new Response(`(function mount(){
   window.WorkspaceNavigation.registerInitializer(mount);
   const label=document.querySelector('h1').textContent;
   document.addEventListener('shared:test',()=>window.commands.push(label));
   window.WorkspaceNavigation.onReady(()=>window.ready.push(label));
  })();`,{headers:{'Content-Type':'application/javascript'}});
 };
 const {dom,w,d,pages,failures}=await setup({pageScript:'/* page */',assets:{'shell.js':shared,'shell-v2.js':shared}});
 try{
  const products='/admin/settings-controls?section=loan';
  pages.set(products,pages.get(products).replace('/js/shell.js','/js/shell-v2.js'));
  for(const path of ['/admin/users',products,'/admin/dashboard']){
   await w.WorkspaceNavigation.visit(path);
   d.dispatchEvent(new w.Event('shared:test'));
  }
  assert.deepEqual(loads,['/js/shell.js','/js/shell-v2.js']);
  assert.deepEqual([...w.ready],['Dashboard','Users','Products','Dashboard']);
  assert.deepEqual([...w.commands],['Users','Products','Dashboard']);
  assert.deepEqual(failures,[]);
 }finally{dom.window.close();}
});

test('a denied notification poll stays stopped across workspaces until the user opens the bell',async()=>{
 const render=title=>html(title).replace('Header',`<button id="notificationToggle"></button>
  <span id="notificationBadge" class="inline-flex">3</span>
  <div id="notificationPanel"><a id="notificationViewAll" href="/staff/notifications"></a><div id="notificationPanelBody"></div></div>
  <button id="profileToggle"></button><div id="profilePanel"></div>`);
 const {dom,w,d,requests,failures}=await setup({render});
 try{
  const polls=()=>requests.filter(r=>r.url.pathname==='/header/notifications').length;
  const realFetch=w.fetch;
  w.fetch=(url,options)=>{
   if(url!=='/header/notifications')return realFetch(url,options);
   requests.push({url:new URL(url,w.location.href)});
   return Promise.resolve({ok:false,status:403});
  };
  d.dispatchEvent(new w.Event('visibilitychange'));
  await until(()=>d.querySelector('#notificationPanelBody [role=alert]'));
  assert.equal(d.querySelector('#notificationBadge').textContent,'');
  assert.equal(d.querySelector('#notificationViewAll').hasAttribute('href'),false);
  await w.WorkspaceNavigation.visit('/admin/users');
  d.dispatchEvent(new w.Event('visibilitychange'));
  assert.equal(polls(),1);
  d.getElementById('notificationToggle').click();
  await until(()=>d.querySelector('#notificationPanelBody [role=alert]'));
  assert.equal(polls(),2);
  assert.deepEqual(failures,[]);
 }finally{dom.window.close();}
});

test('page dependencies preload together while their initializers still run in order',async()=>{
 let release;
 const {dom,w,d,pages,failures}=await setup({assets:{
  'first.js':()=>new Promise(resolve=>{release=()=>resolve(new Response('window.commands.push("first");'));}),
  'second.js':()=>new Response('window.commands.push("second");')
 }});
 try{
  const destination=html('Users').replace('</head>',
   '<script defer src="/js/first.js"></script><script defer src="/js/second.js"></script></head>');
  pages.set('/admin/users',destination);
  const navigation=w.WorkspaceNavigation.visit('/admin/users');
  await until(()=>release);
  assert.ok(d.head.querySelector('link[rel="preload"][href$="/js/second.js"]'));
  assert.equal(d.head.querySelector('link[rel="preload"][href$="/js/shell.js"]'),null);
  assert.deepEqual([...w.commands],[]);
  release();
  await navigation;
  assert.deepEqual([...w.commands],['first','second']);
  await w.WorkspaceNavigation.visit('/admin/dashboard');
  assert.equal(d.head.querySelector('link[href$="/js/second.js"]'),null);
  assert.deepEqual(failures,[]);
 }finally{dom.window.close();}
});

test('a slow first sidebar visit opens on the original click', async t=>{
 const header=fs.readFileSync('src/main/webapp/WEB-INF/jsp/fragments/header.jspf','utf8');
 const [root,layout]=header.match(/<div [^>]*class="(?:aws-console-root|aws-app-shell) [^"]*"[^>]*>/g);
 // Native loads have body scripts. The navigation runtime removes them from incoming markup.
 const render=title=>html(title)
  .replace('<nav id="shellTopNav">','<script></script>\n'+root+'<nav id="shellTopNav">')
  .replace('<aside id="appSidebar">','<script></script>\n'+layout+'<aside id="appSidebar">')
  .replace('</main>','</main></div></div>');
 const {dom,w,d,requests,pages}=await setup({holdNavigation:true,render});
 try{
  const topbar=d.querySelector('#shellTopNav'),sidebar=d.querySelector('#appSidebar');
  t.mock.timers.enable({apis:['setTimeout']});
  d.querySelector('#appSidebar a[href="/admin/users"]').click();
  const [request]=requests.filter(item=>item.url.pathname==='/admin/users');
  t.mock.timers.tick(21000);
  assert.equal(request.options.signal.aborted,false);
  assert.ok(d.querySelector('#workspace-navigation-feedback[role="status"]'));
  t.mock.timers.reset();

  request.resolve(new Response(pages.get('/admin/users'),{headers:{'Content-Type':'text/html'}}));
  await until(()=>w.loaded.includes('Users') && !w.WorkspaceNavigation.restoring);
  assert.equal(w.location.pathname,'/admin/users');
  assert.equal(d.querySelector('#shellTopNav'),topbar);
  assert.equal(d.querySelector('#appSidebar'),sidebar);
  assert.equal(d.querySelector('#workspace-navigation-feedback'),null);
  assert.equal(requests.filter(item=>item.url.pathname==='/admin/users').length,1);
 }finally{dom.window.close();}
});

test('sidebar highlights a pending click immediately and restores the current item on failure or cancellation',async()=>{
 const {dom,w,d,requests}=await setup({holdNavigation:true});
 try{
  const sidebar=d.querySelector('#appSidebar');sidebar.classList.add('shell-sidebar-scroll');
  const [dashboard,users,products]=sidebar.querySelectorAll('a');
  dashboard.classList.add('shell-nav-active');dashboard.setAttribute('aria-current','page');
  const pending=()=>sidebar.querySelector('[data-workspace-nav-pending]');
  users.click();
  assert.equal(pending(),users);assert.equal(dashboard.getAttribute('aria-current'),'page');assert.equal(users.hasAttribute('aria-current'),false);
  assert.equal(d.querySelector('h1').textContent,'Dashboard');
  requests.at(-1).resolve({ok:false});await until(()=>d.querySelector('[role=alert]'));
  assert.equal(pending(),null);assert.equal(dashboard.getAttribute('aria-current'),'page');
  d.querySelector('[role=alert] button').click();assert.equal(pending(),users);
  const retry=requests.at(-1);
  dashboard.click();assert.equal(pending(),null);assert.equal(retry.options.signal.aborted,true);
  retry.resolve({ok:false});

  users.click();const stale=requests.at(-1);assert.equal(pending(),users);
  products.click();assert.equal(pending(),products);assert.equal(stale.options.signal.aborted,true);
  stale.resolve({ok:false});await until(()=>w.loaded.includes('Products'));
  assert.equal(pending(),null);assert.equal(w.location.search,'?section=loan');
 }finally{dom.window.close();}
});

test('Back and Forward restore server-rendered workspaces while query-only history keeps its current document',async()=>{
 const {dom,w,d}=await setup();try{
  await w.WorkspaceNavigation.visit('/admin/users');await w.WorkspaceNavigation.visit('/admin/settings-controls?section=loan');
  w.history.back();await until(()=>d.querySelector('h1').textContent==='Users');
  w.history.forward();await until(()=>d.querySelector('h1').textContent==='Products');
  const main=d.querySelector('main');w.history.pushState({table:true},'', '?section=loan&page=1');w.history.back();
  await until(()=>!w.location.search.includes('page=1'));assert.equal(d.querySelector('main'),main);
 }finally{dom.window.close();}
});

test('denied and failed requests retain the current workspace and offer a local retry',async()=>{
 const {dom,w,d,pages}=await setup();try{
  pages.delete('/admin/users');const input=d.querySelector('input');input.value='Unsaved';
  await w.WorkspaceNavigation.visit('/admin/users');assert.equal(w.location.pathname,'/admin/dashboard');assert.equal(d.querySelector('input'),input);assert.equal(input.value,'Unsaved');
  assert.equal(d.querySelector('[role=alert]').textContent,'Could not loadTry again');
  pages.set('/admin/users',html('Users'));d.querySelector('[role=alert] button').click();await until(()=>w.loaded.includes('Users'));
  assert.equal(d.querySelector('[role=alert]'),null);
 }finally{dom.window.close();}
});

test('existing dirty form confirmation preserves edits and resumes sidebar navigation only after Discard',async()=>{
 const {dom,w,d,requests}=await setup({guard:true});try{
  d.querySelector('input[name=name]').value='Edited';d.querySelector('a[href="/admin/users"]').click();
  assert.equal(d.querySelector('#accounting-discard-modal').hidden,false);assert.equal(requests.some(r=>r.url.pathname==='/admin/users'),false);
  d.querySelector('[data-accounting-keep]').click();assert.equal(d.querySelector('input[name=name]').value,'Edited');
  d.querySelector('a[href="/admin/users"]').click();d.querySelector('[data-accounting-discard]').click();await until(()=>w.loaded.includes('Users'));
  assert.equal(w.location.pathname,'/admin/users');assert.equal(d.querySelector('#accounting-discard-modal'),null);
 }finally{dom.window.close();}
});

test('rapid choices abort superseded navigation and never mount a stale destination',async()=>{
 const {dom,w,d}=await setup();try{
  // The native fetch captured by the runtime reads this test page map asynchronously.
  const first=w.WorkspaceNavigation.visit('/admin/users'),second=w.WorkspaceNavigation.visit('/admin/settings-controls?section=loan');
  await Promise.all([first,second]);assert.equal(d.querySelector('h1').textContent,'Products');assert.equal(w.initialized.includes('Users'),false);
  const link=d.createElement('a');link.href='https://example.test';assert.equal(w.WorkspaceNavigation.handles(link),false);
  link.href='/admin/users';link.download='export';assert.equal(w.WorkspaceNavigation.handles(link),false);
 }finally{dom.window.close();}
});

test('permission denials keep the workspace and form values with a notice and no retry', async()=>{
 const {dom,w,d,requests}=await setup({holdNavigation:true});try{
  d.body.insertAdjacentHTML('afterbegin','<span hidden id="workspace-access-labels" data-permission-title="You need permissions" data-permission-help="Ask your administrator for access."></span>');
  const message='You need the Loan recording – Create permission to continue.';
  const denied=()=>new Response(JSON.stringify({code:'MISSING_PERMISSION',message}),{
   status:403,headers:{'Content-Type':'application/problem+json'}
  });
  const input=d.querySelector('input[name=name]');
  input.value='Unsaved loan';
  const visit=w.WorkspaceNavigation.visit('/admin/users');
  const get=requests.find(r=>r.url.pathname==='/admin/users');
  assert.equal(get.options.headers['X-Workspace-Request'],'1');
  get.resolve(denied());
  await visit;
  const notice=d.querySelector('[role=alert]');
  assert.ok(notice.textContent.includes(message));
  assert.equal(notice.querySelector('.workspace-permission-title').textContent,'You need permissions');
  assert.equal(notice.querySelector('[data-permission-message]').textContent,message);
  assert.ok(notice.textContent.includes('Ask your administrator for access.'));
  assert.equal(d.querySelectorAll('[role=alert]').length,1);
  assert.equal(notice.querySelector('.workspace-navigation-actions .btn-neutral'),null);
  assert.equal(w.location.pathname,'/admin/dashboard');
  assert.equal(d.querySelector('input[name=name]'),input);
  assert.equal(input.value,'Unsaved loan');
  assert.equal(d.querySelector('main').hasAttribute('aria-busy'),false);

  const form=input.form;
  form.action='/admin/users';
  form.method='post';
  form.dataset.workspaceSubmit='recover';
  form.requestSubmit();
  requests.find(r=>r.options.method==='POST').resolve(denied());
  await until(()=>form.querySelector('[data-workspace-form-error] [data-permission-message]')?.textContent===message);
  assert.equal(form.querySelector('.workspace-permission-title').textContent,'You need permissions');
  assert.equal(input.value,'Unsaved loan');
  assert.equal(form.querySelector('[data-workspace-form-error] button'),null);
  assert.equal(requests.filter(r=>r.options.method==='POST').length,1);
 }finally{dom.window.close();}
});

test('the new loan link preserves an HTML permission notice without loading the error page into the shell', async()=>{
 const {dom,w,d,requests}=await setup();try{
  const shell=d.querySelector('main');
  const message='You need the Loan recording – Create permission to continue.';
  w.showToast=()=>{throw new Error('The notification stack is unavailable');};
  for(const status of [403,200]){
   const visit=w.WorkspaceNavigation.visit('/card/finance/loan-records/new');
   requests.filter(r=>r.url.pathname==='/card/finance/loan-records/new').at(-1).resolve(new Response(
    '<p role="alert" data-workspace-denial="MISSING_PERMISSION">'+message+'</p>',
    {status,headers:{'Content-Type':'text/html; charset=UTF-8'}}
   ));
   await visit;
   const notice=shell.querySelector('#workspace-navigation-feedback');
   assert.ok(notice.textContent.includes(message));
   assert.equal(notice.querySelector('.btn-neutral'),null);
   assert.equal(d.querySelector('main'),shell);
   assert.equal(w.location.pathname,'/admin/dashboard');
  }
 }finally{dom.window.close();}
});

test('localized permissions from HTML and JSON use a single safe notice below the breadcrumb', async()=>{
 const {dom,w,d,requests}=await setup();try{
  const main=d.querySelector('main');
  main.insertAdjacentHTML('afterbegin','<nav class="erp-page-path">Mikopo</nav>');
  const title='Unahitaji ruhusa', message='Unahitaji ruhusa ya Kurekodi mikopo – Unda ili kuendelea.';
  for(const [type,body] of [
    ['text/html','<section role="alert" data-workspace-denial="MISSING_PERMISSION"><h1 class="workspace-permission-title">'+title+'</h1><span data-permission-message>'+message+'</span></section>'],
    ['application/json',JSON.stringify({code:'MISSING_PERMISSION',title,message})]
  ]){
   const visit=w.WorkspaceNavigation.visit('/card/permission');
   requests.at(-1).resolve(new Response(body,{status:403,headers:{'Content-Type':type}}));
   await visit;
   const alert=main.querySelector('.erp-page-path + [role=alert]');
   assert.equal(alert.querySelector('.workspace-permission-title').textContent,title);
   assert.equal(alert.querySelector('[data-permission-message]').textContent,message);
   assert.equal(main.querySelectorAll('[role=alert]').length,1);
   assert.equal(alert.querySelector('.btn-neutral'),null);
   assert.equal(main.hasAttribute('aria-busy'),false);
  }
 }finally{dom.window.close();}
});

test('a denied repayment schedule shows the named permission inside the section or modal', async()=>{
 const {dom,w,d,requests}=await setup();
 try{
  w.eval(read('ui-loading.js'));
  d.querySelector('main').insertAdjacentHTML('beforeend',
   '<section data-repayment-schedule-section="true" data-repayment-schedule-url="/card/schedule">' +
   '<button data-repayment-schedule-refresh>Refresh</button><div class="erp-table-wrap">' +
   '<table><tbody data-repayment-schedule-body><tr><td>Existing schedule</td></tr></tbody></table></div></section>');
  const fragment=fs.readFileSync('src/main/webapp/WEB-INF/jsp/fragments/repayment-schedule-hydration.jspf','utf8');
  w.eval(fragment.trim().slice('<script>'.length,-'</script>'.length));
  w.SaccosRepaymentSchedule.open('/card/schedule-modal','Repayment schedule');
  const message='You need the Repayments – View permission to continue.';
  for(const request of requests.filter(item=>item.url.pathname.startsWith('/card/schedule'))) {
   request.resolve(new Response(JSON.stringify({code:'MISSING_PERMISSION',message}),{
    status:403,headers:{'Content-Type':'application/problem+json'}
   }));
  }
  await until(()=>d.querySelectorAll('.erp-table-wrap [role=alert]').length===2);
  const section=d.querySelector('[data-repayment-schedule-section]');
  const modal=d.querySelector('[data-repayment-schedule-modal]');
  assert.equal(section.querySelector('[role=alert] [data-permission-message]').textContent,message);
  assert.equal(section.querySelector('tbody').textContent,'Existing schedule');
  assert.equal(section.querySelector('button').disabled,false);
  assert.equal(modal.querySelector('[role=alert] [data-permission-message]').textContent,message);
  assert.equal(modal.querySelector('[data-repayment-modal-message]').textContent,'');
  assert.equal(modal.querySelector('tbody').textContent,'');
  assert.equal(d.querySelectorAll('.app-loading-spinner').length,0);
 }finally{dom.window.close();}
});

test('a denied in-page request restores the existing region without offering a retry', async()=>{
 const {dom,w,d,requests}=await setup();try{
  w.eval(read('ui-loading.js'));
  const region=d.createElement('section');
  region.dataset.uiLoadingRegion='';
  region.innerHTML='<h2>Report</h2><p>Current results</p>';
  d.querySelector('main').append(region);
  const results=region.querySelector('p');
  w.AppLoading.begin(region,{table:false,replace:true});
  const pending=w.fetch('/card/report');
  const request=requests.find(item=>item.url.pathname==='/card/report');
  assert.equal(request.options.headers['X-Workspace-Request'],'1');
  request.resolve(new Response(null,{status:403}));
  assert.equal(w.WorkspaceNavigation.showDenial(await pending,region),true);
  assert.equal(region.querySelector('p'),results);
  assert.equal(region.querySelector('[role=alert]').textContent,'You do not have access to this page or action.');
  assert.equal(region.querySelector('[role=alert] button'),null);
  assert.equal(region.hasAttribute('aria-busy'),false);
 }finally{dom.window.close();}
});

test('Back from a changed form restores the current URL on cancellation and preserves forward history after Discard',async()=>{
 const {dom,w,d,pages}=await setup();try{
  pages.set('/admin/users',html('Users',true));await w.WorkspaceNavigation.visit('/admin/users');d.querySelector('input[name=name]').value='Edited';
  w.history.back();await until(()=>d.querySelector('#accounting-discard-modal')?.hidden===false);await until(()=>w.location.pathname==='/admin/users');
  assert.equal(d.querySelector('h1').textContent,'Users');assert.equal(d.querySelector('input[name=name]').value,'Edited');
  d.querySelector('[data-accounting-discard]').click();await until(()=>d.querySelector('h1').textContent==='Dashboard');
  w.history.forward();await until(()=>d.querySelector('h1').textContent==='Users');assert.equal(d.querySelector('input[name=name]').value,'Original');
 }finally{dom.window.close();}
});

test('missing workspace shells cannot replace the authorized document',async()=>{
 const {dom,w,d,pages}=await setup();try{
  const form=d.querySelector('form');pages.set('/admin/users','<body class="aws-console"><main class="shell-main">Access denied</main></body>');
  await w.WorkspaceNavigation.visit('/admin/users');assert.equal(d.querySelector('form'),form);assert.equal(w.location.pathname,'/admin/dashboard');
  assert.equal(d.querySelector('[role=alert]').textContent,'Could not loadTry again');
 }finally{dom.window.close();}
});

test('workspace data sections settle independently, retain form values and expose local Retry',async()=>{
 const {dom,w,d,pages,requests}=await setup();try{
  const card=id=>`<section data-dashboard-source="usage" data-dashboard-url="/card/${id}"><h2>${id}</h2><input name="memo" value="Original"><span data-dashboard-metric="activeUsers">—</span><div data-dashboard-data-status></div><button data-dashboard-retry hidden>Retry</button></section>`;
  pages.set('/admin/users',html('Users').replace('</main>',card('one')+card('two')+'</main>').replace('</head>','<script src="/js/ui-loading.js" defer></script><script src="/js/dashboard-data.js" defer></script></head>').replace('</body>','<template id="dashboard-labels" data-loading="Loading" data-load-error="Unavailable"></template></body>'));
  await w.WorkspaceNavigation.visit('/admin/users');
  const pending=requests.filter(r=>r.url.pathname.startsWith('/card/')),one=d.querySelector('[data-dashboard-url="/card/one"]'),two=d.querySelector('[data-dashboard-url="/card/two"]');
  assert.equal(pending.length,2);assert.equal(d.querySelectorAll('.app-loading-spinner').length,2);
  const payload=value=>({activeUsers:value,activeSessions:value,pageViews:value,logins:value,timeline:[]});
  pending[0].resolve({ok:true,json:async()=>payload(7)});await until(()=>one.querySelector('[data-dashboard-metric]').textContent==='7');
  assert.equal(one.querySelector('.app-loading-spinner'),null);assert.equal(two.querySelectorAll('.app-loading-spinner').length,1);
  const input=two.querySelector('input');input.value='Keep my entry';pending[1].resolve({ok:false});await until(()=>!two.querySelector('[data-dashboard-retry]').hidden);
  assert.equal(two.querySelector('.app-loading-spinner'),null);assert.equal(two.querySelector('input'),input);assert.equal(input.value,'Keep my entry');
  two.querySelector('[data-dashboard-retry]').click();const retried=requests.at(-1);assert.equal(two.querySelectorAll('.app-loading-spinner').length,1);
  retried.resolve({ok:true,json:async()=>payload(9)});await until(()=>two.querySelector('[data-dashboard-metric]').textContent==='9');
  assert.equal(two.querySelector('.app-loading-spinner'),null);assert.equal(two.querySelector('[data-dashboard-retry]').hidden,true);assert.equal(input.value,'Keep my entry');
 }finally{dom.window.close();}
});

test('mobile workspace switches preserve the remembered desktop sidebar choice',async()=>{
 const {dom,w}=await setup();try{
  w.WorkspaceNavigation.rememberSidebar(true);await w.WorkspaceNavigation.visit('/admin/users');
  assert.equal(w.WorkspaceNavigation.sidebarCollapsed,true);assert.equal(w.document.documentElement.classList.contains('shell-sidebar-collapsed'),false);
  w.WorkspaceNavigation.rememberSidebar(false);await w.WorkspaceNavigation.visit('/admin/settings-controls?section=loan');assert.equal(w.WorkspaceNavigation.sidebarCollapsed,false);
 }finally{dom.window.close();}
});

test('selecting the current workspace cancels a pending switch and keeps entered values',async()=>{
 const {dom,w,d,requests}=await setup();try{
  const input=d.querySelector('input[name=name]');input.value='Retain this';
  const pending=w.WorkspaceNavigation.visit('/admin/users');await w.WorkspaceNavigation.visit('/admin/dashboard');await pending;
  assert.equal(requests.find(r=>r.url.pathname==='/admin/users').options.signal.aborted,true);
  assert.equal(d.querySelector('h1').textContent,'Dashboard');assert.equal(d.querySelector('input[name=name]'),input);assert.equal(input.value,'Retain this');assert.equal(d.querySelector('#workspace-navigation-feedback'),null);
 }finally{dom.window.close();}
});

test('in-place register loads and navigation errors keep the breadcrumb first',async()=>{
 const {dom,w,d,pages,failures}=await setup();
 try {
  w.ResizeObserver=class{observe(){}};
  pages.set('/admin/users',html('Users').replace('<main class="shell-main">','<main class="shell-main"><div class="shell-content-frame"><div data-workspace-flashbar><div data-toast-message="Saved" data-toast-type="success"></div></div><div class="erp-page-header" data-aws-page-header><p class="erp-breadcrumb">Admin Tools / Users</p></div>').replace('</main>','</div></main>'));
  await w.WorkspaceNavigation.visit('/admin/users');
  const main=d.querySelector('main'),path=main.querySelector('.erp-page-path'),bar=main.querySelector('[data-workspace-flashbar]');
  assert.equal(main.firstElementChild,path);
  assert.equal(path.nextElementSibling,bar);
  assert.equal(bar.querySelector('[data-toast-text]').textContent,'Saved');
  await w.WorkspaceNavigation.visit('/admin/unavailable');
  assert.equal(main.firstElementChild,path);
  assert.equal(path.nextElementSibling,d.querySelector('#workspace-navigation-feedback'));
  d.querySelector('.workspace-navigation-dismiss').click();
  assert.equal(path.nextElementSibling,bar);
  assert.deepEqual(failures,[]);
 } finally {dom.window.close();}
});

test('a first visit uses the normal workspace spinner and restores inputs on failure or cancellation',async()=>{
 const {dom,w,d,requests}=await setup({holdNavigation:true});try{
  const main=d.querySelector('main'),header=d.querySelector('#shellTopNav'),input=d.querySelector('input');input.value='Keep my entry';
  const visit=w.WorkspaceNavigation.visit('/admin/users'),pending=requests.find(r=>r.url.pathname==='/admin/users');
  const status=d.querySelector('#workspace-navigation-feedback');
  assert.equal(status.textContent,'');assert.equal(status.getAttribute('aria-label'),'Loading workspace');
  assert.equal(status.querySelector('.app-loading-spinner').dataset.loadingSize,'workspace');assert.equal(status.classList.contains('workspace-loading-status'),true);
  assert.equal(status.querySelector('.app-loading-spinner').getAttribute('aria-hidden'),'true');
  assert.equal(main.classList.contains('is-workspace-pending'),true);assert.equal(main.getAttribute('aria-busy'),'true');
  assert.equal(d.querySelector('#shellTopNav'),header);assert.equal(d.querySelector('input'),input);
  pending.resolve({ok:false});await visit;
  assert.equal(main.classList.contains('is-workspace-pending'),false);assert.equal(main.hasAttribute('aria-busy'),false);
  assert.equal(input.value,'Keep my entry');assert.equal(d.querySelector('.app-loading-spinner'),null);
  assert.equal(d.querySelector('[role=alert] button').textContent,'Try again');
  const dismiss=d.querySelector('[role=alert] .workspace-navigation-dismiss');
  assert.equal(dismiss.getAttribute('aria-label'),'Dismiss notification');
  dismiss.focus();dismiss.click();
  assert.equal(d.querySelector('#workspace-navigation-feedback'),null);
  assert.equal(d.activeElement,main.querySelector('h1'));
  assert.equal(input.value,'Keep my entry');
  const cancelled=w.WorkspaceNavigation.visit('/admin/users');const last=requests.at(-1);
  await w.WorkspaceNavigation.visit('/admin/dashboard');last.resolve({ok:false});await cancelled;
  assert.equal(last.options.signal.aborted,true);assert.equal(main.classList.contains('is-workspace-pending'),false);
  assert.equal(d.querySelector('#workspace-navigation-feedback'),null);assert.equal(input.value,'Keep my entry');
 }finally{dom.window.close();}
});

test('return navigation keeps the shell beside a blank canvas with one dark workspace spinner',async()=>{
 const {dom,w,d,pages,requests}=await setup();try{
  d.querySelector('main').insertAdjacentHTML('beforeend','<section class="erp-panel"><h2>Dashboard card</h2></section>');
  await w.WorkspaceNavigation.visit('/admin/users');
  const css=d.createElement('style');css.textContent=fs.readFileSync('src/main/resources/static/css/ui-loading.css','utf8');d.head.append(css);
  const main=d.querySelector('main'),sidebar=d.querySelector('#appSidebar'),header=d.querySelector('#shellTopNav');
  let resolve;pages.set('/admin/dashboard',new Promise(done=>resolve=done));
  const pending=w.WorkspaceNavigation.visit('/admin/dashboard');
  const status=main.querySelector('.workspace-loading-status'),spinner=status.firstElementChild;
  assert.deepEqual([...main.children].filter(node=>w.getComputedStyle(node).display!=='none'),[status]);
  assert.equal(status.childElementCount,1);assert.equal(status.textContent,'');assert.equal(status.getAttribute('aria-label'),'Loading workspace');
  assert.equal(w.getComputedStyle(spinner).width,'40px');assert.equal(w.getComputedStyle(spinner).height,'40px');assert.equal(w.getComputedStyle(spinner).color,'rgb(22, 25, 31)');
  assert.equal(d.querySelector('#appSidebar'),sidebar);assert.equal(d.querySelector('#shellTopNav'),header);
  resolve(html('Dashboard'));await pending;assert.equal(d.querySelector('.workspace-loading-status'),null);assert.equal(d.querySelector('h1').textContent,'Dashboard');
  assert.equal(requests.filter(r=>r.url.pathname==='/admin/dashboard').length,1);
 }finally{dom.window.close();}
});

test('failed or cancelled navigation restores original form nodes and leaves the spinner stable on resize',async()=>{
 const {dom,w,d,pages,requests}=await setup();try{
  await w.WorkspaceNavigation.visit('/admin/users');const main=d.querySelector('main');
  const input=d.querySelector('input');input.value='Retain edited draft';pages.delete('/admin/dashboard');
  main.scrollTop=72;let recoveredScroll;main.scrollTo=position=>{recoveredScroll=position;};
  const failed=w.WorkspaceNavigation.visit('/admin/dashboard');assert.ok(main.querySelector('.workspace-loading-status'));await failed;
  assert.equal(recoveredScroll.top,72);assert.equal(main.querySelector('.workspace-loading-status'),null);assert.equal(d.querySelector('input'),input);assert.equal(input.value,'Retain edited draft');assert.ok(d.querySelector('[role=alert]'));
  let resolve;pages.set('/admin/dashboard',new Promise(done=>resolve=done));const pending=w.WorkspaceNavigation.visit('/admin/dashboard');const status=main.querySelector('.workspace-loading-status');assert.ok(status);
  Object.defineProperty(w,'innerWidth',{value:360,configurable:true});w.dispatchEvent(new w.Event('resize'));
  assert.equal(main.querySelector('.workspace-loading-status'),status);assert.equal(d.querySelector('input'),input);
  assert.equal(requests.filter(r=>r.url.pathname==='/admin/dashboard').length,2);
  await w.WorkspaceNavigation.visit('/admin/users');resolve(html('Dashboard'));await pending;
  assert.equal(d.querySelector('#workspace-navigation-feedback'),null);assert.equal(input.value,'Retain edited draft');
 }finally{dom.window.close();}
});

test('workspace loading keeps the localized accessible name on query navigation',async()=>{
 const {dom,w,d,pages}=await setup();try{
  pages.set('/admin/dashboard?changed=true',html('Other results'));d.documentElement.lang='sw';d.body.dataset.navigationLoading='Inapakia ukurasa';
  const query=w.WorkspaceNavigation.visit('/admin/dashboard?changed=true');
  assert.equal(d.querySelector('.workspace-loading-status[role=status]').getAttribute('aria-label'),'Inapakia ukurasa');await query;
  assert.equal(d.querySelector('.app-loading-spinner'),null);
 }finally{dom.window.close();}
});


test('main workspace creation links and programmatic subgroup actions load without replacing the document',async()=>{
 const {dom,w,d,pages}=await setup();try{
  pages.set('/finance/loan-records/new',html('Record loan application'));pages.set('/finance/accounts/groups/new?parentId=family',html('Create subgroup'));
  const header=d.querySelector('#shellTopNav'),sidebar=d.querySelector('#appSidebar'),document=d;
  const create=d.createElement('a');create.className='app-btn btn-launch';create.href='/finance/loan-records/new';create.textContent='Record loan application';d.querySelector('main').append(create);create.click();
  await until(()=>d.querySelector('h1').textContent==='Record loan application');assert.equal(w.document,document);assert.equal(d.querySelector('#shellTopNav'),header);
  await w.WorkspaceNavigation.navigate('/finance/accounts/groups/new?parentId=family');assert.equal(d.querySelector('h1').textContent,'Create subgroup');assert.equal(d.querySelector('#appSidebar'),sidebar);
  w.history.back();await until(()=>d.querySelector('h1').textContent==='Record loan application');
 }finally{dom.window.close();}
});

test('an explicit report refresh fetches the same URL again',async()=>{
 const {dom,d,pages}=await setup();
 try {
  const link=d.createElement('a');
  link.href=d.location.href;
  link.dataset.tableReload='';
  d.querySelector('main').append(link);
  pages.set(d.location.pathname+d.location.search,html('Refreshed report'));
  link.click();
  await until(()=>d.querySelector('h1').textContent==='Refreshed report');
 } finally {dom.window.close();}
});

test('GET report generation serializes repeated criteria and the clicked submitter without a document reload',async()=>{
 const {dom,w,d,pages,requests}=await setup();try{
  const destination='/reports/run?branch=one&branch=two&through=2026-10-20&run=true';pages.set(destination,html('Generated report'));
  const form=d.createElement('form');form.action='/reports/run?stale=discard';form.method='get';form.innerHTML='<input name="branch" value="one"><input name="branch" value="two"><input name="through" value="2026-10-20"><button name="run" value="true">Generate</button>';d.querySelector('main').append(form);
  form.requestSubmit(form.querySelector('button'));await until(()=>d.querySelector('h1').textContent==='Generated report');
  assert.equal(requests.find(r=>r.url.pathname==='/reports/run').url.pathname+requests.find(r=>r.url.pathname==='/reports/run').url.search,destination);assert.equal(w.document,d);assert.equal(d.querySelector('#pageSubmitPreloader'),null);
 }finally{dom.window.close();}
});

test('existing local form handlers, downloads, print and modified links retain their request ownership',async()=>{
 const {dom,w,d,requests}=await setup();try{
  const form=d.createElement('form');form.action='/admin/users';form.addEventListener('submit',e=>e.preventDefault());d.querySelector('main').append(form);form.requestSubmit();
  assert.equal(requests.some(r=>r.url.pathname==='/admin/users'),false);
  const link=d.createElement('a');link.href='/finance/loans/id/pdf';assert.equal(w.WorkspaceNavigation.handles(link),false);link.href='/finance/loans/id/print';assert.equal(w.WorkspaceNavigation.handles(link),false);
  link.href='/admin/users';link.target='_blank';assert.equal(w.WorkspaceNavigation.handles(link),false);
  link.target='';link.href=d.location.href+'#section';assert.equal(w.WorkspaceNavigation.handles(link),false);
  form.method='post';form.removeAttribute('data-workspace-submit');assert.equal(w.WorkspaceNavigation.handlesForm(form),false);
 }finally{dom.window.close();}
});

test('onboarding attachments download without navigating or discarding edits',async()=>{
 const {dom,w,d}=await setup({guard:true});try{
  const form=d.querySelector('form'), input=form.querySelector('input');
  input.value='Unsaved review';
  const link=d.createElement('a');link.href='/finance/clients/onboarding/client/documents/file';link.download='';link.textContent='Evidence.png';form.after(link);
  const requests=[];
  w.URL.createObjectURL=()=> 'blob:attachment';w.URL.revokeObjectURL=()=>{};
  w.fetch=async(url,options)=>{requests.push({url,options});return new Response('image data',{headers:{'Content-Disposition':'attachment; filename="Evidence.png"'}});};
  const downloads=[];
  const click=w.HTMLAnchorElement.prototype.click;
  w.HTMLAnchorElement.prototype.click=function(){if(this.protocol==='blob:'){downloads.push(this.download);return;}return click.call(this);};
  link.click();
  await until(()=>downloads.length===1);
  assert.deepEqual(downloads,['Evidence.png']);assert.equal(requests.length,1);
  assert.equal(requests[0].url,link.href);assert.equal(requests[0].options.headers,undefined);
  assert.equal(d.querySelector('#accounting-discard-modal').hidden,true);
  assert.equal(d.querySelector('#workspace-navigation-feedback'),null);
  assert.equal(d.querySelector('form'),form);assert.equal(input.value,'Unsaved review');
 }finally{dom.window.close();}
});

test('explicit report POST preserves CSRF and request key, prevents duplicate sends and never replays on Back',async()=>{
 const {dom,w,d,requests}=await setup({holdNavigation:true});try{
  const form=d.createElement('form');form.action='/admin/users';form.method='post';form.dataset.workspaceSubmit='';form.innerHTML='<input name="_csrf" value="csrf-token"><input name="requestKey" value="once"><input name="from" value="2026-10-01"><button>Generate</button>';d.querySelector('main').append(form);
  form.requestSubmit();form.requestSubmit();const pending=requests.filter(r=>r.url.pathname==='/admin/users');assert.equal(pending.length,1);assert.equal(pending[0].options.method,'POST');assert.equal(pending[0].options.body.get('_csrf'),'csrf-token');assert.equal(pending[0].options.body.get('requestKey'),'once');
  pending[0].resolve({ok:true,url:'http://localhost/reports/generated/id',headers:{get:()=> 'text/html'},text:async()=>html('Generated report')});await until(()=>d.querySelector('h1').textContent==='Generated report');
  w.history.back();await until(()=>d.querySelector('h1').textContent==='Dashboard');assert.equal(requests.filter(r=>r.options.method==='POST').length,1);
 }finally{dom.window.close();}
});

test('failed report generation restores entered criteria and retries only after an explicit click',async()=>{
 const {dom,w,d,requests}=await setup({holdNavigation:true});try{
  const form=d.createElement('form');form.action='/admin/users';form.method='post';form.dataset.workspaceSubmit='';form.innerHTML='<input name="from" value="2026-10-01"><button>Generate</button>';d.querySelector('main').append(form);
  form.requestSubmit();requests.find(r=>r.url.pathname==='/admin/users').resolve({ok:false});await until(()=>d.querySelector('[role=alert] button'));
  assert.equal(form.elements.from.value,'2026-10-01');assert.equal(form.isConnected,true);assert.equal(d.querySelector('.app-loading-spinner'),null);assert.equal(requests.filter(r=>r.options.method==='POST').length,1);
  d.querySelector('[role=alert] button').click();assert.equal(requests.filter(r=>r.options.method==='POST').length,2);requests.at(-1).resolve({ok:false});await until(()=>d.querySelector('[role=alert] button'));await new Promise(resolve=>setImmediate(resolve));
 }finally{dom.window.close();}
});


test('native protected POST feedback stays inside its submitter and restores only controls it disabled',async()=>{
 const {dom,w,d}=await setup();try{
  w.eval(read('ui-loading.js'));const form=d.querySelector('form');form.method='post';
  const button=form.querySelector('button'),restricted=d.createElement('button');restricted.type='submit';restricted.disabled=true;form.append(restricted);
  form.elements.name.value='Keep this draft';const event=new w.SubmitEvent('submit',{bubbles:true,cancelable:true,submitter:button});form.dispatchEvent(event);await new Promise(resolve=>setTimeout(resolve,5));
  assert.equal(event.defaultPrevented,false);assert.ok(button.querySelector('[data-ui-action-loading]'));assert.equal(button.disabled,true);
  assert.equal(d.body.hasAttribute('aria-busy'),false);assert.notEqual(d.querySelector('#shellTopNav').inert,true);assert.equal(form.elements.name.value,'Keep this draft');
  w.dispatchEvent(new w.PageTransitionEvent('pageshow',{persisted:true}));assert.equal(d.querySelector('.app-loading-spinner'),null);assert.equal(button.disabled,false);assert.equal(restricted.disabled,true);
 }finally{dom.window.close();}
});

test('downloads use an actual local request spinner and clear it on both success and failure without a body lock',async()=>{
 const {dom,w,d}=await setup();try{
  w.eval(read('ui-loading.js'));const button=d.querySelector('#command'),calls=[],errors=[];
  w.fetch=(url,options)=>new Promise((resolve,reject)=>calls.push({url,options,resolve,reject}));w.URL.createObjectURL=()=> 'blob:fixture';w.URL.revokeObjectURL=()=>{};let downloads=0;w.HTMLAnchorElement.prototype.click=()=>downloads++;w.showToast=(type,message)=>errors.push(message);
  const ready=w.downloadExport('/report/pdf',button);assert.equal(calls.length,1);assert.equal(calls[0].options.credentials,'same-origin');assert.ok(button.querySelector('[data-ui-action-loading]'));
  assert.equal(d.body.hasAttribute('aria-busy'),false);assert.equal(d.querySelector('#pageSubmitPreloader'),null);
  calls[0].resolve({ok:true,headers:{get:()=>null},blob:async()=>new w.Blob(['pdf'],{type:'application/pdf'})});await ready;
  assert.equal(downloads,1);assert.equal(d.querySelector('.app-loading-spinner'),null);
  const failed=w.downloadExport('/report/pdf',button);calls[1].reject(Error('offline'));await failed;
  assert.equal(d.querySelector('.app-loading-spinner'),null);assert.equal(errors.length,1);assert.equal(d.querySelector('input').value,'Original');
 }finally{dom.window.close();}
});


test('leaving during export cancels its request and clears feedback without an error toast in the next workspace',async()=>{
 const {dom,w,d}=await setup();try{
  w.eval(read('ui-loading.js'));let signal;const errors=[];w.showToast=(type,message)=>errors.push(message);
  w.fetch=(url,options)=>new Promise((resolve,reject)=>{signal=options.signal;signal.addEventListener('abort',()=>reject(new w.DOMException('Cancelled','AbortError')));});
  const exporting=w.downloadExport('/report/pdf',d.querySelector('#command'));assert.ok(d.querySelector('[data-ui-action-loading]'));
  w.dispatchEvent(new w.PageTransitionEvent('pagehide'));await exporting;
  assert.equal(signal.aborted,true);assert.equal(d.querySelector('[data-ui-action-loading]'),null);assert.equal(errors.length,0);assert.equal(d.body.hasAttribute('aria-busy'),false);
 }finally{dom.window.close();}
});


test('destination styles load without exposing its source layout, then components initialize behind a local spinner',async()=>{
 let releaseStyle,releaseScript,scriptLoads=0;
 const {dom,w,d,pages,failures}=await setup({assets:{
  'late.css':()=>new Promise(resolve=>{releaseStyle=()=>resolve(new Response('.ready-only{color:rgb(0,115,187)}',{headers:{'Content-Type':'text/css'}}));}),
  'page.js':()=>++scriptLoads===1?new Response(init,{headers:{'Content-Type':'application/javascript'}}):new Promise(resolve=>{releaseScript=()=>resolve(new Response(init+`document.querySelector('main').dataset.componentsReady='true';`,{headers:{'Content-Type':'application/javascript'}}));})
 }});
 try{
  pages.set('/admin/users',html('Users').replace('</head>','<style>'+fs.readFileSync('src/main/resources/static/css/ui-loading.css','utf8')+'</style></head>').replace('</main>','<link rel="stylesheet" href="/css/late.css"></main>'));
  const original=d.querySelector('input');original.value='Retained';const navigation=w.WorkspaceNavigation.visit('/admin/users');
  await until(()=>releaseStyle);assert.equal(d.querySelector('h1').textContent,'Dashboard');assert.equal(d.querySelector('input'),original);assert.equal(d.head.querySelector('link[href="/css/late.css"]').media,'not all');
  assert.ok(d.head.querySelector('link[rel=preload][href$="/js/page.js"]'));
  assert.equal(releaseScript,undefined);
  releaseStyle();await until(()=>releaseScript);
  assert.equal(d.querySelector('h1').textContent,'Users');assert.equal(w.getComputedStyle(d.querySelector('h1')).visibility,'hidden');assert.ok(d.querySelector('[data-workspace-boot-status] .app-loading-spinner[data-loading-size=workspace]'));assert.equal(d.querySelector('main').hasAttribute('data-components-ready'),false);
  releaseScript();await navigation;
  assert.equal(d.querySelector('main').dataset.componentsReady,'true');assert.equal(w.getComputedStyle(d.querySelector('h1')).visibility,'visible');assert.equal(d.querySelector('[data-workspace-boot-status]'),null);assert.equal(d.head.querySelector('link[href="/css/late.css"]').hasAttribute('media'),false);assert.equal(d.body.querySelector('link[rel=stylesheet]'),null);assert.deepEqual(failures,[]);
 }finally{dom.window.close();}
});

test('a failed destination stylesheet retains the original workspace and edited native fields',async()=>{
 const {dom,w,d,pages}=await setup({assets:{'broken.css':()=>new Response('',{status:404})}});
 try{
  pages.set('/admin/users',html('Users').replace('</head>','<link rel="stylesheet" href="/css/broken.css"></head>'));
  const original=d.querySelector('input');original.value='Unchanged draft';await w.WorkspaceNavigation.visit('/admin/users');
  assert.equal(d.head.querySelector('link[rel=preload]'),null);
  assert.equal(w.location.pathname,'/admin/dashboard');assert.equal(d.querySelector('input'),original);assert.equal(original.value,'Unchanged draft');assert.equal(d.querySelector('h1').textContent,'Dashboard');assert.ok(d.querySelector('#workspace-navigation-feedback[role=alert]'));assert.equal(d.head.querySelector('link[href="/css/broken.css"]'),null);
 }finally{dom.window.close();}
});

test('every workspace family keeps unfinished components hidden during an in-place transition',async()=>{
 let release,loads=0;
 const {dom,w,d,pages}=await setup({assets:{'page.js':()=>++loads===1?new Response(init,{headers:{'Content-Type':'application/javascript'}}):new Promise(resolve=>{release=()=>resolve(new Response(init,{headers:{'Content-Type':'application/javascript'}}));})}});
 try{
  for(const family of ['app','admin','manager','board','chairperson','credit-committee','loan-officer','accountant','disbursement','staff','repayments','finance','reports']){
   const path='/'+family+'/render-check';release=null;
   pages.set(path,html(family).replace('</head>','<style>'+fs.readFileSync('src/main/resources/static/css/ui-loading.css','utf8')+'</style></head>'));
   const transition=w.WorkspaceNavigation.visit(path);await until(()=>release);
   assert.equal(w.getComputedStyle(d.querySelector('h1')).visibility,'hidden',family+' source content');assert.ok(d.querySelector('[data-workspace-boot-status]'),family+' spinner');
   release();await transition;assert.equal(w.getComputedStyle(d.querySelector('h1')).visibility,'visible',family+' ready content');assert.equal(d.querySelector('h1').textContent,family);
  }
 }finally{dom.window.close();}
});

test('first-load selects and tables initialize before an unrelated async script finishes loading',async()=>{
 let releaseExtra,loaded=false;
 const source=`<!doctype html><html><head><style>${fs.readFileSync('src/main/resources/static/css/ui-loading.css','utf8')}</style><script src="/js/workspace-navigation.js" data-workspace-navigation></script><script src="/js/select-enhancer.js" defer></script><script src="/js/resource-table.js" defer></script></head><body class="aws-console" data-navigation-loading="Loading workspace"><aside id="appSidebar"></aside><main class="shell-main"><script>WorkspaceNavigation.prepare(document.querySelector('main'));</script><h1>Registry</h1><select id="choice"><option>A</option><option>B</option></select><section data-resource-table="example" data-table-tools="none"><h2>Records</h2><table><thead><tr><th>Name</th></tr></thead><tbody><tr><td>Current record</td></tr></tbody></table></section></main><script async src="/slow-extra.js"></script></body></html>`;
 const dom=new JSDOM(source,{url:'http://localhost/app/registry',runScripts:'dangerously',pretendToBeVisual:true,resources:{interceptors:[requestInterceptor(request=>new URL(request.url).pathname==='/slow-extra.js'?new Promise(resolve=>{releaseExtra=()=>resolve(new Response('/* Optional script */',{headers:{'Content-Type':'application/javascript'}}));}):new Response(read(new URL(request.url).pathname.split('/').pop()),{headers:{'Content-Type':'application/javascript'}}))]},beforeParse(w){w.fetch=()=>new Promise(()=>{});w.matchMedia=()=>({matches:false,addEventListener(){}});w.addEventListener('load',()=>loaded=true);}});
 try{
  const w=dom.window,d=w.document;await until(()=>d.querySelector('#choice')?.dataset.neoEnhanced==='true' && d.querySelector('.app-table-titlebar') && !d.querySelector('[data-workspace-initializing]'));
  assert.equal(loaded,false);assert.equal(w.getComputedStyle(d.querySelector('h1')).visibility,'visible');assert.equal(d.querySelectorAll('.neo-select-button').length,1);assert.equal(d.querySelectorAll('.app-table-titlebar').length,1);
 }finally{releaseExtra?.();dom.window.close();}
});
