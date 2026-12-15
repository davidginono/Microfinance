/* Read-only details for the selected resource. */
(function mountSplitView() {
    'use strict';
    window.WorkspaceNavigation?.registerInitializer?.(mountSplitView);
    const el = (tag, cls, text) => { const n=document.createElement(tag); n.className=cls || ''; if(text)n.textContent=text; return n; };
    function showGroups(content, groups, id, label) {
        if (groups.size < 2) {
            content.replaceChildren(...groups.values());
            return;
        }
        const tabs=el('div','console-detail-tabs resource-split-tabs'), buttons=[];
        tabs.setAttribute('role','tablist'); tabs.setAttribute('aria-label',label);
        const panels=[...groups.values()];
        const activate=index=>{
            buttons.forEach((button,i)=>{
                button.tabIndex=i===index?0:-1;
                button.setAttribute('aria-selected',String(i===index));
                panels[i].hidden=i!==index;
            });
        };
        groups.forEach((list,name)=>{
            const index=buttons.length, button=el('button','',name);
            const panel=el('div');
            panel.setAttribute('role','tabpanel');panel.tabIndex=0;panel.append(list);panels[index]=panel;
            button.type='button'; button.id=id+'-tab-'+index; panel.id=id+'-facts-'+index;
            button.setAttribute('role','tab'); button.setAttribute('aria-controls',panel.id);
            panel.setAttribute('aria-labelledby',button.id);
            button.addEventListener('click',()=>activate(index));
            button.addEventListener('keydown',event=>{
                const n=buttons.length;
                const next={ArrowLeft:(index+n-1)%n,ArrowRight:(index+1)%n,Home:0,End:n-1}[event.key];
                if (next===undefined) return;
                event.preventDefault();activate(next);buttons[next].focus();
            });
            buttons.push(button); tabs.append(button);
        });
        content.replaceChildren(tabs,...panels); activate(0);
    }
    window.ResourceSplitView = {init(region, {headers, originalCells, selectable, labels:l, workspace, signal}) {
        if ((!workspace && !region.hasAttribute('data-resource-split')) || !selectable || region.dataset.splitReady) return;
        region.dataset.splitReady='true';
        const table=region.querySelector('table'), scroller=table.closest('.erp-table-scroll');
        const layout=el('div','resource-split-layout'); scroller.before(layout); layout.append(scroller);
        const panel=el('section','resource-split-panel'); panel.hidden=true; layout.append(panel);
        const id='resource-split-'+region.dataset.resourceTable; panel.id=id;
        const button=(label, symbol) => { const n=el('button','resource-table-icon',symbol); n.type='button'; n.title=label; n.setAttribute('aria-label',label); return n; };
        const show=button(l.showDetails,'');
        show.innerHTML='<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true"><rect x="3" y="3" width="18" height="18" rx="1"/><path d="M3 15h18"/></svg>';
        show.setAttribute('aria-controls',id); show.setAttribute('aria-expanded','false');
        const path=workspace && region.closest('.shell-main')?.querySelector(':scope > .erp-page-path');
        show.classList.add('resource-split-toggle');
        if (path) path.append(show);
        else region.querySelector('.resource-table-utilities').prepend(show);
        const resize=el('div','resource-split-resize'); resize.tabIndex=0; resize.setAttribute('role','separator'); resize.setAttribute('aria-label',l.resize); resize.setAttribute('aria-controls',id);
        const top=el('div','resource-split-header'), title=el('h2'); title.id=id+'-title'; panel.setAttribute('aria-labelledby',title.id);
        const commands=el('div','resource-split-commands'), gear=button(l.panelPosition,''), close=button(l.close,'');
        gear.append(region.querySelector('.resource-table-preferences-button svg').cloneNode(true));
        close.innerHTML='<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><path d="m4 8 8 8 8-8"/></svg>';
        const positions=el('div','resource-split-positions'); positions.hidden=true;
        const positionLabel=el('label','sr-only',l.panelPosition), position=el('select'); position.id=id+'-position'; positionLabel.htmlFor=position.id;
        [['bottom',l.bottom],['side',l.side]].forEach(([value,label])=>{const option=el('option','',label);option.value=value;position.append(option);}); positions.append(positionLabel,position);
        commands.append(gear,positions,close); top.append(title,commands);
        const content=el('div','resource-split-content'); content.setAttribute('aria-live','polite'); panel.append(resize,top,content);
        const key='resource-split:v1:'+region.dataset.resourceTable;
        let state={position:'bottom',size:320};
        const wide=window.matchMedia?.('(min-width:1100px)');
        const side=()=>state.position==='side' && wide?.matches;
        const main=region.closest('.shell-main');
        const bottomTotal=()=>{
            if (!workspace) return Math.max(160,Math.min(window.innerHeight*.38,360))+320;
            const bottom=main?.getBoundingClientRect().bottom || window.innerHeight;
            return Math.max(390,Math.floor(Math.min(bottom,window.innerHeight)-layout.getBoundingClientRect().top-(main?.scrollTop || 0)-12));
        };
        const limits=(total)=>side()
            ? {min:280,max:Math.max(280,Math.min(640,(layout.clientWidth || window.innerWidth)-240))}
            : {min:workspace?160:200,max:Math.min(workspace?Infinity:640,total-96)};
        let hasPreference=false;
        try {
            const saved=JSON.parse(localStorage.getItem(key));
            if(saved && ['bottom','side'].includes(saved.position) && Number.isFinite(saved.size)) {
                state={position:saved.position,size:saved.size};
                hasPreference=true;
            }
        } catch { /* Optional display storage. */ }
        let chosenSize=state.size;
        // Leave room to drag in both directions even below tall filters or summary tiles.
        const preferredSize=total=>workspace && !side() && !hasPreference ? Math.round(total*.5) : chosenSize;
        const save=()=>{hasPreference=true;chosenSize=state.size;try{localStorage.setItem(key,JSON.stringify(state));}catch{/* Optional. */}};
        const apply=(total=bottomTotal())=>{
            const {min,max}=limits(total);
            state.size=Math.min(max,Math.max(min,state.size));
            layout.classList.toggle('resource-split-side',state.position==='side'); position.value=state.position;
            layout.style.setProperty('--split-size',state.size+'px');
            // Move the divider by exchanging space with the table, keeping the total height stable.
            if (workspace) {
                layout.style.setProperty('--split-total',total+'px');
            } else if (!panel.hidden && !side()) scroller.style.height=(total-state.size)+'px';
            else scroller.style.removeProperty('height');
            resize.setAttribute('aria-orientation',side()?'vertical':'horizontal');
            resize.setAttribute('aria-valuemin',String(min));resize.setAttribute('aria-valuemax',String(max));resize.setAttribute('aria-valuenow',String(state.size));
        };
        const selected=()=>{
            const checked=[...table.querySelectorAll('tbody tr:not([hidden]):not(.hidden) > td:first-child input[type=checkbox]:checked')];
            return checked.length===1 ? checked[0].closest('tr') : null;
        };
        const remote=region.hasAttribute('data-split-remote');
        let requestedRow, request;
        const clearRequest=()=>{request?.abort();request=null;requestedRow=null;};
        const loadDetails=async row=>{
            clearRequest();
            requestedRow=row;
            const pending=new AbortController();
            request=pending;
            const spinner=el('span','app-loading-spinner');
            spinner.setAttribute('aria-hidden','true');
            content.replaceChildren(spinner);
            content.setAttribute('aria-busy','true');
            try {
                const signal=AbortSignal.any([pending.signal,AbortSignal.timeout(20000)]);
                const response=await fetch(row.dataset.splitUrl,{workspaceRead:true,signal,headers:{Accept:'text/html'}});
                if(request!==pending || !region.isConnected)return;
                const denial=window.WorkspaceNavigation?.denial?.(response);
                if(denial){
                    const notice=el('p','console-message');
                    window.WorkspaceNavigation.renderDenial(notice,denial);
                    content.replaceChildren(notice);
                    return;
                }
                if(!response.ok || response.redirected)throw new Error('Details unavailable');
                const page=new DOMParser().parseFromString(await response.text(),'text/html');
                const details=page.querySelector('[data-split-content]');
                if(!details)throw new Error('Details unavailable');
                if(request!==pending || !region.isConnected)return;
                const identity=details.querySelector('[data-split-identity]');
                if(identity){title.textContent=identity.textContent.trim();identity.remove();}
                const preview=document.importNode(details,true);
                if (preview.hasAttribute('data-split-sections')) {
                    const sections=[...preview.children];
                    const labels=sections.map(section=>section.querySelector(':scope > h3')?.textContent.trim());
                    // Never drop an evidence section if labels are missing or coincide.
                    if (sections.length>1 && labels.every(Boolean) && new Set(labels).size===labels.length) {
                        const groups=new Map();
                        sections.forEach((section,index)=>{
                            section.querySelector(':scope > h3').remove();
                            groups.set(labels[index],section);
                        });
                        showGroups(preview,groups,id,l.details);
                    }
                }
                content.replaceChildren(preview);
                window.ConsoleResourceDetails?.init(content);
            } catch {
                if(request!==pending || pending.signal.aborted || !region.isConnected)return;
                const retry=el('button','app-btn btn-neutral',l.refresh);
                retry.type='button';
                retry.addEventListener('click',()=>void loadDetails(row));
                const error=el('p','',region.dataset.splitError || l.loadError);
                error.setAttribute('role','alert');
                content.replaceChildren(error,retry);
            } finally {
                if(request===pending)content.removeAttribute('aria-busy');
            }
        };
        const render=()=>{
            const row=selected();
            if(remote && row===requestedRow)return;
            content.replaceChildren(); content.scrollTop=0; title.textContent=l.details;
            if(!row){clearRequest();content.removeAttribute('aria-busy');title.textContent=l.selectRecord;return;}
            if(remote){void loadDetails(row);return;}
            const cells=originalCells(row);
            const groups=new Map();
            let identifier;
            headers.forEach((header,index)=>{
                if(index===0 || !cells[index])return;
                const name=header.dataset.splitGroup || l.details;
                if(!groups.has(name)) groups.set(name,el('dl','resource-split-values'));
                const group=el('div'), term=el('dt','',header.textContent.trim()), value=el('dd');
                // Commands and controls never move or duplicate into the preview.
                const copy=cells[index].cloneNode(true);
                copy.querySelectorAll('button,form,input,select,textarea,script,style,template,[hidden],.hidden,.sr-only,.app-btn,[data-table-command]').forEach(n=>n.remove());
                copy.querySelectorAll('[id]').forEach(n=>n.removeAttribute('id'));
                const text=copy.textContent.trim();
                if (copy.querySelector('a.resource-table-id-link,[data-resource-status]')) value.append(...copy.childNodes);
                else value.textContent=text || '—';
                group.append(term,value);groups.get(name).append(group);
                if (header.hasAttribute('data-table-identifier') && text) identifier=group;
            });
            if(workspace){
                const first=identifier || groups.get(l.details)?.firstElementChild;
                const identity=first?.querySelector('dd')?.textContent.trim();
                const label=first?.querySelector('dt')?.textContent.trim();
                if(identity && identity!=='—' && identity.length<=90)title.textContent=label ? label+' – '+identity : identity;
            }
            showGroups(content,groups,id,l.details);
            window.ConsoleResourceDetails?.init(content);
        };
        const open=()=>{panel.hidden=false;layout.classList.add('resource-split-open');show.setAttribute('aria-expanded','true');render();const total=bottomTotal();state.size=preferredSize(total);apply(total);};
        const collapse=(focus=false)=>{
            panel.hidden=true;layout.classList.remove('resource-split-open');show.setAttribute('aria-expanded','false');
            clearRequest();content.replaceChildren();content.removeAttribute('aria-busy');
            positions.hidden=true;gear.setAttribute('aria-expanded','false');
            apply();if(focus)show.focus();
        };
        const sync=()=>{
            if(remote)show.disabled=!selected();
            if(workspace){
                const count=region.querySelector('.app-table-titlebar .app-table-count');
                const n=table.querySelectorAll('tbody tr:not([hidden]):not(.hidden) > td:first-child input[type=checkbox]:checked').length;
                if (count) {
                    const total=count.textContent.replace(/^\((?:\d+\/)?([^/()]+)\)$/,'$1');
                    if (total!==count.textContent) {
                        const value='('+(n?n+'/':'')+total+')';
                        if(count.textContent!==value)count.textContent=value;
                    }
                }
            }
            if(!panel.hidden)render();
        };
        region.addEventListener('resource-split:refresh',sync);
        show.addEventListener('click',()=>{
            if(!panel.hidden){collapse(true);return;}
            open();close.focus({preventScroll:true});
            if(workspace && panel.getBoundingClientRect().bottom>window.innerHeight) panel.scrollIntoView?.({block:'nearest'});
        });
        close.addEventListener('click',()=>collapse(true));
        gear.setAttribute('aria-expanded','false'); gear.addEventListener('click',()=>{positions.hidden=!positions.hidden;gear.setAttribute('aria-expanded',String(!positions.hidden));if(!positions.hidden)position.focus();});
        position.addEventListener('change',()=>{state.position=position.value;apply();save();gear.click();gear.focus();});
        resize.addEventListener('keydown',event=>{
            if(![...(side()?['ArrowLeft','ArrowRight']:['ArrowUp','ArrowDown']),'Home','End'].includes(event.key))return;
            const {min,max}=limits(bottomTotal());
            event.preventDefault();state.size=event.key==='Home'?min:event.key==='End'?max:state.size+(['ArrowUp','ArrowLeft'].includes(event.key)?20:-20);apply();save();
        });
        let dragging=false;
        resize.addEventListener('pointerdown',event=>{
            if(event.button!==0 || event.isPrimary===false || dragging)return;
            event.preventDefault();resize.focus({preventScroll:true});resize.setPointerCapture?.(event.pointerId);
            dragging=true;layout.classList.add('resource-split-dragging');
            const horizontal=side(), pointerId=event.pointerId;
            const start=horizontal?event.clientX:event.clientY, size=state.size;
            const move=e=>{if(e.pointerId!==pointerId)return;state.size=size+start-(horizontal?e.clientX:e.clientY);apply();};
            const end=e=>{
                if(e.pointerId!==pointerId)return;
                window.removeEventListener('pointermove',move);window.removeEventListener('pointerup',end);window.removeEventListener('pointercancel',end);resize.removeEventListener('lostpointercapture',end);
                dragging=false;layout.classList.remove('resource-split-dragging');
                if(resize.hasPointerCapture?.(pointerId))resize.releasePointerCapture(pointerId);
                save();
            };
            window.addEventListener('pointermove',move);window.addEventListener('pointerup',end);window.addEventListener('pointercancel',end);resize.addEventListener('lostpointercapture',end);
        });
        table.addEventListener('click',()=>queueMicrotask(sync));table.addEventListener('change',()=>queueMicrotask(sync));
        region.addEventListener('resource-table:reset',()=>{if(remote)collapse();queueMicrotask(sync);});
        const fit=()=>{if(!dragging){const total=bottomTotal();state.size=preferredSize(total);apply(total);}};
        wide?.addEventListener('change',fit,{signal});
        window.addEventListener('resize',fit,{signal});
        window.addEventListener('pageshow',event=>{if(event.persisted && region.isConnected)collapse();},{signal});
        if(remote)window.addEventListener('pagehide',()=>collapse(),{signal});
        const observer=workspace && window.ResizeObserver ? new ResizeObserver(fit) : null;
        if(observer) {
            for(const node of [main,path,region.querySelector('.resource-table-tools'),region.querySelector('.app-table-titlebar'),main?.querySelector('[data-workspace-flashbar]')]) if(node)observer.observe(node);
        }
        signal?.addEventListener('abort',()=>{observer?.disconnect();clearRequest();show.remove();});
        // Every page starts with the full list. Only Show details opens the preview.
        apply();sync();
    }};
})();
