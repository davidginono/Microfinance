/* Pending requests stay inside their data region; native navigation keeps its shell feedback. */
(() => {
    'use strict';
    const pending = new Map();
    const actions = new Map();
    const status = (label, animate=false, size='medium', tag='div') => {
        const element=document.createElement(tag);element.className='app-loading-status';
        element.dataset.loadingSize=size;
        element.setAttribute('role','status');element.setAttribute('aria-label',label || document.body.dataset.shellLoading);
        if(animate){const spinner=document.createElement('span');spinner.className='app-loading-spinner';spinner.dataset.loadingSize=size;spinner.setAttribute('aria-hidden','true');element.append(spinner);}
        else element.textContent=label || document.body.dataset.shellLoading;
        return element;
    };
    function loadingRows(region,columns,label) {
        const options=window.ResourceTable?.loadingOptions?.(region) || {totalRows:'auto',maxAutoRows:25};
        const grid=document.createElement('div');
        grid.className='resource-table-skeleton';
        grid.setAttribute('role','status');
        grid.setAttribute('aria-label',label || document.body.dataset.shellLoading);
        grid.style.gridTemplateColumns=columns.map(th=>Math.max(1,th.getBoundingClientRect().width)+'fr').join(' ');
        const min=Math.max(1,Math.trunc(options.minAutoRows) || 1);
        const max=Math.max(min,Math.trunc(options.maxAutoRows) || 50);
        const scroller=columns[0].closest('.erp-table-scroll');
        const available=Math.min(scroller?.clientHeight || 160,window.innerHeight) -
            (columns[0].closest('thead')?.offsetHeight || 0);
        const count=options.totalRows==='auto' ? Math.max(min,Math.min(max,Math.floor(available/28)))
            : Math.max(1,Math.trunc(options.totalRows) || 3);
        for (let r=0;r<count;r++) for (const [c,header] of columns.entries()) {
            const cell=document.createElement('span');
            cell.setAttribute('aria-hidden','true');
            const column=window.ResourceTable?.columnFor?.(header);
            const content=options.renderCell?.({...column,rowIndex:r,columnIndex:c,header:column?.header || header});
            if (content===null) cell.classList.add('resource-table-skeleton-empty');
            else if (content!==undefined) cell.append(content);
            grid.append(cell);
        }
        return grid;
    }
    function begin(region, options={}) {
        if(!region || !region.isConnected || pending.has(region))return;
        const table=options.table===false ? null : region.matches('table') ? region : region.querySelector('table');
        if(!table && !region.hasAttribute('data-ui-loading-region'))return;
        region.querySelector(':scope > [data-ui-loading-error]')?.remove();
        const state={loader:null,placeholders:[],busy:region.getAttribute('aria-busy'),content:null};pending.set(region,state);
        if(table) {
            const body=table.tBodies[0] || table.createTBody(),row=document.createElement('tr'),cell=document.createElement('td');
            row.className='app-loading-row';row.dataset.uiLoadingIndicator='true';
            const columns=[...(table.tHead?.rows[table.tHead.rows.length-1]?.cells || [])].filter(heading=>!heading.hidden);
            cell.colSpan=columns.reduce((count,heading)=>count+heading.colSpan,0) || 1;
            const height=body.getBoundingClientRect().height, scroller=table.closest('.erp-table-scroll');
            cell.style.height=Math.max(96,Math.min(height,scroller?.clientHeight ? scroller.clientHeight-(table.tHead?.getBoundingClientRect().height || 0) : height))+'px';
            const owner=table.closest('[data-resource-table]') || region;
            const label=options.label || owner.dataset.tableLoadingText;
            cell.append(owner.dataset.tableSkeleton==='true' && columns.length
                ? loadingRows(owner,columns,label) : status(label,true,options.size));
            row.append(cell);
            [...body.rows].filter(item=>!item.hidden).forEach(item=>{item.hidden=true;state.placeholders.push(item);});
            body.prepend(row);state.loader=row;
        } else {
            if(options.replace){
                state.content=document.createElement('span');state.content.hidden=true;
                state.content.append(...region.childNodes);region.append(state.content);
            }
            state.loader=status(options.label,true,options.size);
            state.loader.dataset.uiLoadingIndicator='true';
            const heading=region.querySelector(':scope > h2,:scope > h3');
            if(heading)heading.after(state.loader);else region.prepend(state.loader);
        }
        region.classList.add('is-loading');region.setAttribute('aria-busy','true');
    }
    function end(region) {
        const state=pending.get(region);if(!state)return;
        pending.delete(region);state.loader.remove();state.placeholders.forEach(row=>{if(row.isConnected)row.hidden=false;});
        if(state.content?.isConnected)state.content.replaceWith(...state.content.childNodes);
        region.classList.remove('is-loading');
        if(state.busy===null)region.removeAttribute('aria-busy');else region.setAttribute('aria-busy',state.busy==='true'?'false':state.busy);
    }
    function action(control,{label:statusLabel}={}){
        if(!control?.isConnected)return ()=>{};
        actions.get(control)?.();
        const loader=status(statusLabel,true,'small','span'),busy=control.getAttribute('aria-busy');
        loader.classList.add('app-action-loading');loader.dataset.uiActionLoading='true';
        let label;
        if(control.matches('button,a,[role="button"]')){
            label=document.createElement('span');label.className='app-action-label';label.append(...control.childNodes);
            control.append(label,loader);control.classList.add('is-action-loading');
        }else control.after(loader);
        control.setAttribute('aria-busy','true');
        const finish=()=>{if(actions.get(control)!==finish)return;actions.delete(control);loader.remove();
            if(label?.parentElement===control)label.replaceWith(...label.childNodes);
            control.classList.remove('is-action-loading');
            if(busy===null)control.removeAttribute('aria-busy');else control.setAttribute('aria-busy',busy==='true'?'false':busy);};
        actions.set(control,finish);return finish;
    }
    function clear() {for(const region of [...pending.keys()])end(region);for(const finish of [...actions.values()])finish();}
    function fail(region,{label,retry}) {
        if(!region?.isConnected)return;end(region);
        region.querySelector(':scope > [data-ui-loading-error]')?.remove();
        const error=document.createElement('div');error.className='app-loading-error';error.dataset.uiLoadingError='true';error.setAttribute('role','alert');
        const message=document.createElement('span');message.textContent=label;error.append(message);
        if(retry){const button=document.createElement('button');button.type='button';button.className='app-btn btn-neutral';button.textContent=document.body.dataset.navigationRetry;button.addEventListener('click',retry);error.append(button);}
        const heading=region.querySelector(':scope > h2,:scope > h3');if(heading)heading.after(error);else region.prepend(error);
        return error;
    }
    window.AppLoading={begin,end,status,clear,fail,action};
    const sync=region=>{if(region.getAttribute('aria-busy')==='true')begin(region,{table:region.matches('.erp-table-wrap')});else end(region);};
    function init() {
        document.querySelectorAll('[data-ui-loading-region], .erp-table-wrap[aria-busy="true"]').forEach(sync);
        const observer=new MutationObserver(records=>{
            for(const record of records) {
                if(record.type==='attributes' && record.target.matches('[data-ui-loading-region], .erp-table-wrap'))sync(record.target);
                if(record.type==='childList')for(const added of record.addedNodes)if(added.nodeType===1){
                    if(added.matches('[data-ui-loading-region], .erp-table-wrap[aria-busy="true"]'))sync(added);
                    added.querySelectorAll('[data-ui-loading-region], .erp-table-wrap[aria-busy="true"]').forEach(sync);
                }
            }
            for(const region of [...pending.keys()])if(!region.isConnected){pending.delete(region);}
        });
        observer.observe(document.body,{subtree:true,childList:true,attributes:true,attributeFilter:['aria-busy']});
    }
    if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',init,{once:true});else init();
    window.addEventListener('pageshow',event=>{if(event.persisted)clear();});
    window.addEventListener('pagehide',clear);
})();
