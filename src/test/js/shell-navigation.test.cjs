const {test}=require('node:test');
const assert=require('node:assert/strict');
const {readFileSync}=require('node:fs');
const {JSDOM}=require('jsdom');
const source=readFileSync('src/main/webapp/WEB-INF/jsp/fragments/footer.jspf','utf8').match(/<script>([\s\S]*?)<\/script>/)[1];
const initial=readFileSync('src/main/webapp/WEB-INF/jsp/fragments/header.jspf','utf8').match(/<script>([\s\S]*?)<\/script>/)[1];

function setup(width,menu=''){
 const dom=new JSDOM('<button id="sidebarToggle" data-expand-label="Open navigation" data-collapse-label="Close navigation"></button><div id="sidebarOverlay" class="hidden"></div><aside id="appSidebar" class="-translate-x-full"><button id="desktopSidebarToggle" data-expand-label="Open navigation" data-collapse-label="Close navigation"></button><nav class="shell-sidebar-scroll"><a href="/app/dashboard">Dashboard</a>'+menu+'</nav></aside>',{url:'http://localhost/app/dashboard',runScripts:'outside-only',pretendToBeVisual:true});
 const w=dom.window,changes=[];w.innerWidth=width;
 w.matchMedia=()=>({get matches(){return w.innerWidth>=1024;},addEventListener(_,fn){changes.push(fn);}});
 w.localStorage.setItem('shell:desktopSidebarCollapsed','false');
 w.HTMLElement.prototype.scrollTo=function(options){this.scrollTop=options.top;this.scrollCalls=(this.scrollCalls||0)+1;};
 w.eval(initial);w.eval(source);
 return {dom,w,d:w.document,resize(width){w.innerWidth=width;changes.forEach(fn=>fn());}};
}

test('desktop navigation starts as a closed rail and its in-page choice survives viewport changes',()=>{
 const {dom,w,d,resize}=setup(1366),toggle=d.querySelector('#desktopSidebarToggle');
 assert.equal(d.documentElement.classList.contains('shell-sidebar-collapsed'),true);assert.equal(toggle.getAttribute('aria-expanded'),'false');assert.equal(toggle.getAttribute('aria-label'),'Open navigation');
 toggle.click();assert.equal(toggle.getAttribute('aria-expanded'),'true');assert.equal(d.documentElement.classList.contains('shell-sidebar-collapsed'),false);
 d.dispatchEvent(new w.Event('resource-table:query'));assert.equal(toggle.getAttribute('aria-expanded'),'true');
 resize(360);resize(1366);assert.equal(toggle.getAttribute('aria-expanded'),'true');
 toggle.click();resize(768);assert.equal(d.documentElement.classList.contains('shell-sidebar-collapsed'),false);
 resize(1366);assert.equal(d.documentElement.classList.contains('shell-sidebar-collapsed'),true);dom.window.close();
});

test('mobile drawer exposes accurate state and removes closed navigation from keyboard access',()=>{
 const {dom,w,d}=setup(360),sidebar=d.querySelector('aside'),toggle=d.querySelector('#sidebarToggle');
 assert.equal(sidebar.inert,true);assert.equal(sidebar.getAttribute('aria-hidden'),'true');
 toggle.click();assert.equal(sidebar.inert,false);assert.equal(toggle.getAttribute('aria-expanded'),'true');assert.equal(sidebar.hasAttribute('aria-hidden'),false);
 d.querySelector('a').focus();d.dispatchEvent(new w.KeyboardEvent('keydown',{key:'Escape',bubbles:true}));
 assert.equal(sidebar.inert,true);assert.equal(toggle.getAttribute('aria-expanded'),'false');assert.equal(d.activeElement,toggle);assert.equal(d.querySelector('#sidebarOverlay').classList.contains('hidden'),true);dom.window.close();
});

test('section labels are static and links stay visible when the rail or drawer reopens',()=>{
 for(const width of [360,1366]){
  const {dom,d}=setup(width,'<h2 class="shell-sidebar-nav-heading" id="staffSettingsHeading">Settings</h2><div class="shell-sidebar-group" role="group" aria-labelledby="staffSettingsHeading"><a href="/profile">Profile</a></div>');
  try{
   const toggle=d.querySelector(width<1024?'#sidebarToggle':'#desktopSidebarToggle');
   const heading=d.querySelector('#staffSettingsHeading'),link=d.querySelector('a[href="/profile"]');
   toggle.click();
   heading.click();
   assert.equal(heading.tabIndex,-1);
   assert.equal(heading.hasAttribute('aria-expanded'),false);
   assert.equal(link.closest('[hidden],.hidden'),null);
   toggle.click();
   toggle.click();
   assert.equal(link.closest('[hidden],.hidden'),null);
   assert.equal(toggle.getAttribute('aria-expanded'),'true');
  }finally{dom.window.close();}
 }
});

test('restoring the active link finishes before expansion and does not override subsequent scrolling',async()=>{
 const {dom,w,d}=setup(1366);
 try{
  const menu=d.querySelector('.shell-sidebar-scroll');
  assert.equal(menu.scrollCalls,1);
  d.querySelector('#desktopSidebarToggle').click();
  menu.scrollTop=175;
  await new Promise(resolve=>w.setTimeout(resolve,150));
  assert.equal(menu.scrollTop,175);
  assert.equal(menu.scrollCalls,1);
  d.querySelector('#desktopSidebarToggle').click();
  d.querySelector('#desktopSidebarToggle').click();
  assert.equal(menu.scrollTop,175);
 }finally{dom.window.close();}
});
