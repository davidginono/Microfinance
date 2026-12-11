(() => {
    'use strict';
    const ready = window.WorkspaceNavigation?.onReady || (fn => document.addEventListener('DOMContentLoaded', fn, {once:true}));
    ready(() => document.querySelectorAll('[data-group-register]:not([data-group-ready])').forEach(region => {
        region.dataset.groupReady = 'true';
        const multi = region.dataset.tableSelection === 'multi';
        const selected = new Set();
        const commands = [...region.querySelectorAll('[data-group-command]')];
        const status = region.querySelector('[data-group-selection-status]');
        const clear = () => {
            selected.clear();
            region.querySelectorAll('[data-group-row]').forEach(row => {
                row.classList.remove('is-selected');
                row.querySelector('input[type="checkbox"]').checked = false;
            });
            commands.forEach(button => button.disabled = true);
            if (status) status.textContent = '';
        };
        region.addEventListener('click', event => {
            const row = event.target.closest('[data-group-row]');
            if (!row || event.target.closest('a,button,select,textarea,input:not([type="checkbox"])')) return;
            if (region.hasAttribute('data-group-open-on-row') && !event.target.closest('input,label') && event.target.closest('td')?.cellIndex !== 0) {
                if (event.button !== 0 || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey || window.getSelection()?.toString()) return;
                event.preventDefault();
                window.WorkspaceNavigation.navigate(row.dataset.target);
                return;
            }
            const add = !selected.has(row);
            if (!multi) clear();
            if (add) selected.add(row);
            else selected.delete(row);
            row.classList.toggle('is-selected', add);
            row.querySelector('input[type="checkbox"]').checked = add;
            const [first] = selected;
            commands.forEach(button => {
                button.disabled = button.dataset.groupCommand === 'assign'
                    ? !selected.size || [...selected].some(item => item.dataset.assignable !== 'true')
                    : selected.size !== 1 || (button.dataset.groupCommand === 'end' && first.dataset.active !== 'true');
            });
            if (status) status.textContent = [...selected].map(item => item.querySelector('[data-group-identity]').textContent).join(', ');
        });
        commands.forEach(button => button.addEventListener('click', () => {
            if (button.disabled || !selected.size) return;
            if (button.dataset.groupCommand === 'assign') {
                const url = new URL(button.dataset.target, location.href);
                selected.forEach(row => url.searchParams.append('clientId', row.dataset.groupRow));
                window.WorkspaceNavigation.navigate(url.pathname + url.search);
            } else {
                const [row] = selected;
                window.WorkspaceNavigation.navigate(row.dataset.target);
            }
        }));
        ['resource-table:reset','resource-table:updated'].forEach(type => region.addEventListener(type, clear));
        region.querySelectorAll('form[method="get"]').forEach(form => ['input','change','submit'].forEach(type => form.addEventListener(type, clear)));
        window.addEventListener('pageshow', clear);
        clear();
    }));
})();
