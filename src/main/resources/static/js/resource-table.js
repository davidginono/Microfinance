/* Shared JSP resource tables. Server-owned queries, paging and commands stay authoritative. */
(function mountResourceTables() {
    'use strict';
    window.WorkspaceNavigation?.registerInitializer?.(mountResourceTables);
    const onReady = window.WorkspaceNavigation?.onReady || (callback => window.addEventListener("load", callback, {once:true}));

    const labels = () => document.getElementById('resource-table-labels')?.dataset || {};
    const lifetimes = new Map();
    const localSorts = new Map();
    const summaryCounts = new Map();
    const node = (tag, className, text) => {
        const element = document.createElement(tag);
        if (className) element.className = className;
        if (text) element.textContent = text;
        return element;
    };
    // One clock per mounted table. Only a successful response advances its data timestamp.
    function mountRefresh(region,control,l,signal) {
        if (!l.lastUpdated || control.closest('.resource-table-refresh')) return;
        const group=node('span','resource-table-refresh');
        const caption=node('span','resource-table-updated');
        const time=node('time');
        caption.append(node('span','',l.lastUpdated),time);
        control.before(group);
        group.append(caption,control);
        const locale=document.documentElement.lang || undefined;
        const relative=new Intl.RelativeTimeFormat(locale,{numeric:'always'});
        const absolute=new Intl.DateTimeFormat(locale,{dateStyle:'medium',timeStyle:'medium'});
        let stamp,timer;
        function render() {
            clearTimeout(timer);
            if (!time.isConnected || signal?.aborted || stamp===undefined) return;
            const elapsed=Math.max(0,Date.now()-stamp), minutes=Math.floor(elapsed/60000);
            time.textContent=minutes===0 ? l.justUpdated :
                minutes<60 ? relative.format(-minutes,'minute') :
                minutes<1440 ? relative.format(-Math.floor(minutes/60),'hour') :
                relative.format(-Math.floor(minutes/1440),'day');
            timer=setTimeout(render,60000-elapsed%60000);
        }
        function updated(event) {
            if (event && event.target!==region) return;
            stamp=Date.now();
            caption.hidden=false;
            time.dateTime=new Date(stamp).toISOString();
            time.title=absolute.format(stamp);
            render();
        }
        if (region.hasAttribute('data-table-await-load')) caption.hidden=true;
        else updated();
        region.addEventListener('resource-table:updated',updated,{signal});
        signal?.addEventListener('abort',()=>clearTimeout(timer));
    }

    const scrollRegions=new WeakMap();
    function watchScroll(scroller) {
        if (!scroller || scrollRegions.has(scroller)) return;
        const update=()=>{
            const left=Math.abs(scroller.scrollLeft);
            const down=scroller.scrollTop>0, more=left+scroller.clientWidth<scroller.scrollWidth-1;
            scroller.classList.toggle('table-scrolled-down',down);
            scroller.classList.toggle('table-scrolled-right',left>0);
            scroller.classList.toggle('table-more-right',more);
        };
        scrollRegions.set(scroller,update);
        scroller.addEventListener('scroll',update,{passive:true});
        update();
    }
    // Runtime options belong to a single mounted region, never to a shared storage key.
    const optionsByRegion = new WeakMap();
    const configure = (region, options) => {
        if (lifetimes.has(region)) throw new Error('Configure the table before initialization');
        optionsByRegion.set(region,options);
    };
    const tableLabels = table => optionsByRegion.get(table.closest('[data-resource-table]'))?.labels || labels();
    function configureView(region,table,head,lifetime) {
        const options=optionsByRegion.get(region) || {};
        optionsByRegion.set(region,options);
        const strings=options.i18nStrings || {};
        const l=options.labels={...labels(),...strings,...options.ariaLabels};
        for (const [name,alias] of Object.entries({sortDropdownSortAscending:'sortAscending',sortDropdownSortDescending:'sortDescending',
            sortDropdownAddToSortAscending:'addAscending',sortDropdownAddToSortDescending:'addDescending',
            sortDropdownRemoveFromSort:'removeSort',sortMenuTriggerLabel:'sortOptions'})) {
            if (l[name]) l[alias]=l[name];
        }
        const d=region.dataset;
        const variant=options.variant || d.tableVariant || (region.hasAttribute('data-table-workspace')?'full-page':'container');
        if (['full-page','container','embedded','borderless','stacked'].includes(variant)) d.tableVariant=variant;
        if (d.tableVariant==='full-page') d.tableWorkspace='';
        const align=options.cellVerticalAlign || d.tableCellVerticalAlign;
        if (['top','middle','bottom'].includes(align)) d.tableCellVerticalAlign=align;
        const offset=Number(options.stickyHeaderVerticalOffset ?? d.tableStickyHeaderOffset);
        if (Number.isFinite(offset) && offset>=0) table.style.setProperty('--resource-header-offset',offset+'px');
        if (options.enableKeyboardNavigation===false) table.dataset.tableKeyboard='false';
        if (options.loadingText || l.loading) d.tableLoadingText=options.loadingText || d.tableLoadingText || l.loading;
        const classes=options.styleClassNames || {};
        const applied=new WeakMap();
        const style=(element,name,args)=>{
            const slot=classes[name];
            if (!element || !slot) return;
            const tokens=typeof slot==='function' ? slot(args) : slot.root || slot;
            const previous=applied.get(element);
            if (previous) element.classList.remove(...previous);
            if (typeof tokens!=='string' || !tokens.trim()) return;
            const names=tokens.trim().split(/\s+/);
            element.classList.add(...names);
            if (typeof slot==='function') applied.set(element,names);
        };
        lifetime.style=style;
        style(region,'root');style(table,'table');style(head,'headerRow');
        const props=options.columnDefinitions || [];
        const groups=new Map((options.groupDefinitions || []).map(group=>[group.id,group]));
        const groupPaths=new Map();
        const visit=(items,path=[])=>{
            for (const item of items || []) {
                if (item.type==='group') {
                    const group=groups.get(item.id);
                    if (group) visit(item.children,[...path,group]);
                } else groupPaths.set(item.id,path);
            }
        };
        visit(options.columnDisplay);
        const columns=[...head.cells].map((header,index)=>{
            const id=header.dataset.columnId || header.dataset.tableOrder || header.dataset.tableSortKey || header.dataset.tableSortAsc || 'column-'+index;
            const def=props.find(column=>column.id===id) || {};
            if (def.header && !header.children.length) header.textContent=def.header;
            if (typeof def.ariaLabel==='string') header.setAttribute('aria-label',def.ariaLabel);
            if (def.minWidth>0) header.dataset.tableMinWidth=String(def.minWidth);
            if (def.maxWidth>0) header.dataset.tableMaxWidth=String(def.maxWidth);
            if (def.width>0) header.style.width=Number(def.width)+'px';
            else if (typeof def.width==='string' && /^\d+(px|%)$/.test(def.width)) header.style.width=def.width;
            if (def.isRowHeader) header.dataset.tableIdentifier='';
            if (def.sortingDisabled) header.dataset.tableSortDisabled='';
            const path=groupPaths.get(id);
            if (path?.length) {
                header.dataset.tableGroup=path.map(group=>group.header).join(' / ');
                headerGroups.set(header,path);
            }
            columnByHeader.set(header,{...def,id});
            return {id,header,index,def};
        });
        const trackBy=row=>{
            if (typeof options.trackBy==='function') return options.trackBy(row);
            const key=options.trackBy || d.tableTrackBy;
            if (key && row.dataset[key]) return row.dataset[key];
            const input=row.querySelector('td:first-child input[type=checkbox][value]');
            return row.dataset.tableItemId || row.dataset.id || row.dataset.item || row.dataset.loan ||
                input?.value || row.querySelector('a.resource-table-id-link[href]')?.getAttribute('href') || row;
        };
        const metadata={component:'table',table:d.resourceTable,variant:d.tableVariant};
        // Only static component identifiers and action names may leave this adapter.
        const instance=options.analyticsMetadata?.instanceIdentifier || d.tableAnalyticsId;
        const identifier=/^[a-z][a-z0-9-]{0,63}$/;
        if (identifier.test(instance || '')) metadata.instanceIdentifier=instance;
        if (options.analyticsMetadata?.flowType==='view-resource') metadata.flowType='view-resource';
        if (identifier.test(options.analyticsMetadata?.resourceType || '')) metadata.resourceType=options.analyticsMetadata.resourceType;
        const announce=action=>region.dispatchEvent(new CustomEvent('resource-table:interaction',
            {bubbles:true,detail:{...metadata,action}}));
        for (const event of ['selection-change','sorting-change','column-widths-change','page','updated','edit-submit','edit-cancel','expand']) {
            region.addEventListener('resource-table:'+event,e=>{
                if (e.target.closest('[data-resource-table]')!==region) return;
                announce(event);
                if (event==='sorting-change') {
                    const sortingColumns=e.detail.order.map(({header,descending})=>({
                        sortingColumn:columnByHeader.get(header) || {id:header.cellIndex},isDescending:descending
                    }));
                    options.onSortingChange?.({...e.detail,...sortingColumns[0]});
                    options.multiColumnSort?.onChange?.({sortingColumns});
                }
                if (event==='expand') options.expandableRows?.onExpandableItemToggle?.({item:e.detail.row,expanded:e.detail.expanded});
                if (event==='selection-change') options.onSelectionChange?.(e.detail);
            },{signal:lifetime.controller.signal});
        }
        const footer=region.querySelector(':scope > [data-table-footer]') || table.tFoot;
        if (options.footer && !footer) {
            const slot=node('div','resource-table-footer');
            slot.dataset.tableFooter='';slot.append(options.footer);region.append(slot);
        }
        style(footer || region.querySelector('[data-table-footer]'),'footer');
        lifetime.options=options;
        lifetime.trackBy=trackBy;
        lifetime.columns=columns;
        return {l,options,style,trackBy,columns};
    }
    const headerGroups = new WeakMap(), columnByHeader=new WeakMap();
    // Name the column separately from the sort menu and resize controls it contains.
    const generatedNames = new WeakSet();
    function nameColumn(header, name) {
        if (!name || header.hasAttribute('aria-labelledby')) return;
        if (!header.hasAttribute('aria-label') || generatedNames.has(header)) {
            header.setAttribute('aria-label',name);
            generatedNames.add(header);
        }
    }
    function styleHeader(table,header,index,descending) {
        const state=lifetimes.get(table.closest('[data-resource-table]'));
        if (!state) return;
        const column=columnByHeader.get(header) || {};
        const sortable=header.hasAttribute('aria-sort');
        const sorted=index>=0;
        if (typeof column.ariaLabel==='function') header.setAttribute('aria-label',
            column.ariaLabel({sorted,descending,disabled:!sortable,sortIndex:sorted ? index : undefined}));
        state.style(header,'headerCell',header.classList.contains('resource-table-selection') ? {type:'selection'} :
            {type:'column',column,sortable,sorted,sortingDescending:descending});
        state.style(header.querySelector('.resource-table-sort'),'sortingButton');
        state.style(header.querySelector('.resource-table-sort-trigger'),'sortingIndicator');
    }
    function removeRepeatedPageTitle(region, titlebar) {
        const separateContext = '[data-dashboard-widget],[data-dashboard-board],form,dialog,[role="dialog"]';
        if (region.closest(separateContext)) return;
        const heading = titlebar.querySelector('h1,h2,h3'); if (!heading) return;
        const titleText = element => {
            const copy = element.cloneNode(true);
            copy.querySelectorAll('.app-table-count,[aria-hidden="true"]').forEach(child => child.remove());
            return copy.textContent.replace(/\s+/g,' ').trim().toLocaleLowerCase();
        };
        const referenced = document.getElementById(region.dataset.tableTitleId);
        const pageTitle = referenced?.matches('.erp-page-title,h1') ? referenced
            : [...document.querySelectorAll('.erp-page-title,h1')].find(candidate => !region.contains(candidate) && !candidate.closest(separateContext) && titleText(candidate) === titleText(heading));
        if (!pageTitle || region.contains(pageTitle) || pageTitle.closest(separateContext)) return;
        // Keep the table's heading, count and commands; retire only its repeated page heading.
        if (pageTitle.id && !heading.id) heading.id = pageTitle.id;
        if (pageTitle.id && heading.id !== pageTitle.id) {
            document.querySelectorAll('[aria-labelledby]').forEach(element => {
                element.setAttribute('aria-labelledby', element.getAttribute('aria-labelledby').split(/\s+/).map(id => id === pageTitle.id ? heading.id : id).join(' '));
            });
            if (region.dataset.tableTitleId === pageTitle.id) region.dataset.tableTitleId = heading.id;
        }
        heading.dataset.workspaceTitle = '';
        const header = pageTitle.closest('.erp-page-header'); let empty = pageTitle.parentElement;
        pageTitle.remove();
        while (header && (empty === header || header.contains(empty)) && !empty.children.length && !empty.textContent.trim()) {
            const parent = empty.parentElement; empty.remove(); if (empty === header) break; empty = parent;
        }
    }
    function syncRowCount(heading, table, l, source, display) {
        if (!heading) return;
        let counter=heading.parentElement.querySelector('.app-table-count');
        const serverCounter=source?.querySelector('.app-table-count:not([data-visible-row-count])');
        if (!counter) {counter=node('span','app-table-count');counter.dataset.visibleRowCount='true';heading.append(document.createTextNode(' '),counter);}
        else if (!heading.contains(counter)) heading.append(document.createTextNode(' '),counter);
        if(serverCounter){counter.textContent=serverCounter.textContent;delete counter.dataset.visibleRowCount;}
        if (display) {display(counter);return;}
        if(!counter.hasAttribute('data-visible-row-count'))return;
        if(l.rowsDisplayed)counter.title=l.rowsDisplayed;
        if(table.querySelector('.app-loading-row')){if(!counter.textContent)counter.textContent='(–)';return;}
        const count=[...table.tBodies].flatMap(body=>[...body.rows]).filter(row=>!row.hidden && !row.classList.contains('hidden') && !row.matches('.resource-table-no-matches,.resource-table-error') && row.cells.length===table.tHead.rows[table.tHead.rows.length-1].cells.length && ![...row.cells].some(cell=>cell.hasAttribute('colspan'))).length;
        counter.textContent='('+new Intl.NumberFormat(document.documentElement.lang||'en').format(count)+')';
    }
    function initSummaryCount(region) {
        if(summaryCounts.has(region) || region.hasAttribute('data-resource-table'))return;
        const table=region.querySelector('table:not([data-chart-source])');
        const heading=region.querySelector(':scope > :is(.app-table-titlebar,.erp-panel-header) :is(h1,h2,h3)');
        if(!table?.tHead?.rows[0] || !heading || table.closest('[data-resource-table],[data-dashboard-chart]'))return;
        if(region.hasAttribute('data-dashboard-widget') && table.closest('.erp-table-wrap'))return;
        removeRepeatedPageTitle(region, heading.parentElement);
        region.dataset.tableSummaryCount='true';
        const update=()=>syncRowCount(heading,table,labels());
        update();
        const observer=new MutationObserver(update);
        observer.observe(table,{subtree:true,childList:true,attributes:true,attributeFilter:['hidden','class']});
        summaryCounts.set(region,observer);
    }
    const icon = name => {
        const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
        const consoleArrow = ['previous','next','refresh','sort','caret'].includes(name);
        svg.setAttribute('viewBox', consoleArrow ? '0 0 16 16' : '0 0 24 24'); svg.setAttribute('aria-hidden', 'true');
        svg.setAttribute('fill', 'none'); svg.setAttribute('stroke', 'currentColor'); svg.setAttribute('stroke-width', consoleArrow ? '2' : '1.8');
        if (consoleArrow) svg.setAttribute('stroke-linejoin','round');
        // Arrow geometry: Cloudscape Design System (Amazon), Apache-2.0.
        // https://github.com/cloudscape-design/components/tree/main/src/icon/icons
        // See vendor/cloudscape-icons.LICENSE and vendor/cloudscape-icons.NOTICE.
        const paths = {
            previous: ['M11 2L5 8L11 14'], next: ['M5 2L11 8L5 14'], close: ['m6 6 12 12M6 18 18 6'],
            refresh: ['M15 0V5L10 4.95999', 'M15 8C15 11.87 11.87 15 8 15C4.13 15 1 11.87 1 8C1 4.13 4.13 1 8 1C10.79 1 13.2 2.63 14.33 5'],
            sort: ['M8 11L12 5H4L8 11Z'], caret: ['M8 11L12 5H4L8 11Z'],
            settings: ['M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8', 'M9.5 2h5l.5 2.5 2 1.2 2.5-.8L22 9l-2 1.8v2.4l2 1.8-2.5 4.1-2.5-.8-2 1.2-.5 2.5h-5L9 19.5l-2-1.2-2.5.8L2 15l2-1.8v-2.4L2 9l2.5-4.1 2.5.8 2-1.2Z']
        };
        paths[name].forEach(d => { const path = document.createElementNS(svg.namespaceURI, 'path'); path.setAttribute('d', d); svg.append(path); });
        if (name === 'caret') svg.setAttribute('fill','currentColor');
        return svg;
    };
    const iconButton = (name, label, classes = 'app-btn btn-neutral') => {
        const button = node('button', 'resource-table-icon ' + classes);
        button.type = 'button'; button.title = label; button.setAttribute('aria-label', label); button.append(icon(name));
        return button;
    };
    // Keep widths in original column order. Only the last visible column absorbs spare space.
    function resizableColumns(table, headers, storageKey, onLayout, signal) {
        const scroller = table.closest('.erp-table-scroll'), l = tableLabels(table);
        if (!scroller || table.tHead.rows.length !== 1 || table.querySelector('colgroup') ||
            headers.some(cell => cell.colSpan !== 1 || cell.rowSpan !== 1) ||
            table.matches('[data-table-resizable="false"],[data-chart-source]') ||
            table.closest('[data-access-matrix],[data-dashboard-chart]')) return;
        const fixed = header => header.matches('.resource-table-selection,[data-table-fixed]') || header.querySelector('input,select,textarea');
        const minimum = header => fixed(header) ? 40 : Number(header.dataset.tableMinWidth) || 120;
        const maximum = header=>Math.max(minimum(header),Number(header.dataset.tableMaxWidth) || Number.MAX_SAFE_INTEGER);
        const key = storageKey && storageKey + ':widths';
        let widths, drag, frame;
        try {
            const saved = key && JSON.parse(localStorage.getItem(key));
            if (Array.isArray(saved) && saved.length === headers.length && saved.every(n => Number.isFinite(n) && n >= 0 && n <= 100000)) widths = saved;
        } catch { /* Storage is optional. */ }
        const leafRow = table.tHead.rows[0];
        const visible = () => [...leafRow.cells].filter(header => !header.hidden);
        // A grouped header becomes the first row. Use col elements for fixed-layout sizing.
        const groups = headers.some(header=>header.dataset.tableGroup) ? node('tr','resource-table-groups') : null;
        const cols = groups && node('colgroup');
        if (groups) {
            leafRow.before(groups);
            table.tHead.before(cols);
        }
        let groupOrder = [];
        const groupHeaders = shown => {
            if (groupOrder.length === shown.length && shown.every((header,index)=>groupOrder[index]===header)) return;
            groupOrder = shown;
            for (const previous of table.tHead.querySelectorAll('.resource-table-groups')) if (previous!==groups) previous.remove();
            groups.replaceChildren();
            cols.replaceChildren(...shown.map(()=>node('col')));
            const paths=shown.map(header=>headerGroups.get(header) || [{header:header.dataset.tableGroup || ''}]);
            const levels=Math.max(1,...paths.map(path=>path.length));
            for (let level=0;level<levels;level++) {
                const groupRow=level ? node('tr','resource-table-groups') : groups;
                if (level) leafRow.before(groupRow);
                let last,cell;
                for (const path of paths) {
                    const group=path[level], key=JSON.stringify(path.slice(0,level+1).map(item=>item.id ?? item.header));
                    if (cell && last===key) cell.colSpan++;
                    else {
                        cell=node('th','',group?.header || '');
                        if (group?.header) cell.scope='colgroup';
                        else cell.setAttribute('aria-hidden','true');
                        if (group?.ariaLabel) cell.setAttribute('aria-label',typeof group.ariaLabel==='function'
                            ? group.ariaLabel({sorted:false,descending:false,disabled:true}) : group.ariaLabel);
                        lifetimes.get(table.closest('[data-resource-table]'))?.style(cell,'headerCell',{type:'group',group});
                        groupRow.append(cell);
                    }
                    last=key;
                }
            }
        };
        const measure = header => Math.round(header.getBoundingClientRect().width) || widths?.[headers.indexOf(header)] || minimum(header);
        // Preserve native controls and links. Reveal clipped values without changing the cell's contents.
        table.addEventListener('pointerover',event=>{
            const cell = event.target.closest('td,.resource-table-sort>span,.resource-column-caption');
            if (!cell || cell.hasAttribute('title') || !widths || cell.scrollWidth <= cell.clientWidth) return;
            cell.title = cell.textContent.trim();
            cell.addEventListener('pointerleave',()=>cell.removeAttribute('title'),{once:true});
        });
        scroller.addEventListener('keydown', event => {
            const source = event.target;
            if (table.dataset.tableKeyboard==='false' || event.defaultPrevented) return;
            if (source !== scroller && !source.matches('td,th') || event.altKey || event.metaKey || event.shiftKey) return;
            if (source!==scroller && event.key==='Escape') {event.preventDefault();scroller.focus();return;}
            if (source!==scroller && event.key==='Enter') {
                const control=source.querySelector('a[href],button:enabled,input:enabled,select:enabled,textarea:enabled');
                if (control) {event.preventDefault();control.focus();}
                return;
            }
            if (source!==scroller && event.key===' ') {
                const choice=source.parentNode.querySelector('td.resource-table-selection input[type=checkbox]:enabled');
                if (choice) {event.preventDefault();choice.click();}
                return;
            }
            if (!['ArrowLeft','ArrowRight','ArrowUp','ArrowDown','Home','End','PageDown','PageUp'].includes(event.key)) return;
            const rows = [...table.rows].filter(row => !row.classList.contains('resource-table-groups') && !row.hidden && !row.classList.contains('hidden') && row.cells.length === headers.length);
            const columns = visible().map(cell=>cell.cellIndex);
            let row = rows.indexOf(source.parentElement), column = columns.indexOf(source.cellIndex);
            if (source === scroller) {
                if (event.key !== 'ArrowDown') return;
                row = column = 0;
            } else if (row < 0 || column < 0) return;
            else if (event.key === 'Home' || event.key === 'End') {
                column = event.key === 'Home' ? 0 : columns.length - 1;
                if (event.ctrlKey) row = event.key === 'Home' ? 0 : rows.length - 1;
            } else if (event.key === 'ArrowDown' || event.key === 'ArrowUp') row += event.key === 'ArrowDown' ? 1 : -1;
            else if (event.key==='PageDown' || event.key==='PageUp') {
                const delta=Math.max(1,Math.floor(scroller.clientHeight/(source.offsetHeight || 32))-1);
                row=Math.min(rows.length-1,Math.max(0,row+(event.key==='PageDown'?delta:-delta)));
            } else column += event.key === 'ArrowRight' ? 1 : -1;
            const target = rows[row]?.cells[columns[column]];
            if (!target) return;
            event.preventDefault();
            target.tabIndex = -1;
            target.focus({preventScroll:true});
            target.scrollIntoView?.({block:'nearest',inline:'nearest'});
        },{signal});
        const layout = () => {
            const shown = visible(), last = shown.at(-1);
            table.classList.toggle('resource-table-sized', !!widths);
            let total = 0;
            for (const header of shown) {
                header.classList.toggle('resource-column-last', header === last);
                if (!widths) { header.style.removeProperty('--column-width'); continue; }
                const size = Math.min(maximum(header),Math.max(minimum(header), widths[headers.indexOf(header)]));
                total += size;
                header.style.setProperty('--column-width', header === last ? 'auto' : size + 'px');
            }
            if (groups) {
                groupHeaders(shown);
                shown.forEach((header,index)=>cols.children[index].style.width=header.style.getPropertyValue('--column-width'));
            }
            if (widths) table.style.setProperty('--columns-width', total + 'px');
            else table.style.removeProperty('--columns-width');
        };
        const commit = () => {
            try {
                if (key && widths) localStorage.setItem(key, JSON.stringify(widths));
                else if (key) localStorage.removeItem(key);
            } catch { /* Resizing also works with storage blocked. */ }
            table.dispatchEvent(new CustomEvent('resource-table:column-widths-change', {bubbles:true, detail:{widths:widths?.slice() || []}}));
        };
        const resize = (header, width) => {
            if (!widths) {
                const last = visible().at(-1);
                widths = headers.map(cell => cell.hidden || cell === last ? minimum(cell) : measure(cell));
            }
            widths[headers.indexOf(header)] = Math.min(maximum(header),Math.max(minimum(header), Math.round(width)));
            layout();
            onLayout();
        };
        const stop = cancel => {
            if (!drag) return;
            const {handle, before, moved, tracker} = drag;
            if (frame) cancelAnimationFrame(frame);
            frame = null;
            drag = null;
            tracker.remove();
            handle.closest('th').classList.remove('resource-column-dragging');
            if (cancel) { widths = before; layout(); onLayout(); }
            else if (moved) commit();
        };
        signal?.addEventListener('abort', () => stop(true), {once:true});
        headers.forEach(header => {
            if (fixed(header) || !header.textContent.trim()) return;
            const name = header.textContent.trim();
            nameColumn(header,name);
            const label = (l.resizerTooltipText || l.resizeColumn || '') + ' ' + name;
            if (header.dataset.tableMinWidth) header.style.setProperty('--column-minimum',minimum(header)+'px');
            const handle = node('button','resource-column-handle');
            handle.type = 'button'; handle.title = label;
            handle.setAttribute('aria-label', label);
            handle.setAttribute('aria-expanded','false');
            const controls = node('span','resource-column-controls'), slider = node('span');
            controls.hidden = true;
            slider.tabIndex = -1;
            slider.setAttribute('role','slider');
            slider.setAttribute('aria-label',label);
            slider.setAttribute('aria-valuemin',minimum(header));
            slider.setAttribute('aria-valuemax',maximum(header));
            if (l.resizerRoleDescription) slider.setAttribute('aria-roledescription',l.resizerRoleDescription);
            const smaller = node('button'), larger = node('button');
            smaller.type = larger.type = 'button';
            smaller.setAttribute('aria-label', l.narrowColumn);
            larger.setAttribute('aria-label', l.widenColumn);
            controls.append(smaller, slider, larger);
            const update = () => {
                const width = measure(header);
                slider.setAttribute('aria-valuenow',width);
                slider.setAttribute('aria-valuetext',width + ' px');
                smaller.disabled = width <= minimum(header);
                larger.disabled = width >= maximum(header);
            };
            const toggle = open => {
                controls.hidden = !open;
                handle.setAttribute('aria-expanded',String(open));
                header.classList.toggle('resource-column-active',open);
                if (open) { update(); slider.focus({preventScroll:true}); }
            };
            const step = delta => {
                resize(header, measure(header) + delta);
                update(); commit();
                handle.scrollIntoView?.({block:'nearest',inline:'nearest'});
            };
            smaller.addEventListener('click', () => step(-20));
            larger.addEventListener('click', () => step(20));
            header.addEventListener('focusout', event => {
                if (!controls.contains(event.relatedTarget) && event.relatedTarget !== handle) toggle(false);
            });
            const keyboard = event => {
                if (event.key === 'ArrowLeft' || event.key === 'ArrowRight') {
                    event.preventDefault(); event.stopPropagation();
                    if (controls.hidden) toggle(true);
                    step(event.key === 'ArrowLeft' ? -10 : 10);
                } else if (event.key === 'Escape' || (event.target === slider && ['Enter',' '].includes(event.key))) {
                    event.preventDefault(); event.stopPropagation();
                    stop(true); toggle(false); handle.focus({preventScroll:true});
                }
            };
            handle.addEventListener('keydown',keyboard);
            controls.addEventListener('keydown',keyboard);
            let suppressClick = false;
            handle.addEventListener('click',event => {
                event.stopPropagation();
                if (!suppressClick || (!event.pointerType && event.detail === 0)) toggle(controls.hidden);
                suppressClick = false;
            });
            handle.addEventListener('pointerdown',event => {
                if (event.button !== 0 || drag || event.isPrimary === false) return;
                suppressClick = false;
                if (event.pointerType === 'touch') event.preventDefault();
                handle.setPointerCapture(event.pointerId);
                drag = {handle,id:event.pointerId,x:event.clientX,start:measure(header),before:widths?.slice(),tracker:node('span','resource-column-tracker')};
            });
            const move = () => {
                frame = null;
                resize(header, drag.start + drag.delta);
                const edge = header.getBoundingClientRect(), box = scroller.getBoundingClientRect();
                Object.assign(drag.tracker.style,{left:edge.right-1+'px',top:edge.bottom+'px',height:Math.max(0,box.top+scroller.clientHeight-edge.bottom)+'px'});
            };
            handle.addEventListener('pointermove',event => {
                if (drag?.handle !== handle || drag.id !== event.pointerId) return;
                drag.delta = event.clientX - drag.x;
                if (!drag.moved && Math.abs(drag.delta) < 3) return;
                if (!drag.moved) {
                    toggle(false);
                    suppressClick = drag.moved = true;
                    header.classList.add('resource-column-dragging');
                    document.body.append(drag.tracker);
                }
                if (!frame) frame = requestAnimationFrame(move);
            });
            handle.addEventListener('pointerup',event => {
                if (drag?.handle !== handle || drag.id !== event.pointerId) return;
                if (frame) { cancelAnimationFrame(frame); move(); }
                // A touch tap after dragging may never synthesize a click.
                if (!drag.moved && event.pointerType === 'touch') {
                    suppressClick = true;
                    toggle(controls.hidden);
                }
                stop(false);
            });
            for (const type of ['pointercancel','lostpointercapture']) handle.addEventListener(type,event => {
                if (drag?.handle === handle && drag.id === event.pointerId) stop(true);
            });
            if (!header.querySelector('.resource-table-sort,button,a')) {
                const caption = node('span','resource-column-caption');
                caption.append(...header.childNodes); header.append(caption);
            }
            header.append(handle,controls);
        });
        layout();
        return {layout, get resized() {return !!widths;}, reset() { widths = undefined; layout(); onLayout(); commit(); }};
    }
    function openSortMenu(table,trigger,header,order,sort,limit=Infinity) {
        const l=tableLabels(table);
        const menu = node('div','resource-table-sort-options');
        const state=lifetimes.get(table.closest('[data-resource-table]'));
        state?.style(menu,'sortingMenu');
        menu.setAttribute('role','menu');
        menu.setAttribute('aria-label',trigger.getAttribute('aria-label'));
        menu.setAttribute('popover','auto');
        const close = () => {
            // Removing a focused popover dispatches focusout synchronously in Chrome.
            if (trigger.getAttribute('aria-expanded') !== 'true') return;
            trigger.setAttribute('aria-expanded','false');
            menu.remove();
        };
        const finish = () => { close(); trigger.focus({preventScroll:true}); };
        const option = (text, next, disabled=false) => {
            const item = node('button','',text); item.type='button';item.disabled=disabled;
            item.setAttribute('role','menuitem');
            if (text===l.clearSort) state?.style(item,'clearSortButton');
            if (disabled && text===l.removeSort && l.sortDropdownRemoveFromSortDisabledReason) item.title=l.sortDropdownRemoveFromSortDisabledReason;
            if (disabled && [l.addAscending,l.addDescending].includes(text) && l.sortDropdownAddToSortDisabledReason) item.title=l.sortDropdownAddToSortDisabledReason;
            item.addEventListener('click',()=>{finish();sort(next);});
            menu.append(item);
        };
        const others = order.filter(item=>item.header!==header);
        const active = others.length < order.length;
        option(l.sortAscending,[{header,descending:false}]);
        option(l.sortDescending,[{header,descending:true}]);
        option(l.addAscending,[...order,{header,descending:false}],active || !order.length || order.length>=limit);
        option(l.addDescending,[...order,{header,descending:true}],active || !order.length || order.length>=limit);
        option(l.removeSort,others,!active);
        option(l.clearSort,[],!order.length);
        menu.addEventListener('keydown',event=>{
            if (event.key==='Escape') {event.preventDefault();finish();return;}
            if (!['Home','End','ArrowDown','ArrowUp'].includes(event.key)) return;
            event.preventDefault();
            const choices=[...menu.querySelectorAll('button:enabled')], pos=choices.indexOf(document.activeElement);
            choices[event.key==='Home'?0:event.key==='End'?choices.length-1:(pos+(event.key==='ArrowUp'?-1:1)+choices.length)%choices.length].focus();
        });
        menu.addEventListener('focusout',event=>{if (!menu.contains(event.relatedTarget)) close();});
        menu.addEventListener('toggle',event=>{if (event.newState==='closed') close();});
        table.before(menu);
        menu.showPopover?.();
        const box = trigger.getBoundingClientRect();
        menu.style.left = Math.max(4,Math.min(box.right-menu.offsetWidth,window.innerWidth-menu.offsetWidth-4))+'px';
        menu.style.top = (box.bottom+menu.offsetHeight > window.innerHeight && box.top > menu.offsetHeight ? box.top-menu.offsetHeight : box.bottom)+'px';
        trigger.setAttribute('aria-expanded','true');
        menu.firstElementChild.focus({preventScroll:true});
    }
    // Only complete, read-only detail/report datasets opt in. Registers keep server sorting.
    function localSort(table) {
        if (localSorts.has(table) || !table.tHead) return;
        const headers=[...table.tHead.rows[table.tHead.rows.length-1].cells], l=tableLabels(table);
        const collator=new Intl.Collator(document.documentElement.lang || 'en',{numeric:true,sensitivity:'base'});
        let order = [], sequence = 0;
        const original = new WeakMap();
        const value=cell=>cell?.dataset.tableSortValue ?? cell?.textContent.trim() ?? '';
        const compare=(a,b,descending)=>{
            const missing=value=>!value || /^[-–—]$/.test(value);
            if (missing(a) || missing(b)) return missing(a)===missing(b)?0:missing(a)?1:-1;
            const date=value=>{
                const match=/^(\d{2})\/(\d{2})\/(\d{4})(?:[ ,T]+(\d{2}):(\d{2})(?::(\d{2}))?)?$/.exec(value);
                return match ? Date.UTC(+match[3],+match[2]-1,+match[1],+(match[4]||0),+(match[5]||0),+(match[6]||0)) : null;
            };
            const ad=date(a),bd=date(b);
            if(ad!==null && bd!==null)return (ad-bd)*(descending?-1:1);
            const decimal=value=>/^[-+]?\d+(?:\.\d+)?$/.test(value.replace(/[,\s]|TZS|%/g,''))?value.replace(/[,\s]|TZS|%/g,''):null;
            const an=decimal(a),bn=decimal(b);
            if(an!==null && bn!==null){
                const scale=Math.max(an.split('.')[1]?.length||0,bn.split('.')[1]?.length||0);
                const integer=value=>{const [whole,fraction='']=value.split('.');return BigInt(whole+fraction.padEnd(scale,'0'));};
                const av=integer(an),bv=integer(bn);
                return (av<bv?-1:av>bv?1:0)*(descending?-1:1);
            }
            return collator.compare(a,b)*(descending?-1:1);
        };
        const apply=()=>{
            for(const body of table.tBodies){
                const rows=[...body.rows].filter(row=>row.cells.length===headers.length && [...row.cells].every(cell=>cell.colSpan===1) && !row.matches('.app-loading-row,.resource-table-load-error,.resource-table-no-matches'));
                for (const row of rows) if (!original.has(row)) original.set(row,sequence++);
                const sorted=[...rows].sort((a,b)=>{
                    for (const {header,descending} of order) {
                        const custom=columnByHeader.get(header)?.sortingComparator;
                        const result = custom ? custom(a,b)*(descending?-1:1)
                            : compare(value(a.cells[header.cellIndex]),value(b.cells[header.cellIndex]),descending);
                        if (result) return result;
                    }
                    return original.get(a)-original.get(b);
                });
                if(sorted.some((row,index)=>row!==rows[index])) {
                    const data = new Set(rows);
                    let next=0;
                    body.append(...[...body.rows].map(row=>data.has(row)?sorted[next++]:row));
                }
            }
        };
        const sort = next => {
            const region=table.closest('[data-resource-table]'), clear=lifetimes.get(region)?.clearSelection;
            if(clear)clear();else region?.dispatchEvent(new Event('resource-table:reset'));
            order = next;
            for (const header of headers) {
                const button = header.querySelector('[data-table-local-sort]');
                if (!button) continue;
                const index = order.findIndex(item=>item.header === header);
                const direction = index < 0 ? 'none' : order[index].descending ? 'descending' : 'ascending';
                header.setAttribute('aria-sort',direction);
                styleHeader(table,header,index,direction==='descending');
                const priority = index >= 0 && order.length > 1 ? String(index + 1) : '';
                if (priority) button.dataset.priority = priority;
                else delete button.dataset.priority;
                const action = direction === 'ascending' ? l.sortDescending : l.sortAscending;
                if (action) button.setAttribute('aria-label',[header.textContent.trim(),priority,action].filter(Boolean).join(', '));
            }
            apply();
            table.dispatchEvent(new CustomEvent('resource-table:sorting-change',{bubbles:true,detail:{order:order.map(item=>({...item}))}}));
        };
        headers.forEach(header=>{
            if(header.colSpan!==1 || header.classList.contains('resource-table-selection') || header.querySelector('input,button,a') || header.hasAttribute('data-table-actions-header') || header.hasAttribute('data-table-sort-disabled') || !header.textContent.trim())return;
            const button=node('button','resource-table-sort');button.type='button';button.dataset.tableLocalSort='';
            const label=node('span');label.append(...header.childNodes);button.append(label);
            const group=node('span','resource-table-sort-group'), trigger=node('button','resource-table-sort-trigger');
            trigger.type='button';trigger.append(icon('sort'));trigger.setAttribute('aria-haspopup','menu');trigger.setAttribute('aria-expanded','false');
            trigger.setAttribute('aria-label',l.sortOptions+' '+label.textContent.trim());
            trigger.addEventListener('click',()=>openSortMenu(table,trigger,header,order,sort));
            group.append(button,trigger);header.append(group);header.scope='col';header.setAttribute('aria-sort','none');
            button.addEventListener('click',event=>{
                const current=order.find(item=>item.header===header);
                const item={header,descending:current?!current.descending:false};
                sort(!event.shiftKey ? [item] : current ? order.map(key=>key===current?item:key) : [...order,item]);
            });
            if(l.sortAscending)button.setAttribute('aria-label',header.textContent.trim()+': '+l.sortAscending);
        });
        const observer=new MutationObserver(()=>{
            if (!order.length) return;
            if (order.some(item=>item.header.hidden)) sort(order.filter(item=>!item.header.hidden));
            else apply();
        });
        observer.observe(table,{childList:true,subtree:true});
        headers.forEach(header=>observer.observe(header,{attributes:true,attributeFilter:['hidden']}));
        localSorts.set(table,observer);
        const initial=optionsByRegion.get(table.closest('[data-resource-table]'))?.multiColumnSort?.sortingColumns;
        if (initial?.length) {
            const keys=[];
            for (const {sortingColumn,isDescending} of initial) {
                const header=headers.find(h=>columnByHeader.get(h)?.id===sortingColumn.id && h.querySelector('[data-table-local-sort]'));
                if (header && !keys.some(item=>item.header===header)) keys.push({header,descending:!!isDescending});
            }
            if (keys.length) sort(keys);
        }
    }
    function actionMenu(container, initial, key, region, l) {
        const signal = lifetimes.get(region).controller.signal;
        const group = node('div','resource-table-action-menu'), trigger = node('button','app-btn btn-neutral',l.actions);
        trigger.type='button'; trigger.setAttribute('aria-haspopup','menu'); trigger.setAttribute('aria-expanded','false');
        const menu = node('div','resource-table-menu'); menu.id=key+'-actions'; menu.hidden=true; menu.setAttribute('role','menu');
        trigger.setAttribute('aria-controls',menu.id); trigger.append(icon('caret')); menu.append(...initial); group.append(trigger,menu); container.append(group);
        const controls = () => [...menu.querySelectorAll('button,a[href]')];
        const unavailable = item => {
            const hidden = item.closest('[hidden],[inert],[aria-hidden="true"]');
            return item.matches(':disabled') || !!item.closest('[aria-disabled="true"]') || !!hidden && hidden !== menu;
        };
        const items = () => controls().filter(item=>!unavailable(item));
        const close = restore => {if(!menu.hidden)menu.hidden=true;trigger.setAttribute('aria-expanded','false');if(restore)trigger.focus();};
        const sync = () => {
            controls().forEach(item=>item.setAttribute('role','menuitem'));
            const choices=items();trigger.disabled=!choices.length;
            if(trigger.disabled)close(false);
            else if(!menu.hidden && menu.contains(document.activeElement) && !choices.includes(document.activeElement))choices[0].focus();
        };
        const open = last => {if(trigger.disabled)return;menu.hidden=false;trigger.setAttribute('aria-expanded','true');(last?items().at(-1):items()[0])?.focus();};
        trigger.addEventListener('click',()=>menu.hidden?open(false):close(false));
        trigger.addEventListener('keydown',event=>{if(['ArrowDown','ArrowUp'].includes(event.key)){event.preventDefault();open(event.key==='ArrowUp');}});
        menu.addEventListener('keydown',event=>{
            if(['Enter',' '].includes(event.key) && event.target.closest('[role=menuitem]') && unavailable(event.target.closest('[role=menuitem]'))){event.preventDefault();event.stopImmediatePropagation();return;}
            if(event.key==='Escape'){event.preventDefault();close(true);}
            else if(['ArrowDown','ArrowUp','Home','End'].includes(event.key)){
                event.preventDefault();const choices=items(),index=choices.indexOf(document.activeElement);
                const next=event.key==='Home'?0:event.key==='End'?choices.length-1:(index+(event.key==='ArrowDown'?1:-1)+choices.length)%choices.length;
                choices[next]?.focus();
            }
        });
        // ARIA-disabled links and dynamically restricted commands must not reach page handlers.
        ['click','auxclick'].forEach(type=>menu.addEventListener(type,event=>{
            const item=event.target.closest('[role=menuitem]');
            if(item && unavailable(item)){event.preventDefault();event.stopImmediatePropagation();}
        },true));
        // Let the native click/submit complete before restoring focus.
        menu.addEventListener('click',event=>{if(event.target.closest('[role=menuitem]:not(:disabled)'))queueMicrotask(()=>{if(region.isConnected)close(group.contains(document.activeElement));});});
        document.addEventListener('click',event=>{if(!group.contains(event.target))close(false);},{signal});
        group.addEventListener('focusout',event=>{if(!group.contains(event.relatedTarget))close(false);});
        const observer = new MutationObserver(sync); observer.observe(menu,{subtree:true,childList:true,attributes:true,attributeFilter:['disabled','aria-disabled','hidden','inert','aria-hidden']});
        lifetimes.get(region).observers.push(observer);
        region.addEventListener('resource-table:reset',()=>{close(false);sync();}); sync();
        return {menu,trigger,sync,close};
    }
    function init(region) {
        if (region.dataset.resourceTableReady) return;
        const table = region.querySelector('table'), head = table?.tHead?.rows[0];
        if (!head) return;
        const lifetime = {controller:new AbortController(),observers:[]}; lifetimes.set(region,lifetime);
        const signal = lifetime.controller.signal;
        region.dataset.resourceTableReady = 'true';
        const {l,options,style,trackBy,columns:definitions}=configureView(region,table,head,lifetime);
        // Keep native link menus, form controls and browser shortcuts unless a consumer handles a row.
        for (const type of ['click','contextmenu']) {
            table.addEventListener(type,event=>{
                const row=event.target.closest('tbody tr');
                if (!row || row.closest('table')!==table || row.querySelector('[colspan]') ||
                    event.target.closest('a,button,input,select,textarea,label,[contenteditable]')) return;
                const accepted = region.dispatchEvent(new CustomEvent('resource-table:row-'+type,{
                    bubbles:true,cancelable:type==='contextmenu',detail:{row,originalEvent:event}
                }));
                if (!accepted) event.preventDefault();
            },{signal});
        }
        const pageParam = region.dataset.tablePageParam || 'page';
        const sortParam = 'tableSort['+region.dataset.resourceTable+']', directionParam = 'tableDirection['+region.dataset.resourceTable+']';
        const thenParam = 'tableThen['+region.dataset.resourceTable+']';
        const isOrder = name => /^(tableSort|tableDirection|tableThen)\[.+\]$/.test(name);
        let queryUrl = new URL(location.href), request, version = 0;
        const retainOrder = url => {
            queryUrl.searchParams.forEach((value,name) => {
                if (isOrder(name)) url.searchParams.set(name,value);
            });
            return url;
        };
        let scroller = table.closest('.erp-table-scroll');
        if (!scroller || scroller === region) {
            scroller = node('div', 'erp-table-scroll'); table.before(scroller); scroller.append(table);
            region.classList.remove('erp-table-scroll');
        }
        let titlebar = region.querySelector(':scope > .app-table-titlebar');
        if (!titlebar) {
            titlebar = node('div', 'app-table-titlebar');
            const heading = region.querySelector(':scope > :is(h1,h2,h3)') || [...document.querySelectorAll('[data-table-heading-for]')].find(candidate => candidate.dataset.tableHeadingFor === region.dataset.resourceTable);
            const title = region.getAttribute('aria-label') || document.getElementById(region.dataset.tableTitleId)?.textContent;
            titlebar.append(heading || node('h2', '', table.caption?.textContent || title || l.records)); region.prepend(titlebar);
        }
        style(titlebar,'header');
        const tableHeading = titlebar.querySelector('h1,h2,h3');
        const duplicateHeading = region.querySelector(':scope > :is(h1,h2,h3)');
        if (duplicateHeading && duplicateHeading.textContent.trim() === tableHeading?.textContent.trim()) duplicateHeading.remove();
        removeRepeatedPageTitle(region, titlebar);
        const live = node('span','sr-only');
        live.setAttribute('role','status');live.setAttribute('aria-atomic','true');scroller.before(live);
        let pageInfo = {};
        const fragment = region.hasAttribute('data-table-fragment');
        const syncCount = source => {
            if (fragment && region.hasAttribute('data-table-await-load')) return;
            if (!region.isConnected || table.querySelector('.app-loading-row')) return;
            const {total, size, page} = pageInfo;
            const visible = [...table.tBodies].flatMap(body=>[...body.rows]).filter(row =>
                !row.hidden && !row.classList.contains('hidden') && row.cells.length===head.cells.length &&
                !row.querySelector('[colspan]'));
            const checked = visible.filter(row=>row.querySelector('td:first-child input[type=checkbox]:checked')).length;
            const fmt = n=>n.toLocaleString(document.documentElement.lang || undefined);
            const known = Number.isSafeInteger(total) && total >= 0;
            const first = Math.max(0,pageInfo.firstIndex ? pageInfo.firstIndex-1 : (page || 0)*(size || 0));
            const roots=visible.filter(row=>!row.dataset.treeParent);
            const filtered = !!search?.value.trim();
            const count = known && !filtered ? total : roots.length;
            syncRowCount(tableHeading,table,l,source,counter=>{
                if (!known && !counter.hasAttribute('data-visible-row-count')) return;
                const text='('+(checked ? fmt(checked)+'/' : '')+fmt(count)+')';
                if (counter.textContent!==text) counter.textContent=text;
                if (known && !filtered) counter.removeAttribute('title');
                else if (l.rowsDisplayed) counter.title=l.rowsDisplayed;
            });
            const last=first+roots.length;
            const range = !filtered && roots.length && (known ? last<=total : first>0)
                ? fmt(first+1)+'–'+fmt(last)+(known?' '+l.of+' '+fmt(total):'') : fmt(visible.length);
            const info={firstIndex:roots.length?first+1:0,lastIndex:roots.length?last:0,visibleItemsCount:visible.length};
            if (known && !filtered) info.totalItemsCount=total;
            lifetime.range=info;
            const message = options.renderAriaLive?.({...info}) ?? [l.rowsDisplayed,range].filter(Boolean).join(' ');
            if (live.textContent !== message) live.textContent=message;
        };
        scroller.tabIndex = 0; scroller.setAttribute('role', 'region');
        const name = l.tableLabel || tableHeading?.textContent.trim() || l.records;
        scroller.setAttribute('aria-label',name);
        if (name && !table.hasAttribute('aria-labelledby') && !table.hasAttribute('aria-label')) table.setAttribute('aria-label',name);
        let actions = titlebar.querySelector('.accounting-actions, .app-table-toolbar');
        if (!actions) { actions = node('div', 'app-table-toolbar'); titlebar.append(actions); }
        actions.classList.add('resource-table-actions');
        document.querySelectorAll('[data-table-toolbar-for]').forEach(group => {
            if (group.dataset.tableToolbarFor === region.dataset.resourceTable) {
                if (group.tagName === 'FORM') actions.append(group);
                else actions.append(...group.childNodes);
            }
        });
        titlebar.querySelectorAll(':scope > a.app-btn, :scope > button.app-btn').forEach(control => actions.append(control));
        let refresh = actions.querySelector('[data-aws-table-refresh], .app-icon-button');
        if (refresh) { refresh.replaceChildren(icon('refresh')); refresh.classList.add('resource-table-icon'); refresh.setAttribute('aria-label', l.refresh); refresh.title = l.refresh; }
        else if (region.dataset.awsNoRefresh !== 'true') {
            refresh = iconButton('refresh', l.refresh); actions.prepend(refresh);
        }
        if (refresh) {
            refresh.dataset.resourceRefresh = 'true';
            mountRefresh(region,refresh,l,signal);
        }
        watchScroll(scroller);
        const tools = node('div', 'resource-table-tools'), showTools = region.dataset.tableTools !== 'none';
        if (showTools) titlebar.after(tools);
        let filters = region.querySelector(':scope > form:not([method="post"]), :scope > .aws-filter-toolbar') || [...document.querySelectorAll('[data-table-filter-for]')].find(candidate => candidate.dataset.tableFilterFor === region.dataset.resourceTable);
        let search = filters?.querySelector('[data-aws-table-search]');
        if (!filters || !filters.querySelector('input:not([type="hidden"]),select,textarea')) {
            filters ||= node('div');
            filters.classList.add('resource-table-search');
            const label = node('label'); label.append(node('span', '', l.searchPage));
            search = node('input', 'aws-control'); search.type = 'search'; search.placeholder = l.searchPage;
            label.append(search); filters.append(label);
            if (filters.tagName === 'FORM') filters.addEventListener('submit', event => event.preventDefault());
            search.addEventListener('keydown', event => { if (event.key === 'Enter') event.preventDefault(); });
        }
        if (filters) {
            filters.classList.add('resource-table-filters');
            if (region.hasAttribute('data-table-workspace')) {
                const fields=filters.querySelectorAll('input:not([type=hidden]),select,textarea');
                const field=fields[0], label=field?.closest('label');
                if (fields.length===1 && field.matches('input[type=search],input[name=search]') && label) {
                    filters.classList.add('resource-single-search');
                    if (!field.placeholder) field.placeholder=label.textContent.trim() || l.searchPage;
                    // Preserve the programmatic name while giving a lone search one compact row.
                    for (const child of [...label.childNodes]) {
                        if (child.nodeType===Node.TEXT_NODE && child.textContent.trim()) child.replaceWith(node('span','sr-only',child.textContent));
                        else if (child.nodeName==='SPAN' && !child.contains(field) && !child.hasAttribute('role')) child.classList.add('sr-only');
                    }
                }
            }
            if (region.dataset.tablePageSize && filters.tagName === 'FORM') {
                let size = filters.querySelector('[name="size"]');
                if (!size) { size=node('input');size.type='hidden';size.name='size';filters.append(size); }
                size.value=region.dataset.tablePageSize;
            }
            const filterCommands = [...filters.querySelectorAll(':scope > button, :scope > a.app-btn')];
            if (filterCommands.length) { const group = node('div', 'resource-table-filter-actions'); group.append(...filterCommands); filters.append(group); }
            tools.append(filters);
        }
        document.querySelectorAll('form[data-table-export-for]').forEach(form => {
            if (form.dataset.tableExportFor !== region.dataset.resourceTable || filters?.tagName !== 'FORM') return;
            // Keep export envelopes independent while using the current visible report criteria.
            const syncCriteria = event => {
                if (!filters.checkValidity()) { event.preventDefault(); filters.reportValidity(); return; }
                const values = new FormData(filters);
                [...form.elements].forEach(input => {
                    if (input.type === 'hidden' && values.has(input.name)) input.value = values.get(input.name);
                });
            };
            form.addEventListener('submit', syncCriteria, {capture:true,signal});
            // The shared shell handles Print on click, before native form submission.
            form.addEventListener('click', event => {
                if (event.target.closest('[data-print-action="true"]')) syncCriteria(event);
            }, {capture:true,signal});
        });
        const utilities = node('div', 'resource-table-utilities'); tools.append(utilities);
        const pager = region.querySelector('[data-table-pagination]') || [...document.querySelectorAll('[data-table-pagination][data-table-for]')].find(candidate => candidate.dataset.tableFor.split(' ').includes(region.dataset.resourceTable));
        const navigation = node('nav', 'resource-table-pagination'); navigation.setAttribute('aria-label', l.pagination);
        const externalPaging = region.dataset.tablePaginationMode === 'external';
        let externalPage = {page:0,hasNext:false,loading:false,totalPages:0};
        let currentPager;
        const renderPager = source => {
        currentPager=source;
        navigation.replaceChildren();
        const page = (externalPaging ? externalPage.page : Number(source?.dataset.page || 0)) + 1;
        const pageLink = source?.querySelector('a[data-page-direction][href]');
        pageInfo = {page:page-1,total:Number(externalPaging ? externalPage.totalItemsCount : source?.dataset.total ?? options.totalItemsCount),
            size:Number(externalPaging ? externalPage.pageSize : source?.dataset.pageSize || region.dataset.tablePageSize),
            firstIndex:Number(externalPaging ? externalPage.firstIndex : source?.dataset.firstIndex ?? options.firstIndex)};
        const pages = externalPaging ? externalPage.totalPages : Number(source?.dataset.pages);
        const totalPages = (externalPaging || pageLink) && (pages ||
            (pageInfo.size > 0 && Number.isSafeInteger(pageInfo.total) ? Math.ceil(pageInfo.total/pageInfo.size) : 0));
        ['previous', 'next'].forEach(direction => {
            let control = source?.querySelector('[data-page-direction="' + direction + '"]');
            if (control) control = control.cloneNode(true);
            if (!control) { control = iconButton(direction, l[direction]); control.disabled = true; }
            if (externalPaging) {
                control.disabled = externalPage.loading || (direction === 'previous' ? page === 1 : !externalPage.hasNext);
                control.addEventListener('click', () => region.dispatchEvent(new CustomEvent('resource-table:page', {detail:{page:externalPage.page + (direction === 'previous' ? -1 : 1)}})));
            }
            control.className = 'resource-table-page'; control.setAttribute('aria-label', l[direction]); control.title = l[direction]; control.replaceChildren(icon(direction));
            if (region.dataset.tablePageSize && control.hasAttribute('href')) {
                const url = new URL(control.href, location.href);url.searchParams.set('size',region.dataset.tablePageSize);control.href=url.href;
            }
            if (control.hasAttribute('href') && [...queryUrl.searchParams.keys()].some(isOrder)) control.href=retainOrder(new URL(control.href,location.href)).href;
            if (direction === 'next') {
                if(totalPages>0){
                    const total=totalPages,windowSize=window.matchMedia?.('(max-width:600px)').matches?3:7;
                    const start=Math.max(1,Math.min(page-Math.floor(windowSize/2),total-windowSize+1)),end=Math.min(total,start+windowSize-1);
                    const pages=[...new Set([1,...Array.from({length:end-start+1},(_,n)=>start+n),total])].sort((a,b)=>a-b);
                    let previous=0;
                    for(const number of pages){
                        if(previous && number-previous>1){const gap=node('span','resource-table-page-gap','…');gap.setAttribute('aria-hidden','true');navigation.append(gap);}
                        const choice=node('button','resource-table-page resource-table-page-number',String(number));choice.type='button';choice.disabled=externalPage.loading;
                        choice.setAttribute('aria-label',l.page+' '+number);if(number===page)choice.setAttribute('aria-current','page');
                        choice.addEventListener('click',()=>{
                            if (number===page) return;
                            if (externalPaging) region.dispatchEvent(new CustomEvent('resource-table:page',{detail:{page:number-1}}));
                            else {
                                const target = retainOrder(new URL(pageLink.getAttribute('href'),queryUrl));
                                target.searchParams.set(pageParam,String(number-1));
                                if (region.dataset.tablePageSize) target.searchParams.set('size',region.dataset.tablePageSize);
                                void updateTable(target);
                            }
                        });navigation.append(choice);previous=number;
                    }
                }else{const current = node('span', 'resource-table-page-number', String(page)); current.setAttribute('aria-current', 'page'); current.setAttribute('aria-label', l.page + ' ' + page); navigation.append(current);}
            }
            navigation.append(control);
        });
        };
        renderPager(pager);
        window.addEventListener('resize',()=>{if(externalPage.totalPages || currentPager?.dataset.pages)renderPager(currentPager);},{signal});
        if (externalPaging) lifetime.setPage = state => {
            if (externalPage.page === state.page && externalPage.hasNext === state.hasNext && externalPage.loading === state.loading && externalPage.totalPages === state.totalPages && externalPage.totalItemsCount===state.totalItemsCount && externalPage.pageSize===state.pageSize && externalPage.firstIndex===state.firstIndex) return;
            externalPage = state;renderPager();syncCount();
        };
        if (pager) pager.dataset.tablePaginationUsed = 'true';
        utilities.append(navigation);
        const preferences = iconButton('settings', l.preferences, 'resource-table-preferences-button');
        utilities.append(preferences);

        // Existing row-selection controllers keep their business-specific command rules.
        const rowInputs = (includeDisabled=false) => selectable || batch
            ? [...table.querySelectorAll('tbody tr:not([hidden]):not(.hidden) > td:first-child input[type=checkbox]')]
                .filter(input=>includeDisabled || !input.disabled) : [];
        let selectable = region.dataset.tableSelection === 'single' ||
            (region.dataset.tableSelection === 'multi' && head.cells[0]?.hasAttribute('data-table-selection-header'));
        const actionHeaders = [...head.querySelectorAll('[data-table-actions-header]')];
        // A plain register may have no row commands. Its preview selection must
        // never replace a business checkbox (in particular the funding queue).
        const workspace = region.hasAttribute('data-table-workspace') && showTools;
        const batch = workspace && !!head.querySelector('[data-batch-all]');
        const multi = batch || options.selectionType==='multi' || region.dataset.tableSelection==='multi';
        const previewOnly = (workspace || multi || options.selectionType==='single') && !selectable && !batch &&
            options.selectionType!=='none' && region.dataset.tableSelection!=='none' && !actionHeaders.length;
        if (previewOnly) {
            selectable = true;
            const count = head.cells.length;
            head.prepend(node('th'));
            const prepareRows = () => {
                for (const body of table.tBodies) for (const row of body.rows) {
                    if (row.cells.length === 1 && row.cells[0].hasAttribute('colspan')) {
                        if (row.cells[0].colSpan === count) row.cells[0].colSpan = count + 1;
                        continue;
                    }
                    if (row.cells.length !== count || row.cells[0].classList.contains('resource-table-selection')) continue;
                    const cell = node('td','resource-table-selection'), input = node('input');
                    input.type = 'checkbox';
                    input.setAttribute('aria-label', l.select+' '+row.cells[0].textContent.trim());
                    cell.append(input); row.prepend(cell);
                    input.addEventListener('change', () => {
                        if (!multi) for (const other of rowInputs()) if (other !== input) other.checked = false;
                    });
                    row.addEventListener('click', event => {
                        if (!event.target.closest('input,button,a,select,textarea,label,summary,[role=button]')) input.click();
                    });
                }
            };
            prepareRows();
            const rowsObserver = new MutationObserver(prepareRows);
            for (const body of table.tBodies) rowsObserver.observe(body,{childList:true});
            lifetime.observers.push(rowsObserver);
        }
        if (actionHeaders.length) {
            selectable = true;
            const actionIndexes = actionHeaders.map(header => header.cellIndex), columnCount = head.cells.length;
            actionHeaders.forEach(header => header.remove()); head.prepend(node('th'));
            const commands = node('div', 'resource-table-record-actions'); actions.prepend(commands);
            const records = new Map(), commandLabels = new Set();
            const secondary = actionMenu(commands,[],region.dataset.resourceTable+'-record',region,l);
            const context = node('div','resource-table-command-context'); context.hidden = true; region.append(context);
            let active, placements = [];
            const announcement = node('span', 'sr-only'); announcement.setAttribute('role', 'status'); region.append(announcement);
            const resetCommands = () => {
                placements.forEach(({control,parent,next}) => parent.insertBefore(control,next?.parentNode === parent ? next : null)); placements=[];
                if (active) { active.content.append(...context.childNodes); active = null; }
                records.forEach(record => { record.input.checked = false; record.row.classList.remove('resource-table-selected'); });
                secondary.menu.replaceChildren();
                (commandLabels.size ? [...commandLabels] : [l.view]).forEach(label => {
                    const button = node('button','app-btn btn-neutral',label); button.type='button'; button.disabled=true;
                    button.setAttribute('role','menuitem'); secondary.menu.append(button);
                });
                secondary.trigger.hidden = !secondary.menu.children.length; secondary.close(false); secondary.sync(); context.hidden=true; announcement.textContent = '';
            };
            const adaptRows = () => {
                [...table.tBodies].flatMap(body => [...body.rows]).forEach(row => {
                    if (row.cells.length === 1 && row.cells[0].colSpan === columnCount) row.cells[0].colSpan = columnCount - actionHeaders.length + 1;
                    if (records.has(row) || row.cells.length !== columnCount || row.cells[0].colSpan > 1 || row.querySelector('.resource-table-selection')) return;
                    const content = document.createDocumentFragment(), commandCells = actionIndexes.map(index => row.cells[index]);
                    commandCells.forEach(cell => {
                        cell.querySelectorAll('a.app-btn,button').forEach(control => commandLabels.add(control.textContent.trim()));
                        content.append(...cell.childNodes); cell.remove();
                    });
                    const selectCell = node('td','resource-table-selection'), input = node('input'); input.type='checkbox';
                    input.setAttribute('aria-label',l.select+' '+row.cells[0].textContent.trim()); selectCell.append(input); row.prepend(selectCell);
                    const record = {row,input,content}; records.set(row,record);
                    input.addEventListener('change', () => {
                        const selected=input.checked; resetCommands();
                        if (selected) {
                            secondary.menu.replaceChildren();
                            active=record; input.checked=true; row.classList.add('resource-table-selected'); context.append(content);
                            const controls=[...context.querySelectorAll('a.app-btn,button')];
                            controls.forEach(control => {
                                const moved=control.closest('form') || control;
                                if (placements.some(item=>item.control===moved)) return;
                                placements.push({control:moved,parent:moved.parentNode,next:moved.nextSibling});
                                control.classList.add('app-btn');
                                control.setAttribute('role','menuitem'); secondary.menu.append(moved);
                            });
                            secondary.trigger.hidden=!secondary.menu.children.length; secondary.sync();
                            context.hidden=!context.textContent.trim() || context.textContent.trim()==='-'; announcement.textContent=input.getAttribute('aria-label');
                        }
                    });
                    row.addEventListener('click',event=>{if(!event.target.closest('input,button,a,select,textarea,label,summary'))input.click();});
                });
                for (const [row] of records) if (!table.contains(row)) {if(active?.row===row)resetCommands();records.delete(row);}
            };
            adaptRows(); resetCommands(); region.addEventListener('resource-table:reset',resetCommands);
            const adapterObserver = new MutationObserver(() => {if(region.isConnected){adaptRows();if(!active)resetCommands();}});
            adapterObserver.observe(table,{childList:true,subtree:true}); lifetime.observers.push(adapterObserver);
        }

        let selectHeader;
        let lastSelection = [];
        const disabledByAdapter = new WeakSet();
        const syncDisabled=()=>{
            for (const input of rowInputs(true)) {
                const row=input.closest('tr');
                const disabled=row.hasAttribute('data-table-disabled') || options.isItemDisabled?.(row);
                if (disabled && !input.disabled) {
                    if (input.checked) input.click();
                    disabledByAdapter.add(input);input.disabled=true;
                } else if (!disabled && disabledByAdapter.has(input)) {
                    disabledByAdapter.delete(input);input.disabled=false;
                }
                style(input,'selectionCheckbox');
            }
        };
        lifetime.selectedItems=()=>rowInputs().filter(input=>input.checked).map(input=>input.closest('tr'));
        lifetime.select=items=>{
            const keys=new Set(items.map(item=>item?.nodeType===1?trackBy(item):item));
            let found=false;
            const inputs=rowInputs();
            const wanted=inputs.filter(input=>{
                if ((!multi && found) || !keys.has(trackBy(input.closest('tr')))) return false;
                found=true;return true;
            });
            for (const input of inputs) if (input.checked && !wanted.includes(input)) input.click();
            for (const input of wanted) if (!input.checked && input.isConnected) input.click();
            syncSelection();
        };
        const syncSelection = () => {
            if ((!selectHeader && !batch) || !region.isConnected) return;
            syncDisabled();
            const inputs = rowInputs(), selected = inputs.filter(input=>input.checked).map(input=>input.closest('tr'));
            const checked = selected.length>0;
            const selection={selectedItems:selected,itemsCount:inputs.length,selectedItemsCount:selected.length};
            for (const input of rowInputs(true)) {
                const item=input.closest('tr');
                if (l.itemSelectionLabel) input.setAttribute('aria-label',l.itemSelectionLabel(selection,item));
                if (options.styleClassNames?.row) style(item,'row',{item,index:item.sectionRowIndex,selected:input.checked});
            }
            if (selected.length!==lastSelection.length || selected.some((row,index)=>lastSelection[index]!==row)) {
                lastSelection=selected;
                syncCount();
                region.dispatchEvent(new CustomEvent('resource-table:selection-change',{bubbles:true,detail:{rows:selected.slice(),selectedItems:selected.slice(),keys:selected.map(trackBy)}}));
            }
            inputs.forEach(input=>input.closest('td').classList.add('resource-table-selection'));
            if (batch) return;
            selectHeader.disabled = !inputs.length; selectHeader.checked = checked; selectHeader.indeterminate = checked && inputs.length > 1;
            if (multi) {
                selectHeader.checked=checked && selected.length===inputs.length;
                selectHeader.indeterminate=checked && !selectHeader.checked;
            }
            selectHeader.setAttribute('aria-label',l.allItemsSelectionLabel?.(selection) ||
                (selectHeader.checked ? l.clearSelection : multi ? l.selectAll : l.selectFirst));
        };
        const clearSelection = () => {
            rowInputs().filter(input => input.checked).forEach(input => input.click());
            region.dispatchEvent(new CustomEvent('resource-table:reset',{bubbles:true})); syncSelection();
        };
        lifetime.clearSelection=clearSelection;
        if (selectable) {
            selectHeader = node('input'); selectHeader.type = 'checkbox'; selectHeader.className = 'resource-table-select';style(selectHeader,'selectionCheckbox');
            head.cells[0].replaceChildren(selectHeader); head.cells[0].classList.add('resource-table-selection');
            head.cells[0].scope = 'col';
            selectHeader.addEventListener('click', () => {
                const inputs = rowInputs(), checked = inputs.find(input => input.checked);
                if (multi) lifetime.select(selectHeader.checked ? inputs.map(input=>input.closest('tr')) : []);
                else (checked || inputs[0])?.click();
                syncSelection();
            });
        }
        if (selectable || batch) {
            table.addEventListener('click', () => queueMicrotask(syncSelection));
            table.addEventListener('change', syncSelection);
            syncSelection();
        }
        if (options.selectedItems && (selectable || batch)) lifetime.select(options.selectedItems);
        filters?.addEventListener('input', clearSelection); filters?.addEventListener('change', clearSelection);
        navigation.addEventListener('click', clearSelection); window.addEventListener('pageshow', event=>{if (event.persisted || !options.selectedItems) clearSelection();},{signal});

        const headers = [...head.cells];
        for (const column of definitions) column.index=headers.indexOf(column.header);
        const styledRows=new WeakSet();
        const decorate = row=>{
            if (styledRows.has(row) || row.parentNode.tagName!=='TBODY' || row.cells.length!==headers.length || row.querySelector('[colspan]')) return;
            styledRows.add(row);style(row,'bodyRow');
            style(row,'row',{item:row,index:row.sectionRowIndex,selected:!!row.querySelector('td:first-child input[type=checkbox]:checked')});
            if (selectable || batch) style(row.cells[0],'cell',{type:'selection',item:row});
            for (const {def,index,header} of definitions) {
                const cell=row.cells[index];
                if (!cell) continue;
                style(cell,'bodyCell');
                if (header.classList.contains('resource-table-selection')) continue;
                style(cell,'cell',{type:'data',item:row,column:columnByHeader.get(header)});
                if (['top','middle','bottom'].includes(def.verticalAlign)) cell.style.setProperty('vertical-align',def.verticalAlign,'important');
                if (def.cell && !cell.childElementCount) {
                    const content=def.cell(row,cell);
                    if (content!==undefined) cell.replaceChildren(content);
                }
                if (def.isRowHeader) cell.setAttribute('role','rowheader');
            }
        };
        const sortName = filters?.dataset.tableSortParam || 'sort';
        const sortField = filters instanceof HTMLFormElement ? filters.elements.namedItem(sortName) : null;
        const directionField = filters instanceof HTMLFormElement ? filters.elements.namedItem('direction') : null;
        const dedicated = headers.some(h=>h.dataset.tableSortAsc || h.dataset.tableSortDesc);
        const sortKey = ({dataset:d}) => d.tableOrder || d.tableSortKey ||
            (d.tableSortAsc==='oldest' ? 'date' : d.tableSortAsc?.replace(/_asc$/,'') || d.tableSortDesc);
        const separateDirection = h => !!directionField || h.dataset.tableSortAsc==='asc';
        const serverOrder = () => {
            const params = queryUrl.searchParams, order = [];
            const add = (name, direction) => {
                const header = name && headers.find(h => sortKey(h) === name);
                if (header && !order.some(item => item.header === header)) order.push({header, descending:direction === 'desc'});
            };
            if (dedicated) {
                const sort = sortField?.value || params.get(sortName);
                const current = headers.find(h=>(h.dataset.tableSortAsc || h.dataset.tableSortDesc) && (separateDirection(h)
                    ? h.dataset.tableSortKey===sort : [h.dataset.tableSortAsc,h.dataset.tableSortDesc].includes(sort)));
                if (current) add(sortKey(current),separateDirection(current)
                    ? directionField?.value || params.get('direction') : sort===current.dataset.tableSortDesc ? 'desc' : 'asc');
                else if (!sort) {
                    const initial = headers.find(h=>h.dataset.initialSort);
                    if (initial) add(sortKey(initial),initial.dataset.initialSort);
                }
            } else add(params.get(sortParam), params.get(directionParam));
            const extra = params.get(thenParam);
            if (order.length && extra && extra.length <= 160) {
                for (const term of extra.split(',',3)) {
                    if (/^[^:]+:(asc|desc)$/.test(term)) add(...term.split(':'));
                    if (order.length === 3) break;
                }
            }
            return order;
        };
        const sortedUrl = order => {
            const url = dedicated && filters instanceof HTMLFormElement
                ? retainOrder(new URL(filters.action || location.href,location.href)) : new URL(queryUrl);
            if (filters instanceof HTMLFormElement) new FormData(filters).forEach((value,name) => {
                if (typeof value === 'string') url.searchParams.set(name,value);
            });
            for (const name of [sortParam,directionParam,thenParam]) url.searchParams.delete(name);
            const direction = item => item.descending ? 'desc' : 'asc';
            if (dedicated) {
                url.searchParams.delete(sortName);
                url.searchParams.delete('direction');
            }
            if (order.length) {
                const first=order[0], h=first.header, d=h.dataset;
                if (!dedicated) {
                    url.searchParams.set(sortParam,d.tableOrder);
                    url.searchParams.set(directionParam,direction(first));
                } else if (separateDirection(h)) {
                    url.searchParams.set(sortName,d.tableSortKey);
                    url.searchParams.set('direction',direction(first));
                } else url.searchParams.set(sortName,first.descending ? d.tableSortDesc : d.tableSortAsc);
                if (order.length > 1) url.searchParams.set(thenParam,order.slice(1).map(item=>sortKey(item.header)+':'+direction(item)).join(','));
            }
            url.searchParams.set(pageParam,'0');
            return url;
        };
        for (const header of headers) {
            const direction = header.getAttribute('aria-sort');
            if (direction==='ascending' || direction==='descending') header.dataset.initialSort=direction==='ascending'?'asc':'desc';
        }
        const syncSortHeaders = () => headers.forEach(header => {
            header.scope = 'col';
            let link = header.querySelector('a[data-table-sort]');
            if (header.hasAttribute('data-table-sort-disabled')) return;
            if (header.dataset.tableOrder || header.dataset.tableSortAsc || header.dataset.tableSortDesc) {
                const order = serverOrder(), index = order.findIndex(item => item.header === header);
                const ascending = index >= 0 && !order[index].descending;
                header.setAttribute('aria-sort', index < 0 ? 'none' : ascending ? 'ascending' : 'descending');
                if (!link) {link=node('a');link.dataset.tableSort='';link.append(...header.childNodes);header.append(link);}
                if (!header.querySelector('.resource-table-sort-trigger') && (header.dataset.tableOrder || header.dataset.tableSortAsc && header.dataset.tableSortDesc)) {
                    const group=node('span','resource-table-sort-group'), trigger=node('button','resource-table-sort-trigger');
                    trigger.type='button';trigger.append(icon('sort'));trigger.setAttribute('aria-haspopup','menu');trigger.setAttribute('aria-expanded','false');
                    trigger.addEventListener('click',()=>openSortMenu(table,trigger,header,serverOrder(),next=>updateTable(sortedUrl(next)),3));
                    group.append(link,trigger);header.append(group);
                }
                const trigger=header.querySelector('.resource-table-sort-trigger');
                if (trigger) trigger.setAttribute('aria-label',l.sortOptions+' '+link.textContent.trim());
                if (index >= 0 && order.length > 1) link.dataset.priority=String(index+1);
                else delete link.dataset.priority;
                link.href=sortedUrl([{header,descending:ascending || !!header.dataset.tableSortDesc && !header.dataset.tableSortAsc}]).href;
            }
            styleHeader(table,header,header.getAttribute('aria-sort')==='none' || !link ? -1 : Number(link.dataset.priority || 1)-1,header.getAttribute('aria-sort')==='descending');
            if (!link) return;
            const ascending = header.getAttribute('aria-sort') !== 'ascending';
            const sortLabel = ascending ? l.sortAscending : l.sortDescending;
            if (sortLabel) link.setAttribute('aria-label',[header.textContent.trim(),link.dataset.priority].filter(Boolean).join(', ')+': '+sortLabel);
            if (link.classList.contains('resource-table-sort')) return;
            link.classList.add('resource-table-sort');
            const label = node('span'); label.append(...link.childNodes); link.append(label);
            if (!header.querySelector('.resource-table-sort-trigger')) link.append(icon('sort'));
            link.addEventListener('click', clearSelection);
        });
        syncSortHeaders();
        document.addEventListener('resource-table:query',()=>{
            queryUrl=new URL(location.href);syncSortHeaders();
            navigation.querySelectorAll('a[href]').forEach(link=>{link.href=retainOrder(new URL(link.href,location.href)).href;});
        },{signal});
        const errorRow = node('tr','resource-table-load-error'), errorCell = node('td','',l.loadError);
        let retryTarget=queryUrl;
        const retry = node('button','app-btn btn-neutral resource-table-retry',l.refresh);
        retry.type='button'; retry.addEventListener('click',()=>void updateTable(retryTarget));
        errorCell.append(retry);
        errorCell.colSpan = headers.length; errorCell.setAttribute('role','alert'); errorRow.append(errorCell);
        const updateTable = async (target, changeHistory = true, initialRequest) => {
            const url = new URL(target || queryUrl, location.href);
            if (url.origin !== location.origin) return;
            retryTarget=url;
            const current = ++version; request?.abort(); const currentRequest = initialRequest?.controller || new AbortController(); request=currentRequest;
            const timeout = setTimeout(()=>currentRequest.abort(),20000);
            clearSelection(); errorRow.remove();window.AppLoading?.begin(region);
            try {
                const requestHeaders = {Accept:'text/html'};
                if (fragment) requestHeaders['X-Requested-With']='XMLHttpRequest';
                const response = await (initialRequest?.response || fetch(url.href,{workspaceRead:true,credentials:'same-origin',cache:'no-store',headers:requestHeaders,signal:currentRequest.signal}));
                if(current !== version || !region.isConnected) return;
                if (!response) throw new Error('table');
                if(window.WorkspaceNavigation?.showDenial?.(response,region)){
                    if (fragment) {
                        for (const body of table.tBodies) body.replaceChildren();
                        renderPager();
                        tableHeading?.querySelector('.app-table-count')?.remove();
                        live.textContent='';
                        region.setAttribute('data-table-await-load','');
                    }
                    return;
                }
                if (!response.ok || response.redirected) throw new Error('table');
                const page = new DOMParser().parseFromString(await response.text(),'text/html');
                if (current !== version || !region.isConnected) return;
                const fresh = [...page.querySelectorAll('[data-resource-table]')].find(item=>item.dataset.resourceTable===region.dataset.resourceTable);
                const freshTable = fresh?.querySelector('table');
                let freshHeaders = [...(freshTable?.tHead?.rows[0]?.cells || [])];
                if (actionHeaders.length || previewOnly) freshHeaders = [null,...freshHeaders.filter(item=>!item.hasAttribute('data-table-actions-header'))];
                if (!freshTable?.tBodies[0] || freshHeaders.length !== headers.length) throw new Error('table');
                window.AppLoading?.end(region);
                [...table.tBodies].forEach((body,index)=>body.replaceChildren(...[...(freshTable.tBodies[index]?.childNodes || [])].map(child=>document.importNode(child,true))));
                if (fragment) {
                    region.removeAttribute('data-table-await-load');
                    const sortField=filters?.elements.namedItem('sort');
                    if (sortField && fresh.hasAttribute('data-table-sort')) sortField.value=fresh.dataset.tableSort;
                }
                noMatches = undefined;
                if (fresh.dataset.tablePageSize) region.dataset.tablePageSize = fresh.dataset.tablePageSize;
                region.querySelectorAll('.admin-register-count').forEach((summary,index)=>{
                    const updated=fresh.querySelectorAll('.admin-register-count')[index];
                    if(updated)summary.textContent=updated.textContent;
                });
                const freshFilters = fresh.querySelector('form:not([method="post"])') || [...page.querySelectorAll('[data-table-filter-for]')].find(item=>item.dataset.tableFilterFor===region.dataset.resourceTable);
                ['sort','direction','size'].forEach(name=>{
                    const input = filters?.querySelector('[name="'+name+'"]'), value = freshFilters?.querySelector('[name="'+name+'"]');
                    if (input && value) {input.value=value.value;window.refreshEnhancedSelects?.(filters);}
                });
                if (region.dataset.tableSyncQuery === 'true') {
                    // Keep existing controls, card links and their listeners mounted.
                    [...(filters?.elements || [])].forEach(input=>{
                        if (!input.name || ['submit','button'].includes(input.type)) return;
                        const source=freshFilters?.elements.namedItem(input.name);
                        if (source && 'value' in source) {
                            input.value=source.value;
                            ['placeholder','inputmode'].forEach(name=>{
                                if(source.hasAttribute(name))input.setAttribute(name,source.getAttribute(name));
                            });
                        }
                    });
                    filters?.querySelectorAll('[data-table-filter-label]').forEach(label=>{
                        const source=[...(freshFilters?.querySelectorAll('[data-table-filter-label]') || [])].find(item=>item.dataset.tableFilterLabel===label.dataset.tableFilterLabel);
                        if(source)label.textContent=source.textContent;
                    });
                    window.refreshEnhancedSelects?.(filters);
                    const heading=tableHeading, sourceHeading=fresh.querySelector('.app-table-titlebar :is(h1,h2,h3)');
                    if (heading && sourceHeading) {heading.replaceChildren(...[...sourceHeading.childNodes].map(child=>document.importNode(child,true)));scroller.setAttribute('aria-label',heading.textContent.trim());}
                    const states=[...page.querySelectorAll('[data-table-query-state-for]')].filter(item=>item.dataset.tableQueryStateFor===region.dataset.resourceTable);
                    document.querySelectorAll('[data-table-query-state-for]').forEach(state=>{
                        if (state.dataset.tableQueryStateFor!==region.dataset.resourceTable) return;
                        state.querySelectorAll('[data-table-query-value]').forEach(value=>{
                            const source=states.flatMap(item=>[...item.querySelectorAll('[data-table-query-value]')]).find(item=>item.dataset.tableQueryValue===value.dataset.tableQueryValue);
                            if(source)value.textContent=source.textContent;
                        });
                    });
                }
                headers.forEach((header,index)=>{
                    const source = freshHeaders[index], link = header.querySelector('[data-table-sort]'), freshLink = source?.querySelector('[data-table-sort]');
                    if(header.hasAttribute('data-table-order') && source?.hasAttribute('data-table-order')) {
                        header.dataset.tableOrder=source.dataset.tableOrder;
                        const name=source.textContent.trim();
                        nameColumn(header,name);
                        const handle=header.querySelector('.resource-column-handle');
                        if (handle) {
                            handle.title=(l.resizerTooltipText || l.resizeColumn || '')+' '+name;
                            handle.setAttribute('aria-label',handle.title);
                            header.querySelector('[role=slider]')?.setAttribute('aria-label',handle.title);
                        }
                        link?.querySelector(':scope > span')?.replaceChildren(...[...source.childNodes].map(child=>document.importNode(child,true)));
                    }
                    if (link && freshLink) {link.href=new URL(freshLink.getAttribute('href'),url).href;header.setAttribute('aria-sort',source.getAttribute('aria-sort') || 'none');}
                });
                const latestQuery = new URL(location.href).searchParams;
                if (region.dataset.tablePreservePageQuery === 'true') {
                    // Another table may have moved to a new page while this request was in flight.
                    for (const sibling of region.parentElement.querySelectorAll(':scope > [data-table-preserve-page-query="true"][data-table-page-param]')) {
                        const siblingPage = sibling.dataset.tablePageParam;
                        if (siblingPage === pageParam) continue;
                        const value = latestQuery.get(siblingPage);
                        if (value === null) url.searchParams.delete(siblingPage);
                        else url.searchParams.set(siblingPage,value);
                    }
                }
                latestQuery.forEach((value,name)=>{
                    if(isOrder(name) && name!==sortParam && name!==directionParam && name!==thenParam)url.searchParams.set(name,value);
                });
                const changedOrder = [sortParam,directionParam,thenParam,...(dedicated?[sortName,'direction']:[])].some(name=>queryUrl.searchParams.get(name)!==url.searchParams.get(name));
                queryUrl=url;
                syncSortHeaders();
                if (changedOrder) table.dispatchEvent(new CustomEvent('resource-table:sorting-change',{bubbles:true,detail:{order:serverOrder()}}));
                const freshPager = fresh.querySelector('[data-table-pagination]') || [...page.querySelectorAll('[data-table-pagination][data-table-for]')].find(item=>item.dataset.tableFor.split(' ').includes(region.dataset.resourceTable));
                renderPager(freshPager);
                if(changeHistory){history.replaceState(history.state,'',url.href);document.dispatchEvent(new Event('resource-table:query'));}
                syncCount(fresh);
                region.dispatchEvent(new CustomEvent('resource-table:updated',{bubbles:true}));
                // The row observer applies column preferences and selection to the replacement rows.
            } catch (error) {
                if(current===version && region.isConnected) {
                    window.AppLoading?.end(region);
                    table.tBodies[0].prepend(errorRow);
                }
            } finally {clearTimeout(timeout);if(current===version)window.AppLoading?.end(region);}
        };
        signal.addEventListener('abort',()=>{version++;request?.abort();window.AppLoading?.end(region);});
        window.addEventListener('pagehide',()=>{version++;request?.abort();window.AppLoading?.end(region);clearSelection();},{signal});
        window.addEventListener('pageshow',event=>{
            if (event.persisted && fragment && region.isConnected) void updateTable(location.href,false);
        },{signal});
        document.addEventListener('click',event=>{
            if(event.defaultPrevented || event.button!==0 || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey)return;
            const link=event.target.closest('a[data-table-query-for]');
            if(!link || link.dataset.tableQueryFor!==region.dataset.resourceTable || externalPaging)return;
            const target=new URL(link.href,location.href);
            if(target.origin!==location.origin || target.pathname!==queryUrl.pathname)return;
            event.preventDefault();
            if(link.dataset.tableQueryParam){
                const parameter=link.dataset.tableQueryParam;
                const url=new URL(queryUrl);
                if(filters?.tagName==='FORM')new FormData(filters).forEach((value,name)=>{if(typeof value==='string')url.searchParams.set(name,value);});
                url.searchParams.set(parameter,target.searchParams.get(parameter)||'');
                url.searchParams.set(pageParam,'0');void updateTable(url);
            }else void updateTable(target);
        },{signal});
        region.addEventListener('resource-table:refresh',event=>{if(!event.defaultPrevented && !externalPaging)void updateTable(queryUrl);},{signal});
        region.addEventListener('click',event=>{
            if(event.defaultPrevented || event.button!==0 || event.ctrlKey || event.metaKey || event.altKey)return;
            if (event.shiftKey) {
                const header = event.target.closest('a[data-table-sort]')?.closest('th[data-table-order],th[data-table-sort-asc]');
                if (!header) return;
                event.preventDefault();event.stopImmediatePropagation();
                const order = serverOrder(), item = order.find(entry=>entry.header===header);
                if (item) item.descending = !item.descending;
                else if (order.length < 3) order.push({header,descending:false});
                else return;
                void updateTable(sortedUrl(order));return;
            }
            const control=event.target.closest('[data-resource-refresh],a[data-table-sort],.resource-table-pagination a[href]');
            if(!control || control.disabled)return;
            event.preventDefault();event.stopImmediatePropagation();
            if(control.hasAttribute('data-resource-refresh'))region.dispatchEvent(new Event('resource-table:refresh',{bubbles:true,cancelable:true}));
            else if (region.dataset.tablePreservePageQuery === 'true' && control.matches('.resource-table-pagination a[href]')) {
                // On tabbed details the other table may have updated the shared URL since this pager was rendered.
                const url = new URL(location.href);
                url.searchParams.set(pageParam,new URL(control.href,location.href).searchParams.get(pageParam) || '0');
                void updateTable(url);
            } else void updateTable(control.href);
        },{capture:true,signal});
        if(filters?.tagName==='FORM')filters.addEventListener('submit',event=>{
            if(event.defaultPrevented || filters.method==='post')return;
            event.preventDefault();event.stopImmediatePropagation();
            const url=retainOrder(new URL(filters.action || queryUrl,location.href));
            new FormData(filters).forEach((value,name)=>{if(typeof value==='string')url.searchParams.set(name,value);});
            if (dedicated && (sortField?.value!==queryUrl.searchParams.get(sortName) && queryUrl.searchParams.has(sortName)
                || directionField && directionField.value!==queryUrl.searchParams.get('direction') && queryUrl.searchParams.has('direction'))) url.searchParams.delete(thenParam);
            url.searchParams.set(pageParam,'0');void updateTable(url);
        },{capture:true,signal});
        // Original forms and listeners remain attached when commands move into the menu.
        const menuCommands = [...actions.querySelectorAll(':scope > [data-table-command]')];
        if (menuCommands.length) actionMenu(actions,menuCommands,region.dataset.resourceTable,region,l);
        // This fallback searches only the bounded rows on this page; server filters remain authoritative.
        const searchVisibility = new WeakMap();
        let noMatches;
        const applySearch = () => {
            if (!search) {syncCount();return;}
            if(table.querySelector('.app-loading-row')){if(noMatches)noMatches.hidden=true;return;}
            const query = search.value.trim().toLocaleLowerCase();
            const rows = [...table.tBodies].flatMap(body => [...body.rows]).filter(row => row !== noMatches && !row.classList.contains('app-loading-row') && row.cells.length === headers.length && ![...row.cells].some(cell => cell.colSpan > 1));
            let visible = 0;
            rows.forEach(row => {
                if (!searchVisibility.has(row)) searchVisibility.set(row, row.hidden);
                const values = [...row.querySelectorAll('input:not([type="hidden"]):not([type="checkbox"]),select,textarea')].map(control => control.tagName === 'SELECT' ? [...control.selectedOptions].map(option => option.textContent).join(' ') : control.value);
                row.hidden = searchVisibility.get(row) || ![row.textContent, ...values].join(' ').toLocaleLowerCase().includes(query);
                if (!row.hidden) visible++;
            });
            const loading=!!table.querySelector('.app-loading-row');
            if (query && rows.length && !visible && !noMatches && !loading) {
                noMatches = node('tr', 'resource-table-no-matches');
                const cell = node('td');
                cell.colSpan = headers.length;
                cell.setAttribute('role', 'status');
                cell.append(node('span', 'resource-table-empty-message', l.noMatches));
                noMatches.append(cell);
                table.tBodies[0].append(noMatches);
            }
            if (noMatches) noMatches.hidden = loading || !query || !rows.length || visible > 0;
            syncCount();
            syncSelection();
        };
        search?.addEventListener('input', () => { clearSelection(); applySearch(); });
        const cells = new WeakMap();
        const originalCells = row => {
            if (!cells.has(row)) cells.set(row, [...row.cells]);
            return cells.get(row);
        };
        const lockedColumns = () => {
            const rows=[...table.rows].filter(row=>row.parentNode!==table.tHead);
            const hasGroupedCells=rows.some(row=>row.cells.length>1 && [...row.cells].some(cell=>cell.colSpan>1 || cell.rowSpan>1));
            return new Set(headers.flatMap((header, index) => hasGroupedCells || header.hasAttribute('data-table-identifier') || header.hasAttribute('data-table-column-locked') || index <= (selectable ? 1 : 0) || rows.some(row => originalCells(row)[index]?.querySelector('input,select,textarea')) ? [index] : []));
        };
        const key = (previewOnly ? 'resource-table:v2:' : 'resource-table:v1:') + (region.dataset.resourceTable || scroller.dataset.viewPositionKey || location.pathname + ':' + [...document.querySelectorAll('[data-resource-table]')].indexOf(region));
        const defaultOrder = headers.map((_, index) => index);
        const pinLimit=Math.max(0,headers.length-(selectable || batch ? 2 : 1));
        const pinCount=n=>Number.isInteger(n) ? Math.min(pinLimit,Math.max(0,n)) : 0;
        let settings = {hidden: [], compact: true, wrap: false, striped: false,
            sticky:pinCount(options.stickyColumns?.first), stickyEnd:pinCount(options.stickyColumns?.last), order: defaultOrder};
        try {
            const stored = showTools ? JSON.parse(localStorage.getItem(key)) : null;
            if (stored && Array.isArray(stored.hidden)) settings = {...settings, ...stored,
                hidden: stored.hidden.filter(n => Number.isInteger(n) && n >= 0 && n < headers.length),
                sticky: pinCount(stored.sticky),
                stickyEnd: pinCount(stored.stickyEnd),
                order: Array.isArray(stored.order) && stored.order.length === headers.length && new Set(stored.order).size === headers.length && stored.order.every(n => defaultOrder.includes(n)) ? stored.order : defaultOrder};
        } catch { /* Storage may be disabled. */ }
        const stickyOffsets = () => {
            scrollRegions.get(scroller)?.();
            if (!settings.sticky && !settings.stickyEnd && !head.querySelector('.resource-table-sticky')) return;
            const visible = [...head.cells].filter(cell => !cell.hidden);
            const offsets = new Map();
            // Leave room to scroll the unpinned columns, even with the details pane open.
            let room = scroller.clientWidth ? scroller.clientWidth - 96 : Infinity;
            const pin = (list,count,side) => {
                let offset = 0, edge;
                for (const cell of list.slice(0,count)) {
                    const width = cell.getBoundingClientRect().width;
                    if (width > room || offsets.has(cell) || offsets.size>=visible.length-1) break;
                    edge={side,offset};
                    offsets.set(cell,edge);
                    offset += width; room -= width;
                }
                if (edge) edge.edge=true;
            };
            pin(visible,settings.sticky && settings.sticky + (selectable || batch ? 1 : 0),'left');
            pin(visible.reverse(),settings.stickyEnd,'right');
            [...table.rows].forEach(row => {
                [...row.cells].forEach((cell,index) => {
                    const pin = !row.classList.contains('resource-table-groups') && row.cells.length===headers.length && cell.colSpan===1 && offsets.get(head.cells[index]);
                    if (!pin && !cell.classList.contains('resource-table-sticky')) return;
                    cell.classList.toggle('resource-table-sticky', !!pin);
                    cell.classList.toggle('resource-table-sticky-end', pin?.side === 'right');
                    cell.classList.toggle('resource-table-pin-edge',!!pin?.edge);
                    if (pin) cell.style.setProperty('--sticky-offset', pin.offset + 'px');
                    else cell.style.removeProperty('--sticky-offset');
                });
            });
        };
        if (table.dataset.tableSortMode === 'local') localSort(table);
        const columnsLayout = resizableColumns(table, headers, showTools && key, stickyOffsets, signal);
        const apply = () => {
            const locked = lockedColumns();
            settings.hidden = settings.hidden.filter(index => !locked.has(index));
            // Keep identifiers and editable columns in their original positions for page controllers.
            const movable = settings.order.filter(index => !locked.has(index));
            settings.order = defaultOrder.map(index => locked.has(index) ? index : movable.shift());
            region.classList.toggle('resource-table-compact', settings.compact); region.classList.toggle('resource-table-wrap-lines', settings.wrap);
            region.classList.toggle('resource-table-striped', settings.striped);
            [...table.rows].forEach(row => {
                if (row.classList.contains('resource-table-groups') || row.cells.length !== headers.length || [...row.cells].some(cell => cell.colSpan > 1)) return;
                decorate(row);
                const originals = originalCells(row), ordered = settings.order.map(index => originals[index]);
                originals.forEach((cell, index) => { cell.hidden = settings.hidden.includes(index); });
                if (ordered.some((cell, index) => row.cells[index] !== cell)) row.append(...ordered);
            });
            columnsLayout?.layout();
            stickyOffsets();
        };
        apply();
        syncCount();
        if (window.ResizeObserver) {const resizeObserver=new ResizeObserver(stickyOffsets);resizeObserver.observe(scroller);lifetime.observers.push(resizeObserver);}
        window.addEventListener('resize', stickyOffsets,{signal});
        const observer = new MutationObserver(() => { if(region.isConnected){apply(); applySearch(); syncSelection();} });
        [...table.tBodies].forEach(body => observer.observe(body, {childList:true, subtree:true}));
        lifetime.observers.push(observer);
        preferences.addEventListener('click', () => {
            const dialog = node('dialog', 'resource-table-preferences app-modal-panel');
            const title = node('h2', '', l.preferences); title.id = 'resource-table-preferences-title'; dialog.setAttribute('aria-labelledby', title.id);
            const top = node('div', 'resource-table-dialog-header'); const close = iconButton('close', l.close); top.append(title, close); dialog.append(top);
            const form = node('form'); form.method = 'dialog';
            const body = node('div', 'resource-table-dialog-body'); form.append(body);
            const check = (parent, text, checked, disabled = false) => { const label = node('label', 'resource-table-option'); const input = node('input'); input.type = 'checkbox'; input.checked = checked; input.disabled = disabled; label.append(input, document.createTextNode(text)); parent.append(label); return input; };
            const display = node('div', 'resource-table-display-options'); body.append(display);
            const radioGroup = (title, options, current, name) => {
                const group = node('fieldset'); group.append(node('legend', '', title)); display.append(group);
                if (name==='sticky' || name==='stickyEnd') group.className='resource-table-pin-options';
                return options.map(([value, text]) => {
                    const label = node('label', 'resource-table-option'), input = node('input');
                    input.type = 'radio'; input.name = name; input.value = value; input.checked = value === current;
                    label.append(input, document.createTextNode(text)); group.append(label); return input;
                });
            };
            const sizes = region.dataset.tablePageSizeOptions ? region.dataset.tablePageSizeOptions.split(' ').map(Number) : [10,30,50];
            const pageSize = region.dataset.tablePageSize ? radioGroup(l.pageSize, sizes.map(size => [size, size + ' ' + l.records.toLocaleLowerCase()]), Number(region.dataset.tablePageSize), 'pageSize') : [];
            const wrap = check(display, l.wrap, settings.wrap), striped = check(display, l.striped, settings.striped), compact = check(display, l.compact, settings.compact);
            const pinChoices=(one,two)=>Array.from({length:pinLimit+1},(_,n)=>[n,[l.none,one,two][n] || n+' '+(l.columnUnits || '')]);
            const sticky = radioGroup(l.sticky, pinChoices(l.firstColumn,l.firstTwoColumns), settings.sticky, 'sticky');
            const stickyEnd = radioGroup(l.stickyEnd, pinChoices(l.lastColumn,l.lastTwoColumns), settings.stickyEnd, 'stickyEnd');
            const resetWidths = columnsLayout?.resized && check(display, l.resetWidths, false);
            if (resetWidths) resetWidths.dataset.resetWidths = '';
            const locked = lockedColumns();
            const columns = locked.size < headers.length ? node('fieldset', 'resource-table-column-options') : null;
            const choices = [], order = [...settings.order];
            let dragged;
            const reorder = (source, target) => {
                if (locked.has(source) || locked.has(target) || source === target) return;
                const movable=order.filter(index=>!locked.has(index));
                const from=movable.indexOf(source), to=movable.indexOf(target);
                if(from<0 || to<0)return;
                movable.splice(to,0,...movable.splice(from,1));
                order.forEach((index,position)=>{if(!locked.has(index))order[position]=movable.shift();});
            };
            const renderColumns = () => {
                columns.querySelectorAll('.resource-table-column-option').forEach(item => item.remove());
                order.forEach(index => {
                    if (selectable && index === 0) return;
                    const item = node('div', 'resource-table-column-option'), handle = node('button', 'resource-table-drag', '⠿');
                    handle.type = 'button'; handle.disabled = locked.has(index); handle.draggable = !handle.disabled;
                    handle.setAttribute('aria-label', l.reorder + ' ' + headers[index].textContent.trim());
                    handle.title = l.reorder;
                    const move = target => {
                        if (locked.has(index) || locked.has(target) || index === target) return;
                        reorder(index,target); renderColumns();
                        columns.querySelector('[data-column="' + index + '"] button')?.focus();
                    };
                    handle.addEventListener('keydown', event => {
                        if (!['ArrowUp','ArrowDown'].includes(event.key)) return;
                        event.preventDefault(); const movable = order.filter(n => !locked.has(n));
                        const target = movable[movable.indexOf(index) + (event.key === 'ArrowUp' ? -1 : 1)];
                        if (target !== undefined) move(target);
                    });
                    handle.addEventListener('dragstart', event => { dragged = index; event.dataTransfer?.setData('text/plain', String(index)); });
                    item.addEventListener('dragover', event => { if (!locked.has(index)) event.preventDefault(); });
                    item.addEventListener('drop', event => { event.preventDefault(); if (dragged !== undefined) { reorder(dragged,index); renderColumns(); } dragged=undefined; });
                    item.dataset.column = index; item.append(handle); columns.append(item);
                    const checked = choices[index]?.checked ?? (locked.has(index) || !settings.hidden.includes(index));
                    choices[index] = check(item, headers[index].textContent.trim(), checked, locked.has(index));
                    choices[index].setAttribute('role','switch');
                });
            };
            if (columns) {
                columns.append(node('legend', '', l.columns));
                body.append(columns);
                renderColumns();
            }
            const footer = node('div', 'app-modal-actions resource-table-dialog-actions'); const cancel = node('button', 'app-btn btn-neutral', l.cancel); cancel.type = 'button'; const confirm = node('button', 'app-btn btn-neutral', l.confirm); confirm.type = 'submit'; footer.append(cancel, confirm); form.append(footer); dialog.append(form);
            document.body.append(dialog);
            const oldBodyOverflow = document.body.style.overflow, oldRootOverflow = document.documentElement.style.overflow;
            document.body.style.overflow = 'hidden'; document.documentElement.style.overflow = 'hidden';
            dialog.addEventListener('close', () => { document.body.style.overflow = oldBodyOverflow; document.documentElement.style.overflow = oldRootOverflow; dialog.remove(); preferences.focus(); });
            close.addEventListener('click', () => dialog.close()); cancel.addEventListener('click', () => dialog.close());
            form.addEventListener('submit', event => {
                event.preventDefault(); settings = {compact:compact.checked, wrap:wrap.checked, striped:striped.checked, sticky:Number(sticky.find(input => input.checked).value), stickyEnd:Number(stickyEnd.find(input => input.checked).value), order, hidden:choices.flatMap((choice,index) => choice && !choice.checked ? [index] : [])};
                if (resetWidths?.checked) columnsLayout.reset();
                clearSelection(); apply(); try { localStorage.setItem(key, JSON.stringify(settings)); } catch { /* Preferences still apply for this view. */ }
                dialog.close();
                const size = pageSize.find(input => input.checked)?.value;
                if (size && size !== region.dataset.tablePageSize) {
                    if(externalPaging){region.dataset.tablePageSize=size;region.dispatchEvent(new CustomEvent('resource-table:page-size',{detail:{size:Number(size)}}));}
                    else{const url = new URL(queryUrl); url.searchParams.set('size',size); url.searchParams.set(pageParam,'0'); void updateTable(url);}
                }
            });
            dialog.showModal(); close.focus();
        });
        if (showTools) window.ResourceSplitView?.init(region, {headers, originalCells, selectable:selectable || batch, labels:l, workspace, signal});
        if (fragment && region.hasAttribute('data-table-await-load')) void updateTable(queryUrl,false,window.WorkspaceNavigation?.takeTableRows?.(region));
    }
    // Each expandable row owns its request and its own pending, empty and retry rows.
    const treeByRegion=new WeakMap();
    const branchStatus=new WeakMap();
    const getLoadingStatus=row=>{
        if (!row) return 'pending';
        const region=row.closest('[data-resource-table]');
        if (region===row) return region.getAttribute('aria-busy')==='true' ? 'loading' :
            region.querySelector('.resource-table-load-error,[data-ui-loading-error]') ? 'error' : 'finished';
        return optionsByRegion.get(region)?.getLoadingStatus?.(row) || branchStatus.get(row) || 'pending';
    };
    function branchLoader(body, {pending, request, render, empty, error, changed, toggle, isChild, hasMore}) {
        const region=body.closest('[data-resource-table]');
        const options=optionsByRegion.get(region) || {};
        const expandedItems=()=>[...body.rows].filter(row=>row.dataset.expanded==='true');
        const setExpandedItems=items=>{
            if (!toggle) return;
            const key=lifetimes.get(region)?.trackBy || (row=>row.dataset.id);
            const keys=new Set(items.map(item=>item?.nodeType===1 ? key(item) : item));
            for (const row of [...body.rows]) {
                if (row.hidden || !row.isConnected || keys.has(key(row))===(row.dataset.expanded==='true')) continue;
                toggle(row);
            }
        };
        if (region) {
            treeByRegion.set(region,{expandedItems,setExpandedItems});
            if (options.expandableRows?.expandedItems) queueMicrotask(()=>setExpandedItems(options.expandableRows.expandedItems));
        }
        const announce=parent=>{
            const count=[...body.rows].filter(row=>isChild?.(row,parent)).length;
            const status=getLoadingStatus(parent);
            const counter=options.renderLoaderCounter?.({item:parent,count,loadingStatus:status,selected:!!parent.querySelector('input[type=checkbox]:checked')}) ?? count.toLocaleString(document.documentElement.lang || undefined);
            const more=[...body.rows].find(row=>hasMore?.(row,parent));
            const button=more?.querySelector('[data-table-load-more],[data-coa-load-more]');
            if (button) button.append(' (',counter,')');
            const label=options.labels?.childrenLoaded || labels().childrenLoaded;
            const live=region?.querySelector('.resource-table-tree-live');
            if (live && label) live.textContent=label+' '+count;
        };
        if (region && !region.querySelector('.resource-table-tree-live')) {
            const live=node('span','sr-only resource-table-tree-live');
            live.setAttribute('role','status');region.append(live);
        }
        const active = new Map();
        const reset = () => [...active.keys()].forEach(cancel);
        const finish = parent => {
            const task = active.get(parent);
            clearTimeout(task.timeout);
            active.delete(parent);
            if (!active.size) window.removeEventListener('pagehide',reset);
            parent.removeAttribute('aria-busy');
        };
        const cancel = parent => {
            const task = active.get(parent);
            if (!task) return;
            finish(parent);
            branchStatus.set(parent,task.prior);
            task.controller.abort();
            if (task.previous) task.anchor.replaceWith(task.previous);
            else task.anchor.remove();
        };
        const load = async (parent, page=0, previous) => {
            if (active.has(parent)) return;
            const controller = new AbortController(), anchor = pending(parent);
            const task = {controller, anchor, previous, prior:getLoadingStatus(parent), timeout:setTimeout(()=>controller.abort(),20000)};
            if (!active.size) window.addEventListener('pagehide',reset);
            active.set(parent,task);
            branchStatus.set(parent,'loading');
            parent.setAttribute('aria-busy','true');
            if (previous) previous.replaceWith(anchor);
            else parent.after(anchor);
            changed();
            const current = () => active.get(parent)===task && body.isConnected && parent.parentNode===body && anchor.parentNode===body;
            try {
                const result = await request(parent,page,controller.signal);
                if (!current()) return;
                if (controller.signal.aborted) throw new Error('timeout');
                const rows = render(parent,result);
                if (!rows.length && !page) anchor.replaceWith(empty(parent));
                else anchor.replaceWith(...rows);
                if (result?.denial) branchStatus.set(parent,'error');
                else {
                    parent.dataset.loaded='true';
                    branchStatus.set(parent,rows.some(row=>hasMore?.(row,parent)) ? 'pending' : 'finished');
                    if (isChild) announce(parent);
                }
            } catch {
                if (current()) {branchStatus.set(parent,'error');anchor.replaceWith(error(parent,page));}
            } finally {
                if (active.get(parent)===task) {
                    finish(parent);
                    if (body.isConnected) changed();
                }
            }
        };
        lifetimes.get(region)?.controller.signal.addEventListener('abort',reset);
        return {load,cancel,reset,getLoadingStatus};
    }
    window.ResourceTable = {branchLoader, configure, getLoadingStatus,
        setExpandedItems(region,items) {treeByRegion.get(region)?.setExpandedItems(items);},
        async submitEdit(region,key,commit) {
            const detail={key};
            const submit=optionsByRegion.get(region)?.submitEdit;
            const saved=await (submit ? submit(detail,commit) : commit());
            region.dispatchEvent(new CustomEvent('resource-table:edit-submit',{bubbles:true,detail}));
            return saved;
        },
        cancelEdit(region) {
            const event=new CustomEvent('resource-table:edit-cancel',{cancelable:true,bubbles:true});
            if (!region.dispatchEvent(event)) return false;
            return optionsByRegion.get(region)?.onEditCancel?.(event)!==false;
        },
        getState(region) {
            const state=lifetimes.get(region);
            if (!state) return;
            return {expandedItems:treeByRegion.get(region)?.expandedItems() || [],selectedItems:state.selectedItems(),trackBy:state.trackBy,range:{...state.range},
                columnDefinitions:state.columns.filter(c=>c.index>=0).map(({id,header})=>({id,header,visible:!header.hidden}))};
        },
        setSelectedItems(region,items) {lifetimes.get(region)?.select(items);},
        setPage: (region, state) => {
        if (region?.dataset.tablePaginationMode !== 'external') return;
        init(region);
        lifetimes.get(region)?.setPage({page:Math.max(0,Math.trunc(state.page)),hasNext:!!state.hasNext,loading:!!state.loading,totalItemsCount:state.totalItemsCount,pageSize:state.pageSize || Number(region.dataset.tablePageSize) || undefined,firstIndex:state.firstIndex,totalPages:Number.isFinite(state.totalPages)?Math.max(1,Math.min(10000,Math.trunc(state.totalPages))):0});
    }, refresh: control => {
        const region=control.closest('[data-resource-table]');if(!region)return false;
        region.dispatchEvent(new Event('resource-table:refresh',{bubbles:true,cancelable:true}));return true;
    }, init: root => {
        for (const [table,observer] of localSorts) if (!table.isConnected) {observer.disconnect();localSorts.delete(table);}
        for (const [region,observer] of summaryCounts) if (!region.isConnected) {observer.disconnect();summaryCounts.delete(region);}
        for (const [region,lifetime] of lifetimes) if (!region.isConnected) {
            lifetime.controller.abort(); lifetime.observers.forEach(observer=>observer.disconnect()); lifetimes.delete(region);
        }
        (root || document).querySelectorAll('[data-resource-table]').forEach(init);
        (root || document).querySelectorAll('[data-table-reload]').forEach(button=>{
            const region=button.closest('.erp-table-wrap, .report-page-actions');
            if (!region || button.closest('.resource-table-refresh')) return;
            const l=labels();
            if (l.refresh) {
                button.setAttribute('aria-label',l.refresh);
                button.title=l.refresh;
                button.replaceChildren(icon('refresh'));
            }
            mountRefresh(region,button,l);
        });
        (root || document).querySelectorAll('.erp-table-scroll').forEach(watchScroll);
        (root || document).querySelectorAll('.erp-table-wrap:not([data-resource-table]),[data-dashboard-widget]').forEach(initSummaryCount);
        (root || document).querySelectorAll('table[data-table-sort-mode="local"]').forEach(table => {
            if (localSorts.has(table) || !table.tHead?.rows.length) return;
            localSort(table);
            resizableColumns(table, [...table.tHead.rows[0].cells], null, () => {});
        });
        document.querySelectorAll('[data-table-pagination-used]').forEach(pager => pager.remove());
        document.querySelectorAll('[data-table-pagination-shell]').forEach(shell => {
            if (!shell.querySelector('[data-table-pagination]')) shell.remove();
        });
        document.querySelectorAll('[data-resource-header-source], .erp-panel-header').forEach(source => {
            if (!source.textContent.trim() && !source.querySelector('input,select,button,a,img')) source.hidden=true;
        });
        document.querySelectorAll('.erp-panel').forEach(panel => {
            const body=panel.querySelector(':scope > .erp-panel-body');
            if (!body) return;
            const visible=[...panel.children].filter(child=>!child.hidden && child!==body);
            if (!visible.length && body.children.length && [...body.children].every(child=>child.hasAttribute('data-resource-table'))) {
                panel.classList.add('resource-table-surface'); body.classList.add('resource-table-surface-body');
            }
        });
    }};
    onReady( () => window.ResourceTable.init());
})();
