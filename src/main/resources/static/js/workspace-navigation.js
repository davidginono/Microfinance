/* Progressive JSP navigation. The server still renders and authorizes every destination. */
(() => {
    'use strict';
    if (window.WorkspaceNavigation) return;
    const ownScript = document.currentScript || document.querySelector('script[data-workspace-navigation]');
    const native = {add:EventTarget.prototype.addEventListener, fetch:window.fetch.bind(window),
        push:history.pushState.bind(history), replace:history.replaceState.bind(history)};
    let scope, booting=false, committing=false, queued, request, generation=0, serial=Date.now(), collapsed;
    let viewKey=history.state?.workspaceNavigation?.key || ++serial;
    let entry={url:location.href,index:history.state?.workspaceNavigation?.index || 0};
    let reversing=false, pendingSidebarLink;
    const submissions=new WeakSet();
    const timers = {};
    for (const [schedule,cancel] of [['setTimeout','clearTimeout'],['setInterval','clearInterval'],['requestAnimationFrame','cancelAnimationFrame'],['requestIdleCallback','cancelIdleCallback']]) {
        if (!window[schedule]) continue;
        const start=window[schedule].bind(window), stop=window[cancel].bind(window);timers[schedule]=start;
        window[schedule]=(callback,...args)=>{
            const owner=scope;let id;
            id=start(typeof callback==='function' ? (...values)=>{
                if(schedule!=='setInterval')owner?.timers.delete(schedule+':'+id);
                if(owner?.alive!==false)callback(...values);
            } : callback,...args);
            owner?.timers.set(schedule+':'+id,()=>stop(id));return id;
        };
        window[cancel]=id=>{scope?.timers.delete(schedule+':'+id);stop(id);};
    }
    const createScope=()=>({alive:true,controller:new AbortController(),timers:new Map(),observers:new Set(),ready:[],load:[]});
    scope=createScope();
    document.documentElement.dataset.workspaceBooting='true';
    let documentReady=document.readyState==='complete';
    function onReady(callback){
        if(booting)scope.ready.push(callback);
        else if(!documentReady)document.addEventListener('DOMContentLoaded',callback,{once:true});
        else callback();
    }
    function loadingStatus(){
        const status=document.createElement('div');status.className='workspace-loading-status';
        status.setAttribute('role','status');status.setAttribute('aria-label',document.body.dataset.navigationLoading || '');
        const spinner=document.createElement('span');spinner.className='app-loading-spinner';spinner.dataset.loadingSize='workspace';
        spinner.setAttribute('aria-hidden','true');status.append(spinner);return status;
    }
    function prepare(main){
        if(!main || main.hasAttribute('data-workspace-initializing'))return;
        main.dataset.workspaceInitializing='true';main.setAttribute('aria-busy','true');
        const content=main.querySelector(':scope > .shell-content-frame');if(content)content.inert=true;
        const status=loadingStatus();status.dataset.workspaceBootStatus='true';main.prepend(status);
    }
    function reveal(){
        document.documentElement.removeAttribute('data-workspace-booting');
        const main=document.querySelector('[data-workspace-initializing]');
        if(main){
            main.querySelector('[data-workspace-boot-status]')?.remove();
            const content=main.querySelector(':scope > .shell-content-frame');if(content)content.inert=false;
            if(!main.classList.contains('is-workspace-pending'))main.removeAttribute('aria-busy');
            delete main.dataset.workspaceInitializing;
        }
    }
    native.add.call(document,'DOMContentLoaded',()=>{documentReady=true;timers.requestAnimationFrame(()=>{if(!committing)reveal();});},{once:true});
    EventTarget.prototype.addEventListener=function(type,callback,options){
        if (!callback) return;
        const owner=scope, settings=typeof options==='boolean'?{capture:options}:{...options};
        if(booting && ((this===document && type==='DOMContentLoaded') || (this===window && type==='load'))){
            owner[type==='load'?'load':'ready'].push(()=>typeof callback==='function'?callback.call(this,new Event(type)):callback.handleEvent(new Event(type)));
            return;
        }
        settings.signal=settings.signal ? AbortSignal.any([settings.signal,owner.controller.signal]) : owner.controller.signal;
        return native.add.call(this,type,callback,settings);
    };
    for (const name of ['MutationObserver','ResizeObserver','IntersectionObserver']) {
        const Original=window[name];if(!Original)continue;
        window[name]=class extends Original {
            constructor(callback){const owner=scope;super((...args)=>{if(owner.alive)callback(...args);});owner.observers.add(this);}
        };
    }
    const denials=new WeakMap();
    const denialCodes=new Set(['ACCESS_DENIED','MISSING_PERMISSION','FORM_EXPIRED','SESSION_EXPIRED']);
    function isDenial(data){
        return denialCodes.has(data?.code) && typeof data.message==='string' && data.message.trim();
    }
    function htmlDenial(page){
        const notice=page.querySelector('[data-workspace-denial][role="alert"]');
        if(!notice)return null;
        const data={code:notice.dataset.workspaceDenial,
            title:notice.querySelector('.workspace-permission-title')?.textContent.trim(),
            message:(notice.querySelector('[data-permission-message]') || notice).textContent.trim()};
        return isDenial(data) ? data : null;
    }
    function denial(response){
        if(response.status!==403 && response.status!==401)return null;
        if(response.url && new URL(response.url,location.href).origin!==location.origin)return null;
        const labels=document.getElementById('workspace-access-labels')?.dataset;
        return denials.get(response) || (response.status===401
            ? {code:'SESSION_EXPIRED',message:labels?.sessionExpired || 'Your session has expired. Sign in again to continue.'}
            : {code:'ACCESS_DENIED',message:labels?.denied || 'You do not have access to this page or action.'});
    }
    async function readDenial(response){
        if(!denial(response))return null;
        const type=response.headers?.get?.('Content-Type');
        if(response.clone && (type?.includes('application/problem+json') || type?.includes('application/json'))){
            const data=await response.clone().json().catch(()=>null);
            if(isDenial(data))denials.set(response,data);
        }else if(type?.includes('text/html') && response.clone){
            const html=await response.clone().text().catch(()=>null);
            const data=html && htmlDenial(new DOMParser().parseFromString(html,'text/html'));
            if(data)denials.set(response,data);
        }
        return denial(response);
    }
    function workspaceHeaders(headers){
        if(!Array.isArray(headers) && typeof headers?.entries!=='function'){
            return {...headers,'X-Workspace-Request':'1'};
        }
        const requestHeaders=new Headers(headers);
        requestHeaders.set('X-Workspace-Request','1');
        return requestHeaders;
    }
    function renderDenial(notice,failure,content=notice){
        if(!notice || !content)return;
        content.textContent=failure.message;
        notice.setAttribute('role','alert');
        notice.dataset.workspaceDenial=failure.code;
        notice.classList.toggle('workspace-permission-notice',failure.code==='MISSING_PERMISSION');
        if(failure.code!=='MISSING_PERMISSION')return;
        const labels=document.getElementById('workspace-access-labels')?.dataset;
        const title=document.createElement('strong');
        title.className='workspace-permission-title';
        title.textContent=labels?.permissionTitle || failure.title || 'You need permissions';
        const message=document.createElement('span');
        message.dataset.permissionMessage='';
        message.textContent=failure.message;
        content.replaceChildren(title,message);
        if(labels?.permissionHelp)content.append(' '+labels.permissionHelp);
        notice.classList.add('console-message');
        notice.dataset.messageType='error';
    }
    // Field feedback is replaced by its next value. Keep the alert inside that lifecycle.
    function inlineDenial(field,failure){
        if(!field)return;
        if(failure.code!=='MISSING_PERMISSION'){field.textContent=failure.message;return;}
        const notice=document.createElement('span');
        renderDenial(notice,failure);
        field.replaceChildren(notice);
    }
    function showDenial(response,region){
        const failure=denial(response);
        if(!failure)return false;
        if(region && window.AppLoading?.fail){
            const notice=window.AppLoading.fail(region,{label:failure.message});
            renderDenial(notice,failure,notice?.querySelector('span'));
        }else{
            const notice=window.showToast?.('error',failure.message)?.element;
            if(notice)renderDenial(notice,failure,notice.querySelector('[data-toast-text]'));
            else feedback(true,location.href,{denial:failure});
        }
        return true;
    }
    const initialTableRequests=new WeakMap();
    function startTableRows(main,url){
        for(const region of main.querySelectorAll('[data-table-fragment][data-table-await-load]')){
            const controller=new AbortController();
            const response=window.fetch(url,{workspaceRead:true,credentials:'same-origin',cache:'no-store',
                headers:{Accept:'text/html','X-Requested-With':'XMLHttpRequest'},signal:controller.signal})
                .catch(()=>null);
            initialTableRequests.set(region,{controller,response});
        }
    }
    function takeTableRows(region){
        const pending=initialTableRequests.get(region);
        initialTableRequests.delete(region);
        return pending;
    }
    window.fetch=async(url,options={})=>{
        const owner=scope, signal=options.signal ? AbortSignal.any([options.signal,owner.controller.signal]) : owner.controller.signal;
        const sameOrigin=new URL(url?.url || url,location.href).origin===location.origin;
        if(sameOrigin && document.body?.matches('.aws-console')){
            options={...options,headers:workspaceHeaders(options.headers ?? url?.headers)};
        }
        const network=sameOrigin && window.WorkspaceNetwork;
        const send=options.workspaceCommand && network ? network.command :
            options.workspaceRead && network ? network.read : null;
        const response=await (send?send(native.fetch,url,{...options,signal}):native.fetch(url,{...options,signal}));
        if(sameOrigin)await readDenial(response);
        if(!owner.alive)throw new DOMException('Workspace changed','AbortError');return response;
    };
    const state=(value,key=viewKey,index=entry.index)=>({...value,workspaceNavigation:{key,index}});
    history.pushState=(value,title,url)=>{native.push(state(value,viewKey,entry.index+1),title,url);entry={url:location.href,index:entry.index+1};};
    history.replaceState=(value,title,url)=>{native.replace(state(value),title,url);entry.url=location.href;};
    native.replace(state(history.state),'',location.href);
    function dispose(){
        window.dispatchEvent(new PageTransitionEvent('pagehide'));
        scope.alive=false;scope.controller.abort();scope.timers.forEach(stop=>stop());scope.observers.forEach(observer=>observer.disconnect());
        // These app singletons otherwise retain observers or closures from the previous JSP.
        for(const key of ['__neoSelectEnhancerLoaded','bindAppConfirmModal','SaccosRepaymentSchedule'])delete window[key];
    }
    function eligible(url){return url.origin===location.origin && !/\/(?:logout|login|auth|pdf|print|export|download)(?:\/|$)|\.(?:pdf|xlsx?|csv|zip|png|jpe?g|gif|svg)$/i.test(url.pathname);}
    function handles(link){
        if(!link?.matches('a[href]') || link.matches('[download],[target]:not([target="_self"]),[data-download-action],[data-print-action],[data-native-navigation]'))return false;
        const href=link.getAttribute('href');if(!href || href.startsWith('#'))return false;
        const url=new URL(link.href,location.href);if(!eligible(url))return false;
        if(url.pathname===location.pathname && url.search===location.search && url.hash)return false;
        return document.body.matches('.aws-console') && !!document.querySelector('.shell-main');
    }
    function handlesForm(form,submitter){
        if(!form?.matches('form') || !document.body.matches('.aws-console') || !form.closest('.shell-main,[role="dialog"],.app-modal-overlay') || form.matches('[data-native-navigation]'))return false;
        const method=(submitter?.getAttribute('formmethod') || form.method || 'get').toLowerCase();
        const target=submitter?.getAttribute('formtarget') || form.target;
        if((target && target!=='_self') || (method!=='get' && !(method==='post' && form.hasAttribute('data-workspace-submit'))))return false;
        return eligible(new URL(submitter?.getAttribute('formaction') || form.getAttribute('action') || location.href,location.href));
    }
    function settingsForm(form,submitter){
        if(!form?.matches('form') || form.hasAttribute('data-native-navigation'))return false;
        const target=submitter?.getAttribute('formtarget') || form.target;
        if(target && target!=='_self')return false;
        const url=new URL(submitter?.getAttribute('formaction') || form.getAttribute('action') || location.href,location.href);
        return eligible(url) && (form.hasAttribute('data-access-edit-form') || /^\/(?:admin\/(?:settings-controls|platform-settings)|(?:app|staff)\/settings)(?:\/|$)/.test(url.pathname));
    }
    function navigate(destination,options={}){
        const url=new URL(destination,location.href);
        if(eligible(url))return visit(url.href,options);
        if(url.origin===location.origin && /\/(?:pdf|export|download)(?:\/|$)|\.(?:pdf|xlsx?|csv|zip)$/i.test(url.pathname) && window.downloadExport)return window.downloadExport(url.href);
        if(url.origin===location.origin && /\/print(?:\/|$)/i.test(url.pathname) && window.printExport)return window.printExport(url.href);
        location.assign(url.href);
    }
    const scrollPositions=new Map();
    function clearFeedback(){
        document.getElementById('workspace-navigation-feedback')?.remove();
        const main=document.querySelector('.shell-main.is-workspace-pending');
        if(main){
            main.classList.remove('is-workspace-pending');main.removeAttribute('aria-busy');
            const position=scrollPositions.get(viewKey);if(position)main.scrollTo({...position,behavior:'instant'});
        }
    }
    function highlightSidebarLink(link){
        // Keep aria-current on the displayed page until its replacement arrives.
        pendingSidebarLink?.removeAttribute('data-workspace-nav-pending');
        pendingSidebarLink=link;
        pendingSidebarLink?.setAttribute('data-workspace-nav-pending','');
    }
    const feedback=(failed,url,options={})=>{
        clearFeedback();
        const main=document.querySelector('.shell-main');if(!main)return;
        const box=failed?document.createElement('div'):loadingStatus();box.id='workspace-navigation-feedback';
        if(!failed){
            main.classList.add('is-workspace-pending');main.setAttribute('aria-busy','true');
        }else{
            box.className='workspace-navigation-feedback';box.setAttribute('role','alert');
            const label=document.createElement('span');
            if(options.denial)renderDenial(box,options.denial,label);
            else label.textContent=document.body.dataset.navigationError;
            const actions=document.createElement('div');actions.className='workspace-navigation-actions';
            const retry=document.createElement('button');retry.type='button';retry.className='app-btn btn-neutral';retry.textContent=document.body.dataset.navigationRetry;
            retry.onclick=()=>{
                if(!options.submission)return visit(url,{force:true,sidebarLink:options.sidebarLink});
                const {form,submitter}=options.submission;if(submitter)form.requestSubmit(submitter);else form.requestSubmit();
            };
            const dismiss=document.createElement('button');dismiss.type='button';dismiss.className='workspace-navigation-dismiss';
            dismiss.title=document.body.dataset.dismissNotification || 'Dismiss notification';
            dismiss.setAttribute('aria-label',dismiss.title);
            dismiss.innerHTML='<svg class="app-toast-close-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" aria-hidden="true"><path d="M6 6l12 12M18 6L6 18"/></svg>';
            dismiss.onclick=()=>{
                const heading=main.querySelector('.erp-page-title,h1,[data-workspace-title]') || main;
                if(!heading.hasAttribute('tabindex'))heading.tabIndex=-1;
                clearFeedback();
                heading.focus({preventScroll:true});
            };
            if(!options.denial)actions.append(retry);
            actions.append(dismiss);box.append(label,actions);
        }
        const breadcrumb = failed && main.querySelector(':scope > .erp-page-path');
        if (breadcrumb) breadcrumb.after(box);
        else main.prepend(box);
        if(options.denial)box.scrollIntoView?.({block:'nearest',behavior:'instant'});
    };
    const allowed=(url,resume)=>document.dispatchEvent(new CustomEvent('workspace:before-navigate',{cancelable:true,detail:{url,resume}}));
    function formError(form,message,action,failure){
        clearFeedback();
        form.inert=false;
        let alert=form.querySelector('[data-workspace-form-error]');
        if(!alert){
            alert=document.createElement('div');alert.dataset.workspaceFormError='';
            alert.className='console-message';alert.dataset.messageType='error';
            alert.setAttribute('role','alert');alert.tabIndex=-1;
            const submitter=form.querySelector('button[type="submit"],input[type="submit"]');
            const group=submitter?.parentElement;
            const actions=form.querySelector('.platform-settings-actions,.app-modal-actions,.minor-admin-create-actions,[data-form-actions]')
                || (group && group!==form && !group.querySelector('input:not([type="hidden"]),select,textarea') ? group : submitter);
            if(actions)actions.before(alert);else form.append(alert);
        }
        if(failure)renderDenial(alert,failure);
        else{
            alert.classList.remove('workspace-permission-notice');
            delete alert.dataset.workspaceDenial;
            alert.textContent=message;
        }
        if(action){
            const href=new URL(action.getAttribute('href'),location.href);
            if(href.origin===location.origin){
                const link=document.createElement('a');link.href=href;link.textContent=action.textContent;
                alert.append(' ',link);
            }
        }
        alert.focus({preventScroll:true});alert.scrollIntoView?.({block:'nearest',behavior:'instant'});
    }
    function undoPop(previous,target){reversing=true;history.go(previous.index-target.index);}
    async function prepareStyles(page,signal){
        // Body-owned page styles must be ready before their new components become visible.
        for(const style of page.body.querySelectorAll('link[rel="stylesheet"],style'))page.head.append(style);
        const current=new Map([...document.head.querySelectorAll('link[rel="stylesheet"]')].map(link=>[link.href,link]));
        const staged=new Map(),pending=new Set();
        try{
            await Promise.all([...page.head.querySelectorAll('link[rel="stylesheet"]')].map(source=>{
                const href=new URL(source.getAttribute('href'),location.href).href;
                if(current.has(href) || staged.has(href))return;
                const link=document.importNode(source,true);link.media='not all';staged.set(href,link);
                return new Promise((resolve,reject)=>{
                    let settled=false;
                    const finish=error=>{if(settled)return;settled=true;clearTimeout(timeout);pending.delete(abort);signal.removeEventListener('abort',abort);error?reject(error):resolve();};
                    const abort=()=>finish(new DOMException('Workspace changed','AbortError'));
                    const timeout=timers.setTimeout(()=>finish(new Error('Workspace stylesheet')),20000);
                    native.add.call(link,'load',()=>finish(),{once:true});native.add.call(link,'error',()=>finish(new Error('Workspace stylesheet')),{once:true});
                    pending.add(abort);signal.addEventListener('abort',abort,{once:true});document.head.append(link);
                    if(signal.aborted)abort();
                });
            }));
            return staged;
        }catch(error){pending.forEach(abort=>abort());staged.forEach(link=>link.remove());throw error;}
    }
    function replaceHead(page,staged,preloads){
        const styles=new Map([...document.head.querySelectorAll('link[rel="stylesheet"]')].map(link=>[link.href,link]));
        const keep=new Set(preloads), additions=[];
        if(ownScript)keep.add(ownScript);
        for(const child of [...page.head.childNodes]){
            const existing=child.nodeType===1 && child.matches('link[rel="stylesheet"]') && styles.get(new URL(child.getAttribute('href'),location.href).href);
            if(existing){
                keep.add(existing);additions.push(existing);
                if(staged.has(existing.href)){if(child.hasAttribute('media'))existing.media=child.media;else existing.removeAttribute('media');}
            }else additions.push(document.importNode(child,true));
        }
        // Shared styles stay connected, so the header and sidebar never lose their layout.
        for(const child of [...document.head.childNodes])if(!keep.has(child))child.remove();
        // Do not detach/reappend unchanged styles: that can reload them and flash the shell.
        let anchor=null;
        for(const child of additions.reverse()){
            if(child.parentNode!==document.head || (anchor && child.compareDocumentPosition(anchor)&Node.DOCUMENT_POSITION_PRECEDING))document.head.insertBefore(child,anchor);
            anchor=child;
        }
    }
    function replaceBody(page){
        // Replace the workspace while updating authorized shell text/attributes in place.
        // Unchanged header, navigation and layout nodes remain connected throughout the save.
        function sync(current,fresh){
            if(current.nodeType!==fresh.nodeType || (current.nodeType===1 && (current.tagName!==fresh.tagName || current.id!==fresh.id || fresh.matches('.shell-main,template,dialog,[role="dialog"],[role="alertdialog"],.app-modal-overlay,.session-timeout-overlay')))){
                current.replaceWith(fresh);return fresh;
            }
            if(current.nodeType!==1){if(current.nodeValue!==fresh.nodeValue)current.nodeValue=fresh.nodeValue;return current;}
            for(const attribute of [...current.attributes])if(!fresh.hasAttribute(attribute.name))current.removeAttribute(attribute.name);
            for(const attribute of fresh.attributes)if(current.getAttribute(attribute.name)!==attribute.value)current.setAttribute(attribute.name,attribute.value);
            const keyed=new Map([...current.children].filter(child=>child.id).map(child=>[child.id,child]));
            let cursor=current.firstChild;
            for(const child of [...fresh.childNodes]){
                const id=child.nodeType===1?child.id:'';
                const match=id?keyed.get(id):cursor;
                if(!match || (!id && match.nodeType===1 && match.id)){
                    current.insertBefore(child,cursor);continue;
                }
                if(match!==cursor)current.insertBefore(match,cursor);
                cursor=sync(match,child).nextSibling;
            }
            while(cursor){const next=cursor.nextSibling;cursor.remove();cursor=next;}
            return current;
        }
        sync(document.body,document.importNode(page.body,true));
    }
    // Keep only the shared code. Each call creates fresh state and bindings in the new scope.
    const initializers=new Map();
    function registerInitializer(initialize){
        const src=document.currentScript?.src;
        if(src)initializers.set(src,initialize);
    }
    function preloadScripts(scripts,base,preloads){
        // Fetch alongside destination CSS. execute() still enforces the original script order.
        const pending=new Set();
        for(const source of scripts){
            if(!source.hasAttribute('src') || source.type==='module')continue;
            const url=new URL(source.getAttribute('src'),base);
            if(url.origin!==location.origin || url.href===ownScript?.src || initializers.has(url.href) || pending.has(url.href))continue;
            pending.add(url.href);
            const hint=document.createElement('link');
            hint.rel='preload';
            hint.as='script';
            hint.href=url.href;
            for(const name of ['crossorigin','integrity','referrerpolicy','nonce']){
                if(source.hasAttribute(name))hint.setAttribute(name,source.getAttribute(name));
            }
            preloads.push(hint);
            document.head.append(hint);
        }
    }
    async function execute(source,key){
        if(source.hasAttribute('src')){
            const href=new URL(source.getAttribute('src'),location.href).href;
            if(href===ownScript?.src)return;
            const initialize=initializers.get(href);
            if(initialize){
                initialize();
                return;
            }
        }
        await new Promise((resolve,reject)=>{
            const script=document.createElement('script');
            for(const attribute of source.attributes)if(!['async','defer','src'].includes(attribute.name))script.setAttribute(attribute.name,attribute.value);
            if(source.src){
                let url=new URL(source.getAttribute('src'),location.href);
                // Modules are otherwise evaluated once per document, including form-specific modules.
                if(source.type==='module')url.searchParams.set('workspace',String(key));
                script.src=url.href;script.async=false;
                const timeout=timers.setTimeout(()=>{script.remove();reject(new Error('Workspace script'));},20000);
                native.add.call(script,'load',()=>{clearTimeout(timeout);resolve();},{once:true});
                native.add.call(script,'error',()=>{clearTimeout(timeout);reject(new Error('Workspace script'));},{once:true});
            }else script.textContent='{\n'+source.textContent+'\n}';
            document.head.append(script);
            if(!source.src && source.type!=='module')resolve();
        });
    }
    async function visit(destination,options={}){
        const url=new URL(destination,location.href);if(!eligible(url))return false;
        const network=window.WorkspaceNetwork;
        if(network?.busy(!options.submission)){
            if(options.pop)undoPop(options.previous,options.pop);
            return true;
        }
        if(committing){queued=[url.href,options];highlightSidebarLink(options.sidebarLink);return true;}
        if(!options.force && !options.pop && url.href===location.href){++generation;request?.abort();highlightSidebarLink();clearFeedback();return true;}
        if(!allowed(url.href,()=>options.pop?history.go(options.pop.index-options.previous.index):visit(url.href,options))){
            if(options.pop)undoPop(options.previous,options.pop);return false;
        }
        const attempt=options.submission && network?.start(options.submission.form);
        if(options.submission && network && !attempt)return true;
        request?.abort();const controller=new AbortController();request=controller;const version=++generation;
        highlightSidebarLink(options.sidebarLink);
        let didCommit=false,initialized=false,staged;
        const preloads=[];
        const recover=options.submission?.form?.dataset.workspaceSubmit==='recover';
        // A first GET can still be rendering its JSP. A newer visit can always cancel it.
        const submissionTimeout=options.submission ? timers.setTimeout(()=>controller.abort(),attempt?90000:20000) : null;
        const sourceMain=document.querySelector('.shell-main');
        if(sourceMain && !sourceMain.hasAttribute('aria-busy')){
            scrollPositions.delete(viewKey);scrollPositions.set(viewKey,{top:sourceMain.scrollTop,left:sourceMain.scrollLeft});
            if(scrollPositions.size>32)scrollPositions.delete(scrollPositions.keys().next().value);
        }
        if(!recover && !attempt)feedback(false,url.href);
        try{
            const requestStartedAt=Date.now();
            const headers=workspaceHeaders({Accept:'text/html'});
            if(attempt)headers['X-Submission-Id']=attempt.id;
            const init={...options.submission?.request,credentials:'same-origin',cache:'no-store',headers,signal:controller.signal};
            const response=await (network && !options.submission ? network.read(native.fetch,url.href,init) : native.fetch(url.href,init));
            if(version!==generation)return true;
            const finalUrl=new URL(response.url || url.href,location.href);
            if(!finalUrl.hash && url.hash && finalUrl.pathname===url.pathname && finalUrl.search===url.search)finalUrl.hash=url.hash;
            if(finalUrl.origin!==location.origin)throw new Error('Workspace origin');
            if(/\/(?:login|auth)(?:\/|$)/i.test(finalUrl.pathname)){
                if(attempt){
                    const expired=denial({status:401});
                    formError(options.submission.form,expired.message,null,expired);
                }else location.assign(finalUrl.href);
                return true;
            }
            let accessFailure=await readDenial(response);
            let page;
            if(!accessFailure && response.ok && response.headers.get('Content-Type')?.includes('text/html')){
                page=new DOMParser().parseFromString(await response.text(),'text/html');
                accessFailure=htmlDenial(page);
            }
            if(version!==generation)return true;
            if(accessFailure){
                if(options.pop)undoPop(options.previous,options.pop);
                if(options.submission)formError(options.submission.form,accessFailure.message,null,accessFailure);
                else feedback(true,url.href,{denial:accessFailure});
                return true;
            }
            if(!page)throw new Error('Workspace response');
            const sessionPrompt=page.getElementById('sessionInactivityPrompt');
            if(sessionPrompt)sessionPrompt.dataset.clientRequestStartedAt=String(requestStartedAt);
            if(version!==generation)return true;
            if(!page.body.matches('.aws-console') || !page.querySelector('.shell-main') || !page.querySelector('#appSidebar'))throw new Error('Workspace shell');
            if(recover){
                const error=page.querySelector('[data-workspace-response-error],[data-toast-type="error"]') ||
                    // Inspect server markup before presentation scripts add data-message-type.
                    [...page.querySelectorAll('.shell-main :is([data-message-type="error"],[role="alert"]:not([data-message-type]),.coa-error,.loan-error-summary,.accounting-error-summary,.field-error)')]
                        .find(message=>message.textContent.trim() && !message.closest('[hidden],.hidden,[aria-hidden="true"],dialog:not([open]),template'));
                if(error){
                    const form=options.submission.form;
                    form.inert=false;
                    if(form.hasAttribute('data-workspace-field-errors')){
                        const fields=[...error.querySelectorAll('[data-field-error-for]')];
                        const global=error.querySelector('[data-workspace-global-error]');
                        const unbound=window.FormValidation?.applyServerErrors(form,fields) || fields.map(field=>field.textContent.trim());
                        const summary=[global?.textContent.trim(),...unbound].filter(Boolean).join(' ');
                        if(summary || !fields.length)formError(form,summary || error.dataset.toastMessage || error.textContent.trim(),error.querySelector('a[data-workspace-error-link][href]'));
                        else form.querySelector('[data-workspace-form-error]')?.remove();
                        if(fields.length)window.FormValidation?.focusFirst(form);
                        return true;
                    }
                    const returned=[...page.querySelectorAll('form[data-onboarding-form]')]
                        .find(candidate=>candidate.dataset.onboardingForm===form.dataset.onboardingForm);
                    if(!returned||
                        form.dispatchEvent(new CustomEvent('profile:validation-response',{cancelable:true,detail:returned}))) {
                        formError(form,error.dataset.toastMessage || error.textContent.trim());
                    }
                    return true;
                }
                const anchor=options.submission.form.dataset.workspaceReturn;
                if(anchor && finalUrl.pathname===location.pathname && finalUrl.search===location.search)finalUrl.hash=anchor;
                if(options.submission.form.dataset.workspaceSuccessHash)finalUrl.hash=options.submission.form.dataset.workspaceSuccessHash;
            }
            const scripts=[...page.querySelectorAll('script')].filter(script=>!script.type || /^(?:text\/javascript|application\/javascript|module)$/.test(script.type));
            preloadScripts(scripts,finalUrl,preloads);
            staged=await prepareStyles(page,controller.signal);
            if(version!==generation)return true;
            // A discard confirmation may resume a read. A sent command must never
            // be used as a resume callback a second time.
            if(!attempt && !allowed(url.href,()=>options.pop?history.go(options.pop.index-options.previous.index):visit(url.href,options))){if(options.pop)undoPop(options.previous,options.pop);return false;}
            // Replacing main removes its pending status. Restoring its old scroll position
            // here would force a layout of the entire outgoing workspace.
            highlightSidebarLink();committing=true;didCommit=true;
            collapsed=window.matchMedia('(min-width: 1024px)').matches?document.documentElement.classList.contains('shell-sidebar-collapsed'):(collapsed ?? true);
            if(page.querySelector('[data-resource-form-page]'))collapsed=true;
            scripts.forEach(script=>script.remove());
            attempt?.acknowledge();
            dispose();scope=createScope();booting=true;
            for(const element of [document.documentElement,document.body]){
                const fresh=element===document.body?page.body:page.documentElement;
                [...element.attributes].forEach(attribute=>element.removeAttribute(attribute.name));
                [...fresh.attributes].forEach(attribute=>element.setAttribute(attribute.name,attribute.value));
            }
            document.documentElement.classList.toggle('shell-sidebar-collapsed',collapsed && window.matchMedia('(min-width: 1024px)').matches);
            replaceHead(page,staged,preloads);
            replaceBody(page);
            prepare(document.querySelector('.shell-main'));
            viewKey=options.pop?.key || ++serial;
            if(options.pop || options.replace || (recover && finalUrl.pathname===location.pathname && finalUrl.search===location.search)){entry={url:finalUrl.href,index:options.pop?.index ?? entry.index};native.replace(state(history.state),'',finalUrl.href);}
            else{entry={url:finalUrl.href,index:entry.index+1};native.push(state({},viewKey,entry.index),'',finalUrl.href);}
            startTableRows(document.querySelector('.shell-main'),finalUrl.href);
            const deferred=scripts.filter(script=>script.defer || script.type==='module');
            for(const script of scripts.filter(script=>!deferred.includes(script)))await execute(script,version);
            for(const script of deferred)await execute(script,version);
            for(const callback of scope.ready.splice(0))callback();
            for(const callback of scope.load.splice(0))callback();
            await new Promise(resolve=>timers.requestAnimationFrame(resolve));
            reveal();
            initialized=true;
            booting=false;window.dispatchEvent(new PageTransitionEvent('pageshow',{persisted:false}));
            const title=document.querySelector('[data-workspace-flashbar] [data-app-toast]') || document.querySelector('.erp-page-title,h1,[data-workspace-title]');if(title){title.setAttribute('tabindex','-1');title.focus({preventScroll:true});}
            if(options.pop)document.querySelector('.shell-main').scrollTo({...scrollPositions.get(viewKey),behavior:'instant'});
            else{
                const notice=options.submission && document.querySelector('[data-workspace-flashbar] [data-app-toast]');
                const anchor=finalUrl.hash && document.getElementById(decodeURIComponent(finalUrl.hash.slice(1)));
                if(notice && window.scrollToFeedback)window.scrollToFeedback(notice);
                else if(notice || anchor)(notice || (anchor.previousElementSibling?.matches('[data-workspace-flashbar]')?anchor.previousElementSibling:anchor)).scrollIntoView({block:'start',behavior:'instant'});
                else document.querySelector('.shell-main').scrollTo({top:0,left:0,behavior:'instant'});
            }
            document.dispatchEvent(new CustomEvent('workspace:navigated',{detail:{url:finalUrl.href}}));
        }catch(error){
            if(version===generation){
                if(options.pop && !didCommit)undoPop(options.previous,options.pop);
                if(attempt && !didCommit){
                    clearFeedback();
                    await attempt.lost();
                }else if(attempt){
                    // A destination asset failed after the server answered. Never replay the form.
                    feedback(true,location.href);
                }else if(recover && !didCommit)formError(options.submission.form,document.body.dataset.submissionError || document.body.dataset.navigationError);
                else feedback(true,url.href,options);
            }
        }finally{
            preloads.forEach(link=>link.remove());
            attempt?.end();
            if(submissionTimeout!==null)clearTimeout(submissionTimeout);
            if(!didCommit)staged?.forEach(link=>link.remove());
            if(didCommit){
                booting=false;committing=false;
                if(initialized)reveal();
                else{const main=document.querySelector('[data-workspace-initializing]');if(main){main.removeAttribute('aria-busy');main.querySelector('[data-workspace-boot-status]')?.remove();}}
            }
            if(version===generation && !didCommit)highlightSidebarLink();
            if(version===generation && document.getElementById('workspace-navigation-feedback')?.getAttribute('role')==='status')clearFeedback();
            if(didCommit && queued){const next=queued;queued=null;highlightSidebarLink();void visit(...next);}
        }
        return true;
    }
    window.WorkspaceNavigation={visit,navigate,handles,handlesForm,onReady,prepare,registerInitializer,takeTableRows,denial,showDenial,renderDenial,inlineDenial,rememberSidebar(value){collapsed=value;},get sidebarCollapsed(){return collapsed;},get restoring(){return committing;}};
    native.add.call(window,'click',event=>{
        if(event.defaultPrevented || event.button!==0 || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey)return;
        const link=event.target.closest?.('a[href]');if(!handles(link))return;
        event.preventDefault();
        void visit(link.href,{
            force:link.hasAttribute('data-table-reload'),
            sidebarLink:link.closest('.shell-sidebar-scroll')?link:undefined
        });
    });
    native.add.call(window,'submit',event=>{
        const form=event.target,submitter=event.submitter;
        if(event.defaultPrevented || !handlesForm(form,submitter))return;
        if(submissions.has(form)){event.preventDefault();return;}
        const url=new URL(submitter?.getAttribute('formaction') || form.getAttribute('action') || location.href,location.href);
        const method=(submitter?.getAttribute('formmethod') || form.method || 'get').toLowerCase();
        const data=new FormData(form,submitter || undefined);
        if(submitter?.name && !data.has(submitter.name))data.append(submitter.name,submitter.value);
        event.preventDefault();
        if(method==='get'){
            url.search='';for(const [name,value] of data)url.searchParams.append(name,typeof value==='string'?value:value.name);
            void visit(url.href,{force:true});
        }else{
            // Only explicitly opted-in forms use this path; native commands retain their controllers.
            const body=form.enctype==='multipart/form-data'?data:new URLSearchParams();
            if(body!==data)for(const [name,value] of data)if(typeof value==='string')body.append(name,value);
            submissions.add(form);
            document.dispatchEvent(new CustomEvent('workspace:form-pending',{detail:{form}}));
            const recover=form.dataset.workspaceSubmit==='recover' || !!window.WorkspaceNetwork;
            const controls=recover?[...form.querySelectorAll('button[type="submit"],button:not([type]),input[type="submit"]')].filter(control=>!control.disabled):[];
            const finish=recover?window.AppLoading?.action(submitter):null;
            if(recover){form.setAttribute('aria-busy','true');form.inert=true;controls.forEach(control=>control.disabled=true);}
            void visit(url.href,{force:true,submission:{form,submitter,request:{method:'POST',body}}}).finally(()=>{
                submissions.delete(form);finish?.();
                if(recover){form.removeAttribute('aria-busy');form.inert=false;controls.forEach(control=>control.disabled=false);}
                if(form.isConnected)document.dispatchEvent(new CustomEvent('workspace:form-settled',{detail:{form}}));
            });
        }
    });
    native.add.call(document,'submit',event=>{
        const form=event.target,submitter=event.submitter;
        if(document.body.matches('.aws-console') && settingsForm(form,submitter) && !form.hasAttribute('data-workspace-submit')
            && (submitter?.getAttribute('formmethod') || form.method).toLowerCase()==='post')form.dataset.workspaceSubmit='recover';
        // Keep the original controller, encoding, submit button and CSRF values. Explicit
        // native forms and custom submit handlers retain ownership of their requests.
        if(window.WorkspaceNetwork && form instanceof HTMLFormElement && !form.hasAttribute('data-workspace-submit')
            && !form.hasAttribute('data-native-navigation') && form.closest('.shell-main,[role="dialog"],.app-modal-overlay')
            && (submitter?.getAttribute('formmethod') || form.method).toLowerCase()==='post'
            && eligible(new URL(submitter?.getAttribute('formaction') || form.action,location.href))){
            form.dataset.workspaceSubmit='tracked';
        }
    },true);
    native.add.call(window,'popstate',event=>{
        const marker=event.state?.workspaceNavigation,previous={...entry};
        if(reversing){reversing=false;entry={url:location.href,index:marker?.index || 0};return;}
        if(!marker || marker.key===viewKey){entry={url:location.href,index:marker?.index || 0};return;}
        event.stopImmediatePropagation();
        void visit(location.href,{pop:{key:marker.key,index:marker.index},previous});
    });
})();
