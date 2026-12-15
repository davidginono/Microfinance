(() => {
    'use strict';

    function init() {
        const workspace = document.querySelector('[data-penalty-tabs]');
        if (!workspace) return;
        const tablist = workspace.querySelector('[role="tablist"]');
        const tabs = [...tablist.querySelectorAll('[role="tab"]')];
        const panel = workspace.querySelector('[role="tabpanel"]');
        let pending;

        function select(tab) {
            for (const item of tabs) {
                item.setAttribute('aria-selected', String(item === tab));
                item.tabIndex = item === tab ? 0 : -1;
            }
            panel.setAttribute('aria-labelledby', tab.id);
        }

        async function load(tab, url) {
            pending?.abort();
            const request = new AbortController();
            pending = request;
            select(tab);
            window.AppLoading.end(panel);
            panel.replaceChildren();
            window.ResourceTable.init(panel);
            window.AppLoading.begin(panel, {table: false, size: 'large'});
            try {
                const response = await fetch(url, {workspaceRead:true,
                    headers: {'X-Penalty-Fragment': 'register'},
                    credentials: 'same-origin', cache: 'no-store',
                    signal: AbortSignal.any([request.signal, AbortSignal.timeout(20000)])
                });
                if (request.signal.aborted || !panel.isConnected) return;
                if (window.WorkspaceNavigation.showDenial(response, panel)) return;
                if (!response.ok || response.redirected) throw new Error('Register unavailable');
                const fragment = new DOMParser().parseFromString(await response.text(), 'text/html');
                const register = fragment.body.firstElementChild;
                if (request.signal.aborted || !panel.isConnected) return;
                if (register?.dataset.penaltyRegister !== tab.dataset.tab) throw new Error('Unexpected register');
                window.AppLoading.end(panel);
                panel.replaceChildren(register);
                window.ResourceTable.init(panel);
            } catch (error) {
                if (!request.signal.aborted && panel.isConnected) {
                    window.AppLoading.fail(panel, {label: workspace.dataset.loadError, retry: () => load(tab, url)});
                }
            } finally {
                if (pending === request) pending = null;
            }
        }

        function activate(tab) {
            if (tab.getAttribute('aria-selected') === 'true') return;
            history.pushState(history.state, '', tab.href);
            void load(tab, tab.href);
        }

        tablist.addEventListener('click', event => {
            const tab = event.target.closest('[role="tab"]');
            if (!tab || event.defaultPrevented || event.button !== 0 || event.ctrlKey || event.metaKey || event.altKey || event.shiftKey) return;
            event.preventDefault();
            activate(tab);
        });
        tablist.addEventListener('keydown', event => {
            const index = tabs.indexOf(event.target);
            if (index < 0) return;
            let next;
            switch (event.key) {
                case 'ArrowRight': next = tabs[(index + 1) % tabs.length]; break;
                case 'ArrowLeft': next = tabs[(index + tabs.length - 1) % tabs.length]; break;
                case 'Home': next = tabs[0]; break;
                case 'End': next = tabs[tabs.length - 1]; break;
                case ' ': next = tabs[index]; break;
                default: return;
            }
            event.preventDefault();
            next.focus();
            activate(next);
        });

        panel.addEventListener('resource-table:selection-change', event => {
            const link = event.detail.rows[0]?.querySelector('.resource-table-id-link');
            const status = panel.querySelector('[data-selection-status]');
            panel.querySelector('[data-penalty-details]').disabled = !link;
            status.textContent = link ? status.dataset.selected + ' ' + link.textContent : status.dataset.empty;
        });
        panel.addEventListener('click', event => {
            const button = event.target.closest('[data-penalty-details]');
            if (!button || button.disabled) return;
            const register = button.closest('[data-resource-table]');
            const [row] = window.ResourceTable.getState(register).selectedItems;
            row?.querySelector('.resource-table-id-link')?.click();
        });

        function restore() {
            const key = new URL(location.href).searchParams.get('tab') || 'ELIGIBLE';
            const tab = tabs.find(item => item.dataset.tab === key);
            if (tab) void load(tab, location.href);
        }
        window.addEventListener('popstate', restore);
        window.addEventListener('pagehide', () => pending?.abort());
        window.addEventListener('pageshow', event => { if (event.persisted) restore(); });
        select(tablist.querySelector('[aria-selected="true"]'));
    }

    window.WorkspaceNavigation.onReady(init);
})();
