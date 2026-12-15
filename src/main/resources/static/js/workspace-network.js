/* One live announcement per workspace. Only reads may be repeated automatically. */
(function mountNetwork() {
    'use strict';
    const nav=window.WorkspaceNavigation;
    nav?.registerInitializer?.(mountNetwork);
    const labels=document.getElementById('workspace-network-labels')?.dataset;
    if(!labels)return;
    const lifetime=new AbortController();
    const pending=new Map(), unresolved=new Map(), commands=new Set();
    const unsent=new Set();
    const live=document.createElement('span');
    live.className='workspace-network-status';
    live.setAttribute('role','status');
    live.setAttribute('aria-live','polite');
    live.setAttribute('aria-atomic','true');
    let timer,checking=0,writes=0,warningUntil=0,loggingOut=false;
    // Only random references travel with this history entry. Never serialize form data.
    const prior=history.state?.pendingSubmissions;
    const references=new Set(Array.isArray(prior)?prior.filter(id=>typeof id==='string'&&/^[0-9a-f-]{36}$/i.test(id)):[]);
    function remember(id,active){
        if(active)references.add(id);
        else if(!references.delete(id))return;
        try{
            const state={...history.state};
            if(references.size)state.pendingSubmissions=[...references];
            else delete state.pendingSubmissions;
            history.replaceState(state,'');
        }catch(error){ /* Keep protecting the live form if browser history is unavailable. */ }
    }

    const waitDelay=3000;
    function activeSpinner(dialog){
        // A workspace transition hides the old content, including any pending tables.
        let first;
        for(const owner of pending.keys()){
            if(!owner.isConnected || !owner.matches('.app-loading-spinner') || (dialog && !dialog.contains(owner)))continue;
            if(owner.closest('.workspace-loading-status'))return owner;
            if(!first || owner.closest('.app-action-loading'))first=owner;
        }
        return first;
    }
    function display(message,spinner,dialog){
        if(!message){
            live.remove();
            live.textContent='';
            return;
        }
        // Keep the label out of the button's accessible name and fixed-size icon area.
        const anchor=spinner?.closest('button,a,[role="button"]') || spinner;
        if(anchor){
            if(anchor.nextSibling!==live)anchor.after(live);
        }else{
            const host=dialog || document.querySelector('.shell-main,form[aria-busy="true"]') || document.body;
            if(live.parentNode!==host)host.prepend(live);
        }
        if(live.textContent!==message){
            live.textContent=message;
            if(!window.matchMedia?.('(prefers-reduced-motion: reduce)').matches){
                live.animate?.([{opacity:0,transform:'translateX(-4px)'},{opacity:1,transform:'translateX(0)'}],
                    {duration:240,easing:'ease-out'});
            }
        }
    }
    function announce(){
        clearTimeout(timer);
        if(lifetime.signal.aborted)return;
        const now=performance.now();
        if(!pending.size && !checking && now>=warningUntil && navigator.onLine){
            if(live.parentNode)display('');
            return;
        }
        const dialog=document.querySelector('dialog[open]');
        const spinner=labels.checkUrl ? activeSpinner(dialog) : document.querySelector('[data-login-submit-loading]:not(.hidden) .auth-submit-spinner');
        let message='';
        if(!navigator.onLine)message=labels.offline;
        else if(checking)message=labels.checking;
        else if(now<warningUntil){
            message=labels.pending;
            timer=setTimeout(announce,warningUntil-now);
        }else if(pending.size && (!dialog || spinner || writes)){
            const started=pending.get(spinner) ?? Math.min(...pending.values());
            const remaining=waitDelay-(now-started);
            if(remaining<=0)message=labels.wait;
            else timer=setTimeout(announce,Math.ceil(remaining));
        }
        display(message,spinner,dialog);
    }
    function track(owner){
        if(!pending.has(owner))pending.set(owner,performance.now());
        announce();
        return ()=>{pending.delete(owner);announce();};
    }
    window.addEventListener('offline',announce);
    announce();
    if(labels.checkUrl===undefined){
        // Authentication keeps its native redirects, OTP handling and session policy.
        // It has no staff receipts, request replay or access to previous form state.
        window.addEventListener('online',announce);
        window.addEventListener('pageshow',()=>{pending.clear();announce();});
        document.addEventListener('submit',event=>{
            if(!navigator.onLine){
                event.preventDefault();event.stopImmediatePropagation();announce();
                return;
            }
            queueMicrotask(()=>{if(!event.defaultPrevented)track(event.target);});
        },true);
        window.authFetch=async(...args)=>{
            const finish=track({});
            try{return await fetch(...args);}
            finally{finish();}
        };
        return;
    }
    // Covers initial page, tables, dialogs and controls, including asynchronously added spinners.
    function scan(node){
        if(node.nodeType!==1)return;
        if(node.matches('.app-loading-spinner')&&!node.closest('[hidden],.hidden,dialog:not([open])'))track(node);
        for(const spinner of node.querySelectorAll('.app-loading-spinner')){
            if(!spinner.closest('[hidden],.hidden,dialog:not([open])'))track(spinner);
        }
    }
    const observer=new MutationObserver(records=>{
        let removed=false;
        for(const record of records){
            if(record.target===live)continue;
            if(record.type==='attributes'){
                removed=true;
                scan(record.target);
            }
            for(const node of record.addedNodes)scan(node);
            if(record.removedNodes.length)removed=true;
        }
        if(removed){
            for(const owner of pending.keys())if(owner.nodeType&&(!owner.isConnected||owner.closest('[hidden],.hidden,dialog:not([open])')))pending.delete(owner);
            announce();
        }
    });
    observer.observe(document.body,{childList:true,subtree:true,attributeFilter:['hidden','open']});
    scan(document.body);
    window.addEventListener('online',()=>{
        announce();
        for(const [owner,item] of unresolved){
            if(item.waiting)void reconcile(owner,item.id);
        }
    });
    document.addEventListener('session:logout',()=>{loggingOut=true;});
    function hasUnsentWork(){
        for(const form of unsent){
            if(!form.isConnected)unsent.delete(form);
        }
        return unsent.size>0;
    }
    function hasUnknownResult(){
        return [...unresolved.values()].some(item=>item.state!=='CONFIRMED');
    }
    window.addEventListener('beforeunload',event=>{
        if(loggingOut || (!writes && !hasUnknownResult() && !hasUnsentWork()))return;
        event.preventDefault();
        event.returnValue=true;
    });
    window.addEventListener('pagehide',event=>{
        if(event.persisted)return;
        lifetime.abort();
        observer.disconnect();
        clearTimeout(timer);
        live.remove();
    });
    function wait(signal,delay){
        return new Promise((resolve,reject)=>{
            if(signal.aborted){reject(signal.reason);return;}
            let timeout;
            function finish(){
                clearTimeout(timeout);
                window.removeEventListener('online',finish);
                signal.removeEventListener('abort',finish);
                if(signal.aborted)reject(signal.reason);else resolve();
            }
            signal.addEventListener('abort',finish,{once:true});
            if(navigator.onLine)timeout=setTimeout(finish,delay);
            else window.addEventListener('online',finish,{once:true});
        });
    }
    async function read(send,url,options){
        const target=new URL(url,location.href);
        // Exclude navigation commands, number reservation, downloads and links with side effects.
        if(target.origin!==location.origin || (options.method||'GET').toUpperCase()!=='GET'
            || /\/(?:auth|login|logout|session|new|create|number|open|activate|confirm|download|print|export|pdf|xlsx)(?:\/|$)/i.test(target.pathname)){
            return send(url,options);
        }
        // The shell already provides a signal scoped to the requesting workspace. In
        // particular the next register starts fetching before its scripts remount.
        const signal=options.signal || lifetime.signal;
        for(let attempt=0;;attempt++){
            if(!navigator.onLine || attempt)await wait(signal,350*3**(attempt-1)+Math.random()*150);
            signal.throwIfAborted();
            try{
                const response=await send(url,{...options,signal});
                if(attempt>=2 || response.redirected || ![502,503,504].includes(response.status)
                    || response.headers?.get('Retry-After'))return response;
                await response.body?.cancel();
            }catch(error){
                if(signal.aborted || error.name!=='TypeError' || attempt>=2)throw error;
            }
        }
    }

    function uuid(){
        if(crypto.randomUUID)return crypto.randomUUID();
        const bytes=crypto.getRandomValues(new Uint8Array(16));
        bytes[6]=(bytes[6]&15)|64;
        bytes[8]=(bytes[8]&63)|128;
        return [...bytes].map((b,i)=>([4,6,8,10].includes(i)?'-':'')+b.toString(16).padStart(2,'0')).join('');
    }
    function report(owner,state,id){
        const form=owner instanceof HTMLFormElement?owner:null;
        if(form && (state==='OFFLINE'||state==='NOT_RECEIVED'))unsent.add(form);
        const host=form || document.querySelector('dialog[open]') || document.querySelector('.shell-main');
        if(!host)return;
        let box=host.querySelector(':scope > .submission-outcome');
        if(!box){
            box=document.createElement('div');
            box.className='submission-outcome';
            box.tabIndex=-1;
            host.prepend(box);
        }
        box.dataset.state=state;
        box.setAttribute('role',state==='CONFIRMED'?'status':'alert');
        box.replaceChildren(state==='CONFIRMED'?labels.confirmed:state==='NOT_RECEIVED'?labels.safe:
            state==='OFFLINE'?labels.unsent:labels.uncertain);
        if(id){
            const reference=document.createElement('small');
            reference.textContent=labels.reference+' '+id;
            box.append(reference);
            if(state!=='CONFIRMED'){
                const button=document.createElement('button');
                button.type='button';
                button.className='app-btn btn-neutral';
                button.textContent=labels.check;
                button.addEventListener('click',()=>{button.disabled=true;void reconcile(owner,id);});
                box.append(button);
            }
        }
        if(form)form.inert=false;
        box.focus({preventScroll:true});
        box.scrollIntoView?.({block:'nearest'});
    }
    async function reconcile(owner,id){
        const entry=unresolved.get(owner);
        if(!entry||entry.id!==id||entry.checking)return;
        entry.checking=true;entry.waiting=false;
        checking++;announce();
        const signal=lifetime.signal;
        try{
            for(let attempt=0;attempt<4;attempt++){
                if(!navigator.onLine)break;
                if(attempt)await wait(signal,500*2**attempt);
                const body=new URLSearchParams({submissionId:id});
                const csrf=document.querySelector('input[type=hidden][name="_csrf"]');
                if(!csrf?.value)break;
                body.set(csrf.name,csrf.value);
                let response;
                try{
                    response=await fetch(labels.checkUrl,{method:'POST',body,headers:{Accept:'application/json'},
                        cache:'no-store',credentials:'same-origin',signal:AbortSignal.any([signal,AbortSignal.timeout(10000)])});
                }catch(error){if(signal.aborted)return;continue;}
                if(!response.ok || response.redirected)break;
                const result=await response.json();
                if(result.state==='PENDING')continue;
                if(result.state==='NOT_RECEIVED'){
                    remember(id,false);
                    unresolved.delete(owner);
                    report(owner,result.state);
                    return;
                }
                if(result.state==='CONFIRMED')entry.state='CONFIRMED';
                break;
            }
        }catch(error){
            // A missing or unreadable status is never evidence that the write failed.
        }finally{
            checking--;entry.checking=false;entry.waiting=!navigator.onLine;announce();
        }
        if(!signal.aborted)report(owner,entry.state,id);
    }
    function start(owner){
        const restored=[...unresolved.keys()].find(key=>key.restored);
        const previous=unresolved.get(owner) || unresolved.get(restored);
        if(previous){
            if(!previous.checking)report(unresolved.has(owner)?owner:restored,previous.state,previous.id);
            return null;
        }
        if(!navigator.onLine){report(owner,'OFFLINE');return null;}
        if(owner instanceof HTMLFormElement){
            unsent.delete(owner);
            owner.querySelector(':scope > .submission-outcome')?.remove();
        }
        const id=uuid();
        remember(id,true);
        writes++;
        const finish=track({id});
        return {
            id,
            acknowledge(){remember(id,false);},
            async lost(){
                unresolved.set(owner,{id,state:'UNCERTAIN'});
                await reconcile(owner,id);
            },
            end(){
                if(!unresolved.has(owner))remember(id,false);
                writes--;warningUntil=0;finish();
            }
        };
    }
    async function command(send,url,options){
        const target=new URL(url,location.href);
        const owner=options.method+' '+target.pathname;
        const failure=()=>Object.assign(new Error(labels.uncertain),{submissionReported:true});
        if(commands.has(owner))throw failure();
        const attempt=start(owner);
        if(!attempt)throw failure();
        commands.add(owner);
        try{
            const headers=new Headers(options.headers);
            headers.set('X-Submission-Id',attempt.id);
            const timeout=AbortSignal.timeout(90000);
            const signal=options.signal?AbortSignal.any([options.signal,timeout]):timeout;
            const response=await send(url,{...options,headers,signal});
            if(response.status===401 || response.status===403)return response;
            if(response.status>=500 || response.redirected || response.headers.get('X-Submission-Duplicate')){
                throw failure();
            }
            // Fetch resolves on headers. Keep the write protected through the last byte.
            if(response.ok)await response.clone().json();
            return response;
        }catch(error){
            await attempt.lost();
            throw failure();
        }finally{
            commands.delete(owner);
            attempt.end();
        }
    }
    function busy(navigating=false){
        if(!writes){
            if(navigating && (hasUnknownResult() || hasUnsentWork())){
                return !window.confirm((hasUnknownResult()?labels.uncertain+' ':'')+labels.leave);
            }
            return false;
        }
        warningUntil=performance.now()+2200;announce();
        return true;
    }
    window.WorkspaceNetwork={read,command,start,busy};
    for(const id of references){
        const owner={restored:true};
        unresolved.set(owner,{id,state:'UNCERTAIN'});
        void reconcile(owner,id);
    }
})();
