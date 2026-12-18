(function initializeStaffBoard(){
    'use strict';
    window.WorkspaceNavigation?.registerInitializer?.(initializeStaffBoard);
    const set=(el,value)=>{if(el && el.textContent!==value)el.textContent=value;};
    function node(tag,text,cls){
        const el=document.createElement(tag);
        if(cls)el.className=cls;
        if(text!=null)el.textContent=text;
        return el;
    }

    function mount(){
        const root=document.querySelector('[data-staff-board]');
        if(!root)return;
        const one=selector=>root.querySelector(selector);
        const all=selector=>[...root.querySelectorAll(selector)];
        const labels=Object.fromEntries([...one('[data-staff-labels]').content.children].map(el=>[el.dataset.key,el.textContent]));
        const {context,homeUrl}=root.dataset;
        const home=new URL(homeUrl,location.href);
        const header=root.closest('.shell-main').querySelector('.staff-board-header');
        const picker=header.querySelector('[data-staff-branch]');
        const button=picker?.closest('.neo-select')?.querySelector('.neo-select-button');
        const label=picker?.labels[0];
        if(button && label){
            button.prepend(node('span',label.textContent.trim(),'staff-branch-label'));
            label.hidden=true;
        }
        const lang=document.documentElement.lang?.startsWith('sw')?'sw-TZ':'en-GB';
        const formatter=new Intl.NumberFormat(lang,{maximumFractionDigits:2});
        const money=value=>value==null?'—':formatter.format(value);
        const date=(iso,options)=>new Date(iso+'T12:00:00Z').toLocaleDateString(lang,{timeZone:'UTC',...options});
        const updated=header.querySelector('[data-staff-updated]');
        const stamps=new Map();
        const links=one('[data-links]');
        const refusal=one('[data-refusal]');
        const list=one('[data-work-list]');
        let current,mode,work,rowsKey,linksKey;

        function renderWork(){
            for(const btn of all('[data-mode]'))btn.setAttribute('aria-pressed',String(btn.dataset.mode===mode));
            if(!work)return;
            for(const count of all('[data-count]')){
                const n=work[count.dataset.count].reduce((total,item)=>total+item.count,0);
                set(count,'('+money(n)+')');
            }
            const entries=work[mode];
            const key=JSON.stringify([mode,entries]);
            if(key===rowsKey)return;
            const fragment=document.createDocumentFragment();
            const focus=list.contains(document.activeElement)?document.activeElement.href:null;
            for(const item of entries){
                const row=node(item.href?'a':'div',null,'staff-row');
                if(item.href)row.href=context+item.href;
                const title=node('span',labels[(mode==='team'?'branch':'')+item.key]);
                if(item.group && entries.filter(i=>i.key===item.key).length>1)title.append(node('small',labels[item.group]));
                const age=item.days===null?'—':item.days===0?labels.today:item.days===1?labels.day:labels.days.replace('{n}',money(item.days));
                row.append(title,node('strong',money(item.count)),node('span',age));
                fragment.append(row);
            }
            if(!entries.length)fragment.append(node('p',labels.empty));
            list.replaceChildren(fragment);
            if(focus)[...list.querySelectorAll('a')].find(a=>a.href===focus)?.focus({preventScroll:true});
            one('.staff-row-heading').hidden=!entries.length;
            for(const h of all('[data-heading]'))h.hidden=h.dataset.heading!==mode;
            rowsKey=key;
        }
        for(const btn of all('[data-mode]'))btn.addEventListener('click',()=>{mode=btn.dataset.mode;renderWork();});

        function renderLinks(){
            const entries=current.all?work.branches:work.shortcuts;
            const key=JSON.stringify([current.all,entries]);
            if(key===linksKey)return;
            const body=one('[data-link-list]');
            const focus=body.contains(document.activeElement)?document.activeElement.href:null;
            const fragment=document.createDocumentFragment();
            for(const item of entries){
                const a=node('a',current.all?item.id:labels[item.key]);
                if(current.all){
                    const url=new URL(home);
                    if(item.id!==current.homeBranch)url.searchParams.set('branch',item.id);
                    a.href=url.href;
                    a.dataset.switchBranch='';
                    a.append(node('strong',money(item.count)));
                }else{
                    a.href=context+item.href;
                    a.dataset.shortcut=item.key;
                }
                fragment.append(a);
            }
            body.replaceChildren(fragment);
            one('[data-create]').hidden=current.all;
            one('[data-branches]').hidden=!current.all;
            links.hidden=!entries.length;
            if(focus)[...body.children].find(a=>a.href===focus)?.focus({preventScroll:true});
            linksKey=key;
        }
        function revokeFilter(){
            if(!picker)return;
            picker.disabled=true;
            picker.closest('.staff-board-branch').hidden=true;
        }
        function paintWork(data){
            work=data;
            if(!work.canFilter)revokeFilter();
            renderWork();
            renderLinks();
        }
        function paintPortfolio(data){
            one('[data-personal]').hidden=!data.personal;
            if(data.missing)return;
            const amounts={...data,total:data.outstanding,penaltiesDue:data.penalties};
            for(const field of all('[data-money]'))set(field,money(amounts[field.dataset.money]));
            one('[data-penalties]').hidden=Number(data.penalties)===0;
            set(one('[data-period]'),'1–'+date(data.today,{day:'numeric',month:'short'}));
        }
        function clearWork(){
            work=null;
            rowsKey=linksKey=null;
            list.replaceChildren();
            for(const count of all('[data-count]'))set(count,'');
            links.hidden=true;
            one('[data-link-list]').replaceChildren();
        }
        function source(section){
            const name=section.dataset.source;
            const status=section.querySelector('[data-region-status]');
            const region=section.querySelector('[data-region]');
            const indicators=[];
            let request,timer,loaded=false,blocked=false;
            const visible=()=>root.isConnected&&!document.hidden&&!section.hidden;
            function indicate(panel){
                const heading=panel.querySelector('.erp-panel-title:not([hidden])');
                if(!heading)return;
                const indicator=window.AppLoading.status(document.body.dataset.shellLoading,'small');
                indicator.classList.add('staff-refresh');
                heading.after(indicator);
                indicators.push(indicator);
            }
            function end(){
                window.AppLoading?.end(status);
                for(const indicator of indicators.splice(0))indicator.remove();
                section.removeAttribute('aria-busy');
                if(name==='work')links.removeAttribute('aria-busy');
            }
            function stop(){
                clearTimeout(timer);
                request?.abort();
                request=null;
                end();
            }
            function reset(){
                stop();
                loaded=blocked=false;
                region.hidden=status.hidden=true;
                set(status,'');
                if(name==='portfolio'){
                    one('[data-personal]').hidden=true;
                    section.hidden=!current.portfolio;
                }
            }
            async function refresh(){
                if(request||blocked||!visible())return;
                clearTimeout(timer);
                const controller=new AbortController();
                request=controller;
                const active=()=>request===controller && visible();
                section.setAttribute('aria-busy','true');
                if(name==='work' && !links.hidden){
                    links.setAttribute('aria-busy','true');
                    indicate(links);
                }
                if(loaded){
                    indicate(section);
                }else{
                    status.hidden=false;
                    status.setAttribute('role','status');
                    set(status,'');
                    window.AppLoading?.begin(status,{table:false,size:'small'});
                }
                try{
                    const response=await fetch(context+'/api/dashboard/staff/'+name+current.query,{
                        workspaceRead:true,credentials:'same-origin',cache:'no-store',
                        signal:controller.signal,headers:{Accept:'application/json'}
                    });
                    if(!active())return;
                    if(response.status===403||response.status===401||response.redirected){
                        blocked=true;
                        end();
                        region.hidden=status.hidden=true;
                        if(name==='work'){
                            clearWork();
                            revokeFilter();
                        }
                        const denial=window.WorkspaceNavigation?.denial?.(response);
                        if(refusal.hidden){
                            refusal.hidden=false;
                            if(denial)window.WorkspaceNavigation.renderDenial(refusal,denial);
                            else set(refusal,labels.denied);
                        }
                        if(name==='work'||response.status===401||response.redirected){
                            for(const feed of feeds)feed.block();
                            clearWork();
                            set(updated,'');
                        }
                        return;
                    }
                    if(!response.ok)throw new Error();
                    const data=await response.json();
                    if(!active())return;
                    end();
                    if(name==='work')paintWork(data);
                    else paintPortfolio(data);
                    region.hidden=!!data.missing;
                    status.hidden=!data.missing;
                    set(status,data.missing?labels.missing+' ('+data.missing+')':'');
                    status.setAttribute('role','status');
                    stamps.set(name,data.updated);
                    const stamp=[...stamps.values()].sort()[0];
                    set(updated,labels.updated+' '+date(stamp.slice(0,10),{day:'numeric',month:'short',year:'numeric'})+' · '+stamp.slice(11,16)+' EAT');
                    loaded=true;
                }catch(error){
                    if(!active())return;
                    end();
                    status.hidden=false;
                    status.setAttribute('role','alert');
                    set(status,loaded?labels.stale:labels.failed);
                }finally{
                    if(request===controller){
                        request=null;
                        end();
                        if(!blocked&&visible())timer=setTimeout(refresh,5000);
                    }
                }
            }
            return {refresh,reset,stop,block(){stop();blocked=true;region.hidden=status.hidden=true;}};
        }
        const feeds=all('[data-source]').map(source);
        const refresh=()=>feeds.forEach(feed=>feed.refresh());
        const stop=()=>feeds.forEach(feed=>feed.stop());
        const options=new Map([...(picker?.options||[])].map(o=>{
            const url=new URL(o.value,home);
            url.search=url.searchParams.toString();
            return [url.href,o];
        }));
        const homeBranch=options.get(home.href)?.textContent??header.querySelector('.staff-board-branch strong')?.textContent;
        let initial=true,syncing=false;
        function switchTo(url,push=false){
            if(!root.isConnected||url.pathname!==home.pathname||url.origin!==home.origin)return;
            const aggregate=url.searchParams.get('all')==='true';
            const branch=url.searchParams.get('branch');
            const target=new URL(home);
            if(aggregate)target.searchParams.set('all','true');
            else if(branch!==null && branch!==homeBranch)target.searchParams.set('branch',branch);
            if(push && current?.query===target.search)return;
            if(picker && !picker.disabled){
                const option=options.get(target.href);
                if(!option){window.WorkspaceNavigation?.navigate(url.href,{force:true});return;}
                if(!option.selected){
                    option.selected=true;
                    syncing=true;
                    try{picker.dispatchEvent(new Event('change'));}finally{syncing=false;}
                }
                button?.setAttribute('aria-label',label.textContent.trim()+' '+option.textContent.trim());
            }
            if(push)history.pushState(null,'',target.href);
            const readOnly=!!target.search;
            current={query:target.search,all:aggregate,homeBranch,
                portfolio:(aggregate?root.dataset.institutionPortfolio:root.dataset.branchPortfolio)==='true'};
            mode=readOnly?'team':'mine';
            one('[data-institution-note]').hidden=!aggregate||current.portfolio;
            one('.staff-read-only').hidden=!readOnly;
            one('.staff-switch').hidden=readOnly;
            refusal.hidden=true;
            refusal.replaceChildren();
            stamps.clear();
            set(updated,'');
            if(!initial || readOnly)clearWork();
            initial=false;
            renderWork();
            feeds.forEach(feed=>feed.reset());
            refresh();
        }
        picker?.addEventListener('change',()=>{
            if(!syncing&&!picker.disabled)switchTo(new URL(picker.value,home),true);
        });
        root.addEventListener('click',event=>{
            const a=event.target.closest('a[data-switch-branch]');
            if(!a||event.button!==0||event.ctrlKey||event.metaKey||event.shiftKey||event.altKey)return;
            event.preventDefault();
            switchTo(new URL(a.href),true);
            button?.focus();
        });
        window.addEventListener('popstate',()=>switchTo(new URL(location.href)));
        document.addEventListener('visibilitychange',()=>document.hidden?stop():refresh());
        window.addEventListener('pagehide',stop);
        window.addEventListener('pageshow',e=>{if(e.persisted)switchTo(new URL(location.href));});
        new MutationObserver((_,observer)=>{
            if(!root.isConnected){stop();observer.disconnect();}
        }).observe(root.parentElement,{childList:true});
        switchTo(new URL(location.href));
    }
    if(window.WorkspaceNavigation?.onReady)window.WorkspaceNavigation.onReady(mount);
    else if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',mount,{once:true});
    else mount();
})();
