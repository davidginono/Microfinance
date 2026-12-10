const {test}=require('node:test');
const assert=require('node:assert/strict');
const {readFileSync}=require('node:fs');
const {JSDOM}=require('jsdom');
const read=file=>readFileSync('src/main/resources/static/js/'+file,'utf8');
const header = readFileSync('src/main/webapp/WEB-INF/jsp/fragments/header.jspf', 'utf8');
const messages = new Map(readFileSync('src/main/resources/messages_sw.properties', 'utf8')
    .split(/\r?\n/).filter(line => line.includes('=')).map(line => {
        const separator = line.indexOf('=');
        return [line.slice(0, separator), line.slice(separator + 1)];
    }));
const summaryTemplate = header.match(/<template id="workspace-flashbar-summary">[\s\S]*?<\/template>/)[0]
    .replace(/<spring:message code="([^"]+)"(?:\s+text="[^"]*")?\s*\/>/g, (_, code) => messages.get(code));
const liveRegion = header.match(/<div id="workspace-flashbar-live"[^>]*><\/div>/)[0];

test('notification lists render message fields and details as text inside the row', () => {
    for (const area of ['staff', 'admin', 'disbursement']) {
        const jsp = readFileSync('src/main/webapp/WEB-INF/jsp/' + area + '/notifications.jsp', 'utf8');
        const fields = ['n.subject', 'n.message', 'n.source', 'n.typeLabel', 'n.createdAtLabel'];
        if (area !== 'disbursement') fields.push('detail');
        for (const field of fields) {
            const value = '$' + '{' + field + '}';
            assert.ok(jsp.includes('<c:out value="' + value + '" />'), area + ' must escape ' + field);
            assert.ok(!jsp.includes('>' + value + '<'), area + ' has raw ' + field);
        }
    }
});

function setup(controls = ""){
 const dom=new JSDOM(`<body class="aws-console" data-dismiss-notification="Funga">${controls}${summaryTemplate}${liveRegion}<div id="appToastContainer"></div><main class="shell-main"><div data-workspace-flashbar></div><h1>Users</h1></main><div id="modal" class="app-modal-overlay" aria-hidden="false"><section class="app-modal-panel"><header class="app-modal-header">Edit</header><form><input value="keep"><button id="save">Save</button></form></section></div></body>`,{url:'http://localhost/admin/users',runScripts:'outside-only',pretendToBeVisual:true});
 const w=dom.window,d=w.document,ready=[];
 w.matchMedia=()=>({matches:false,addEventListener(){}});
 w.WorkspaceNavigation={onReady:callback=>ready.push(callback)};
 if (controls) w.fetch = () => new Promise(() => {});
 w.eval(read('shell.js'));w.eval(read('console-resource-details.js'));
 return {dom,w,d,ready};
}

test('closed header panels are inert and Escape restores focus to the trigger',()=>{
 const {dom,w,d}=setup(['notification','profile'].map(id=>
  `<button id="${id}Toggle"></button><div id="${id}Panel" inert><a href="/profile">Details</a></div>`).join(''));
 try {
  d.getElementById('modal').remove();
  for (const id of ['notification','profile']) {
   assert.match(header,new RegExp('id="'+id+'Panel"[^>]*\\binert\\b'));
   const button=d.getElementById(id+'Toggle'),panel=d.getElementById(id+'Panel');
   button.click();
   assert.equal(panel.inert,false);
   assert.equal(button.getAttribute('aria-expanded'),'true');
   panel.querySelector('a').focus();
   d.activeElement.dispatchEvent(new w.KeyboardEvent('keydown',{key:'Escape',bubbles:true}));
   assert.equal(d.activeElement,button);
   assert.equal(button.getAttribute('aria-expanded'),'false');
   assert.equal(panel.inert,true);
  }
 } finally {dom.window.close();}
});
test('every severity uses the shared surface, semantic icon, accessible role and localized dismissal',()=>{
 const {dom,w,d}=setup();
 try{
  for(const [type,icon] of [['success','status-positive'],['error','status-negative'],['warning','status-warning'],['info','status-info']]){
   const {element}=w.showToast(type,'Message '+type,{placement:'page'});
   assert.equal(element.dataset.messageType,type);assert.equal(element.classList.contains('console-message'),true);
   assert.equal(element.getAttribute('role'),type==='error'?'alert':'status');
   assert.equal(element.querySelector('.console-message-icon').dataset.kind,type);
   assert.equal(element.querySelector('button').getAttribute('aria-label'),'Funga');
   assert.equal(element.querySelector('[data-toast-text]').textContent,'Message '+type);
   assert.equal(element.querySelector('.console-message-icon').outerHTML.includes(w.ConsoleResourceDetails.icon(icon).innerHTML),true);
  }
 }finally{dom.window.close();}
});
test('page feedback uses the breadcrumb flashbar even when a dialog is open',()=>{
 const {dom,w,d}=setup();
 try {
  for (const options of [{placement:'page'}, {forcePage:true}]) {
   const {element}=w.showToast('info','Saved',options);
   assert.equal(element.parentElement,d.querySelector('[data-workspace-flashbar]'));
  }
  assert.equal(d.getElementById('appToastContainer').childElementCount,0);
 } finally {dom.window.close();}
});
test('default saved feedback stays in the workspace and message text is escaped',()=>{
 const {dom,w,d}=setup();
 try{
  const {element}=w.showToast('success','<img src=x onerror=alert(1)>');
  assert.equal(element.parentElement,d.querySelector('[data-workspace-flashbar]'));
  assert.equal(element.querySelector('img'),null);
  assert.equal(element.querySelector('[data-toast-text]').textContent,'<img src=x onerror=alert(1)>');
  assert.equal(element.style.getPropertyValue('--toast-depth'),'');
 }finally{dom.window.close();}
});
test('modal feedback stays between its header and live form while explicit workspace feedback stays outside',()=>{
 const {dom,w,d}=setup();
 try{
  const save=d.querySelector('#save'),form=save.form;save.focus();
  const {element}=w.showToast('error','Try again',{contextElement:save});
  const container=d.querySelector('[data-modal-toast-container]');
  assert.equal(element.parentElement,container);assert.equal(container.previousElementSibling.tagName,'HEADER');
  assert.equal(container.nextElementSibling,form);assert.equal(form.querySelector('input').value,'keep');
  assert.equal(w.showToast('success','Saved',{placement:'workspace'}).element.parentElement,d.querySelector('[data-workspace-flashbar]'));
 }finally{dom.window.close();}
});
test('dismissal promotes queued notices without losing messages or dismissing them automatically',()=>{
 const {dom,w,d}=setup(),timers=[];
 try{
  w.setTimeout=callback=>{timers.push(callback);return timers.length;};
  const notices=Array.from({length:4},(_,i)=>w.showToast('info','Notice '+i));
  assert.equal(d.querySelectorAll('[data-app-toast]').length,3);assert.equal(notices[3].element.isConnected,false);
  assert.equal(timers.length,0);
  notices[0].element.querySelector('button').click();timers.shift()();
  assert.equal(notices[0].element.isConnected,false);assert.equal(notices[3].element.isConnected,true);
  assert.deepEqual([...d.querySelectorAll('[data-toast-text]')].map(node=>node.textContent),['Notice 1','Notice 2','Notice 3']);
 }finally{dom.window.close();}
});

test('workspace notices share one localized expandable stack and keep focus on dismissal', () => {
 const {dom,w,d} = setup();
 try {
  const timers = [];
  w.setTimeout = callback => timers.push(callback);
  const flashbar = d.querySelector('[data-workspace-flashbar]');
  const [{element: saved}, {element: failed}, {element: warning}] = [
      w.showToast('success', 'Saved'), w.showToast('error', 'Could not reload'), w.showToast('warning', 'Review the details')
  ];
  const toggle = flashbar.querySelector('.workspace-flashbar-toggle');
  const visibleNotices = () => [...flashbar.querySelectorAll('[data-app-toast]:not([hidden])')];
  assert.deepEqual(visibleNotices(), [saved]);
  assert.equal(toggle.getAttribute('aria-expanded'), 'false');
  assert.equal(toggle.querySelector('.workspace-flashbar-label').textContent, 'Arifa');
  assert.equal(toggle.querySelector('[data-flashbar-count="error"]').parentElement.textContent.trim(), 'Makosa 1');
  assert.equal(toggle.querySelector('[data-flashbar-count="warning"]').textContent, '1');
  assert.equal(toggle.querySelector('[data-flashbar-count="info"]').textContent, '0');
  assert.equal(d.querySelector('#workspace-flashbar-live').textContent, 'Review the details');

  toggle.click();
  assert.equal(toggle.getAttribute('aria-expanded'), 'true');
  assert.deepEqual(visibleNotices(), [saved, failed, warning]);
  const failedClose = failed.querySelector('button');
  failedClose.focus();
  failedClose.click();
  timers.shift()();
  assert.deepEqual(visibleNotices(), [saved, warning]);
  assert.equal(toggle.querySelector('[data-flashbar-count="error"]').textContent, '0');
  assert.equal(d.activeElement, saved.querySelector('button'));

  toggle.click();
  assert.deepEqual(visibleNotices(), [saved]);
  saved.querySelector('button').click();
  timers.shift()();
  assert.deepEqual(visibleNotices(), [warning]);
  assert.equal(toggle.isConnected, false);
  warning.querySelector('button').click();
  timers.shift()();
  assert.equal(flashbar.childElementCount, 0);
  assert.equal(d.activeElement, d.querySelector('h1'));
 } finally {
  dom.window.close();
 }
});

test('server-rendered notices are grouped on workspace load and use the same dismissal', () => {
 const {dom,w,d,ready} = setup();
 try {
  const main = d.querySelector('main');
  main.scrollTo = () => {};
  main.insertAdjacentHTML('afterbegin', `<div data-workspace-flashbar>
    <div data-app-toast data-message-type="success" role="status">Saved<button data-feedback-dismiss>Close</button></div>
  </div><div data-workspace-flashbar>
    <div data-app-toast data-toast-type="info" role="status">No further changes<button data-feedback-dismiss>Close</button></div>
  </div>`);
  ready.forEach(callback => callback());
  assert.equal(main.querySelectorAll('[data-workspace-flashbar]').length, 1);
  const [saved, info] = main.querySelectorAll('[data-app-toast]');
  const toggle = main.querySelector('.workspace-flashbar-toggle');
  assert.equal(toggle.querySelector('[data-flashbar-count="info"]').textContent, '1');
  assert.equal(info.hidden, true);
  saved.querySelector('button').click();
  assert.equal(saved.isConnected, false);
  assert.equal(toggle.isConnected, false);
  assert.equal(info.hidden, false);
 } finally {
  dom.window.close();
 }
});

test('scroll-wrapped modal feedback stays below its header and reuses one notification region',()=>{
 const {dom,w,d}=setup();
 try{
  const panel=d.querySelector('.app-modal-panel'),scroll=d.createElement('div');scroll.className='app-modal-scroll';
  scroll.append(...panel.children);panel.append(scroll);
  const save=d.querySelector('#save');
  w.showToast('error','Try again',{contextElement:save});
  w.showToast('info','Values retained',{contextElement:save});
  const container=d.querySelector('[data-modal-toast-container]');
  assert.equal(container.parentElement,scroll);assert.equal(container.previousElementSibling.tagName,'HEADER');
  assert.equal(container.nextElementSibling,save.form);assert.equal(d.querySelectorAll('[data-modal-toast-container]').length,1);
  assert.equal(container.querySelectorAll('[data-app-toast]').length,2);
 }finally{dom.window.close();}
});
