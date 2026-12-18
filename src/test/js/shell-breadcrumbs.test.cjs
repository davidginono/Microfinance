const {test}=require('node:test');
const assert=require('node:assert/strict');
const {readFileSync}=require('node:fs');
const {JSDOM}=require('jsdom');
const source=readFileSync('src/main/resources/static/js/shell.js','utf8');

for(const personal of [false,true])test('admin breadcrumb uses the available '+(personal?'personal':'platform')+' dashboard',()=>{
    const dom=new JSDOM(`<aside class="shell-sidebar-scroll">${personal?'<a href="/staff/dashboard">Dashboard</a>':''}</aside><main class="shell-main"><div class="erp-page-header" data-aws-page-header><p class="erp-breadcrumb">Admin Tools / Settings</p><h1>Settings</h1></div></main>`,{runScripts:'outside-only',url:'http://localhost/admin/settings-controls',pretendToBeVisual:true});
    try{
        dom.window.ResizeObserver=class{observe(){}};dom.window.matchMedia=()=>({matches:false,addEventListener(){}});dom.window.eval(source);
        assert.equal(dom.window.document.querySelector('.erp-page-path a').getAttribute('href'),personal?'/staff/dashboard':'/admin/dashboard');
    }finally{dom.window.close();}
});

test('authored breadcrumbs stay above promoted detail titles across templates, notices and wrappers',()=>{
    const dom=new JSDOM(`<main class="shell-main"><div class="shell-content-frame">
      <nav id="path" class="erp-page-path"><a href="/finance/accounts">Chart of accounts</a><span aria-current="page">Account version details</span></nav>
      <div id="result" data-workspace-flashbar><div role="status" data-app-toast>Saved</div></div>
      <p id="notice" role="status">More details are required</p><template data-resource-details-page></template>
      <div class="accounting-workspace"><div id="header" class="erp-page-header" data-aws-page-header><h1 class="erp-page-title">Account version details</h1></div>
      <section><nav id="nested" class="erp-page-path">Nested section</nav><dl><dt>Account code</dt><dd>111001</dd></dl></section></div>
    </div></main>`,{runScripts:'outside-only',url:'http://localhost/finance/accounts/versions/example',pretendToBeVisual:true});
    try{
        const w=dom.window,d=w.document;w.ResizeObserver=class{observe(){}};w.matchMedia=()=>({matches:false,addEventListener(){}});
        const path=d.querySelector('#path'),header=d.querySelector('#header'),frame=d.querySelector('.shell-content-frame');
        w.eval(source);
        assert.deepEqual([...d.querySelector('.shell-main').children],[path,d.querySelector('#result'),header,frame]);
        assert.equal(d.querySelector('#notice').parentElement,frame);
        assert.equal(d.querySelector('#nested').parentElement.tagName,'SECTION');
        assert.equal(d.querySelectorAll('#path').length,1);
    }finally{dom.window.close();}
});

for (const [name, markup] of [
    ['register with a breadcrumb-only header', '<div class="erp-page-header" data-aws-page-header><p class="erp-breadcrumb">Admin Tools / Users</p></div>'],
    ['staff queue with no header', '<nav class="erp-page-path">Dashboard / Loan review queue</nav>'],
    ['page with a wrapped breadcrumb and ordinary title', '<div class="accounting-workspace"><nav class="erp-page-path">Branches / Assign</nav><div class="erp-page-header"><h1>Assign</h1></div></div>']
]) test(name+' places server and dynamic notices directly below the breadcrumb',()=>{
    const dom=new JSDOM('<div id="appToastContainer"></div><main class="shell-main"><div class="shell-content-frame">'+
        '<div data-workspace-flashbar><div data-app-toast>Saved</div></div>'+markup+
        '<section id="register"><h2>Records</h2></section></div></main>',{runScripts:'outside-only',pretendToBeVisual:true});
    try {
        const w=dom.window,d=w.document;
        w.ResizeObserver=class{observe(){}};w.matchMedia=()=>({matches:false,addEventListener(){}});
        w.eval(source);
        const path=d.querySelector('.erp-page-path'),bar=d.querySelector('[data-workspace-flashbar]');
        assert.equal(d.querySelector('main').firstElementChild,path);
        assert.equal(path.nextElementSibling,bar);
        assert.equal(bar.nextElementSibling,d.querySelector('.shell-content-frame'));
        assert.equal(w.showToast('info','More information').element.parentElement,bar);
        assert.equal(bar.querySelectorAll('[data-app-toast]').length,2);
    } finally {dom.window.close();}
});

test('a page without an alerts include creates its first Flashbar under the page breadcrumb',()=>{
    const dom=new JSDOM('<div id="appToastContainer"></div><main class="shell-main"><div class="shell-content-frame">'+
        '<nav data-office-return class="erp-page-path">Back to queue</nav><nav id="path" class="erp-page-path">Loan details</nav>'+
        '<form><input></form></div></main>',{runScripts:'outside-only',pretendToBeVisual:true});
    try {
        const w=dom.window,d=w.document;
        w.ResizeObserver=class{observe(){}};w.matchMedia=()=>({matches:false,addEventListener(){}});
        w.eval(source);
        const error=w.showToast('error','Try again').element;
        const bar=d.querySelector('#path + [data-workspace-flashbar]');
        assert.equal(error.parentElement,bar);
        assert.equal(w.showToast('success','Saved').element.parentElement,bar);
        assert.equal(d.querySelectorAll('[data-workspace-flashbar]').length,1);
        assert.equal(d.querySelector('#appToastContainer').childElementCount,0);
    } finally {dom.window.close();}
});

for (const [query, title] of [['', 'Dashboard'], ['?branch=B2', 'Dashibodi'], ['?all=true', 'Dashboard']]) {
    test('staff dashboard keeps its title, branch control and notices without a breadcrumb '+query,()=>{
        const dom=new JSDOM(`<nav class="shell-sidebar-scroll"><a href="/staff/dashboard">${title}</a></nav>
            <main class="shell-main"><div class="shell-content-frame">
                <div data-workspace-flashbar></div>
                <div class="erp-page-header staff-board-header" data-aws-page-header>
                    <h1 class="erp-page-title">${title}</h1><select data-staff-branch></select>
                </div>
                <div data-staff-board></div>
            </div></main>`,{runScripts:'outside-only',pretendToBeVisual:true,url:'http://localhost/staff/dashboard'+query});
        try {
            const w=dom.window,d=w.document;
            w.ResizeObserver=class{observe(){}};w.matchMedia=()=>({matches:false,addEventListener(){}});
            w.eval(source);
            const notice=w.showToast('info','Saved').element;
            assert.equal(d.querySelector('.erp-page-path'),null);
            assert.equal(d.querySelector('main > .staff-board-header h1').textContent,title);
            assert.ok(d.querySelector('.staff-board-header [data-staff-branch]'));
            assert.equal(notice.parentElement.nextElementSibling,d.querySelector('.staff-board-header'));
        } finally {dom.window.close();}
    });
}

for (const [route, heading, label, hasParent] of [
    ['/admin/dashboard', '<h1 class="erp-page-title">Dashibodi</h1>', 'Dashibodi', false],
    ['/staff/notifications', '<h2 data-workspace-title>Taarifa <span class="app-table-count">(3)</span></h2>', 'Taarifa', true],
    ['/finance/clients/onboarding', '<section class="erp-table-wrap"><h2>Wateja</h2></section>', 'Wateja', true]
]) test('workspace without a declared path keeps its notice below the localized title breadcrumb on '+route,()=>{
    const dom=new JSDOM('<template id="console-resource-labels" data-breadcrumb="Njia ya ukurasa"></template>'+
        '<nav class="shell-sidebar-scroll"><a href="'+(hasParent?'/staff/dashboard':route)+'">Dashibodi</a></nav>'+
        '<div id="appToastContainer"></div><main class="shell-main"><div class="shell-content-frame">'+
        heading+'</div></main>',{runScripts:'outside-only',pretendToBeVisual:true,url:'http://localhost'+route});
    try {
        const w=dom.window,d=w.document;
        w.ResizeObserver=class{observe(){}};w.matchMedia=()=>({matches:false,addEventListener(){}});
        w.eval(source);
        const notice=w.showToast('info','Taarifa').element;
        const path=d.querySelector('main > .erp-page-path');
        assert.equal(path.getAttribute('aria-label'),'Njia ya ukurasa');
        assert.equal(path.querySelector('[aria-current="page"]').textContent,label);
        assert.equal(path.querySelector('a')?.getAttribute('href'),hasParent?'/staff/dashboard':undefined);
        assert.equal(path.nextElementSibling,notice.parentElement);
        assert.equal(notice.parentElement.nextElementSibling,d.querySelector('.shell-content-frame'));
        assert.equal(d.getElementById('appToastContainer').childElementCount,0);
    } finally {dom.window.close();}
});
