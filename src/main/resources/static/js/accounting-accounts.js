(() => {
    const register = document.getElementById('coa-register');
    if (!register) return;
    const inputs = () => Array.from(register.querySelectorAll('input[name="coa-selection"]'));
    const body = register.querySelector('tbody');
    const view = document.getElementById('coa-view'), create = document.getElementById('coa-create');
    const status = document.getElementById('coa-status');
    const history = document.getElementById('coa-history'), newVersion = document.getElementById('coa-new-version');
    const statusForm = document.getElementById('coa-status-form'), summary = document.getElementById('coa-selection-status');
    const selected = () => inputs().find(input => input.checked && !input.closest('tr').hidden)?.closest('[data-coa-row]');
    const update = () => {
        const row = selected();
        if (history) history.disabled = !row;
        if (newVersion) newVersion.disabled = !row;
        inputs().forEach(input => input.closest('tr').classList.toggle('coa-row-selected', input.checked));
        view.disabled = !row || row.dataset.heading !== 'true';
        view.textContent = row?.dataset.expanded === 'true' ? register.dataset.collapse : row?.dataset.family === 'true' ? view.dataset.accountsLabel : view.dataset.groupsLabel;
        if (create) {
            const mode = row?.dataset.group === 'true' ? 'group' : row?.dataset.posting === 'true' ? 'account' : null;
            create.disabled = !mode;
            create.textContent = mode ? create.dataset[mode + 'Label'] : create.dataset.emptyLabel;
            create.dataset.url = mode ? create.dataset[mode + 'Url'] : '';
        }
        if (status) {
            status.disabled = !row || row.dataset.lifecycle !== 'true';
            const action = row?.dataset.active === 'false' ? 'reactivate' : 'deactivate';
            status.textContent = status.dataset[action];
            if (row) { statusForm.action = statusForm.dataset.url + row.dataset.id + '/versions/new'; statusForm.elements.operation.value = action.toUpperCase(); }
            else statusForm.removeAttribute('action');
        }
        summary.textContent = row ? summary.dataset.selected + ' ' + row.querySelector('.coa-account-code').textContent.trim() + ' · ' + row.querySelector('[data-coa-name]').firstChild.textContent.trim() : summary.dataset.empty;
    };
    register.addEventListener('change', event => {
        const input = event.target;
        if (!input.matches('input[name="coa-selection"]')) return;
        if (input.checked) inputs().forEach(other => { if (other !== input) other.checked = false; });
        update();
    });
    body.addEventListener('click', event => {
        if (event.target.closest('a,button,input,label')) return;
        const row = event.target.closest('[data-coa-row]');
        if (!row) return;
        const input = row.querySelector('input[name="coa-selection"]');
        const checked = !input.checked; inputs().forEach(other => other.checked = false);
        input.checked = checked; input.focus(); update();
    });
    const reset = () => { inputs().forEach(input => input.checked = false); update(); };
    const refreshBranches = () => {
        const rows = new Map();
        Array.from(body.rows).forEach(row => {
            const parent = rows.get(row.dataset.treeParent);
            row.hidden = !!row.dataset.treeParent && (!parent || parent.hidden || parent.dataset.expanded !== 'true');
            if (row.dataset.id) rows.set(row.dataset.id, row);
            if (row.hidden && row.querySelector('input[name="coa-selection"]')) row.querySelector('input[name="coa-selection"]').checked = false;
        });
        update();
    };
    const branchMessage = (parent, text, retry) => {
        const row = document.createElement('tr');
        row.dataset.treeParent = parent.dataset.id; row.dataset.depth = Number(parent.dataset.depth || 0) + 1;
        const cell = row.insertCell(); cell.colSpan = register.querySelectorAll('thead th:not([hidden])').length || 8; cell.className = 'coa-tree-message';
        if(text){const message = document.createElement('span'); message.textContent = text; message.setAttribute('role', retry ? 'alert' : 'status'); cell.append(message);}
        if (retry) {
            const button = document.createElement('button'); button.type = 'button'; button.className = 'app-btn btn-neutral';
            button.dataset.coaRetry = ''; button.textContent = register.dataset.retry; cell.append(button);
        }
        return row;
    };
    const branches = window.ResourceTable.branchLoader(body, {
        changed:refreshBranches,
        toggle:row=>row.querySelector('.coa-tree-toggle')?.click(),
        isChild:(row,parent)=>row.dataset.treeParent===parent.dataset.id && row.hasAttribute('data-coa-row'),
        hasMore:(row,parent)=>row.dataset.treeParent===parent.dataset.id && row.hasAttribute('data-coa-more'),
        pending(parent) {
            const row=branchMessage(parent,'',false);
            const spinner=window.AppLoading?.status(register.dataset.loading);
            if (spinner) {spinner.classList.add('coa-branch-loading');row.cells[0].append(spinner);}
            return row;
        },
        empty:parent=>branchMessage(parent,register.dataset.emptyChildren,false),
        error(parent,page) {
            const row=branchMessage(parent,register.dataset.error,true);
            row.dataset.coaPage=page;
            return row;
        },
        async request(parent,page,signal) {
            const url = new URL(register.dataset.childrenUrl, location.href);
            url.searchParams.set('parentId', parent.dataset.id); url.searchParams.set('page', page);
            new FormData(register.querySelector('.coa-filters')).forEach((value, key) => { if (key !== 'parentId') url.searchParams.set(key, value); });
            const then='tableThen['+register.dataset.resourceTable+']';
            const extra=new URL(location.href).searchParams.get(then);
            if (extra) url.searchParams.set(then,extra);
            const response=await fetch(url,{workspaceRead:true,headers:{'X-Requested-With':'XMLHttpRequest'},signal});
            const denial=window.WorkspaceNavigation?.denial?.(response);
            if (denial) return {denial};
            if (!response.ok || response.redirected || response.headers.get('X-COA-Children') !== 'true') throw new Error('children');
            return {html:await response.text()};
        },
        render(parent,{denial,html}) {
            if (denial) {
                const row=branchMessage(parent,denial.message);
                window.WorkspaceNavigation.renderDenial(row.querySelector('span'),denial);
                return [row];
            }
            const fragment=document.createElement('tbody');fragment.innerHTML=html;
            const ancestorIds = new Set([parent.dataset.id]);
            let ancestor = parent;
            while (ancestor.dataset.treeParent) {
                ancestorIds.add(ancestor.dataset.treeParent);
                ancestor = Array.from(body.rows).find(row => row.dataset.id === ancestor.dataset.treeParent);
                if (!ancestor) break;
            }
            if (Array.from(fragment.rows).some(row => ancestorIds.has(row.dataset.id))) throw new Error('cycle');
            const children = Array.from(fragment.rows);
            children.forEach(row => {
                const existing = row.dataset.id && Array.from(body.rows).find(item => item.dataset.id === row.dataset.id);
                if (existing) {
                    let descendant = existing.nextElementSibling;
                    while (descendant && Number(descendant.dataset.depth || 0) > Number(existing.dataset.depth || 0)) {
                        const next = descendant.nextElementSibling; descendant.remove(); descendant = next;
                    }
                    existing.remove();
                }
                row.dataset.treeParent = parent.dataset.id; row.dataset.depth = Number(parent.dataset.depth || 0) + 1;
                row.querySelector('.coa-tree-code')?.style.setProperty('--coa-depth', row.dataset.depth);
            });
            return children;
        }
    });
    body.addEventListener('click', event => {
        const toggle = event.target.closest('.coa-tree-toggle');
        if (toggle) {
            const row = toggle.closest('[data-coa-row]');
            const expanded = toggle.getAttribute('aria-expanded') !== 'true';
            row.dataset.expanded = String(expanded); toggle.setAttribute('aria-expanded', String(expanded));
            register.dispatchEvent(new CustomEvent('resource-table:expand',{bubbles:true,detail:{row,expanded}}));
            const label = expanded ? register.dataset.collapse : register.dataset.expand;
            toggle.setAttribute('aria-label', label + ' ' + row.querySelector('.coa-account-code').textContent); toggle.title = label;
            refreshBranches();
            if (!expanded) {
                branches.cancel(row);
                for (const child of [...body.rows]) if (child.hidden) branches.cancel(child);
            }
            if (expanded && row.dataset.loaded !== 'true' && !Array.from(body.rows).some(child => child.dataset.treeParent === row.dataset.id)) branches.load(row);
        }
        const more = event.target.closest('[data-coa-load-more],[data-coa-retry]');
        if (more) {
            const placeholder = more.closest('tr'), parent = Array.from(body.rows).find(row => row.dataset.id === placeholder.dataset.treeParent);
            if (parent) branches.load(parent, Number(placeholder.dataset.coaMore || placeholder.dataset.coaPage || 0), placeholder);
        }
    });
    register.querySelector('.coa-filters').addEventListener('change', reset);
    register.querySelector('.coa-filters').addEventListener('input', reset);
    view.addEventListener('click', () => {
        const row = selected(); if (!row || view.disabled) return;
        row.querySelector('.coa-tree-toggle')?.click();
    });
    create?.addEventListener('click', () => {
        const row = selected(); if (!row || create.disabled) return;
        const url = new URL(create.dataset.url, location.href); url.searchParams.set('parentId', row.dataset.id); window.WorkspaceNavigation.navigate(url.href);
    });
    statusForm?.addEventListener('submit', event => { if (!selected() || status.disabled) event.preventDefault(); else status.disabled = true; });
    history?.addEventListener('click', () => { const row = selected(); if (row) window.WorkspaceNavigation.navigate(history.dataset.url + row.dataset.id + '/history'); });
    newVersion?.addEventListener('click', () => { const row = selected(); if (row) window.WorkspaceNavigation.navigate(newVersion.dataset.url + row.dataset.id + '/versions/new'); });
    window.addEventListener('pageshow', reset);
    register.addEventListener('resource-table:reset',reset);
    register.addEventListener('resource-table:updated',reset);
    reset();
})();
