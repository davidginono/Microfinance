(() => {
    'use strict';

    function init() {
        const workspace = document.querySelector('[data-client-details]');
        if (!workspace) return;
        const recordPath = location.pathname;
        let activePanel, pending;

        async function load(panel, url, updatePage = false) {
            pending?.abort();
            const request = new AbortController();
            pending = request;
            const region = panel.querySelector('[data-client-panel]');
            const current = () => pending === request && region.isConnected && !panel.hidden;
            window.AppLoading.end(region);
            region.replaceChildren();
            window.AppLoading.begin(region, {table: false, label: region.dataset.loading});
            try {
                const response = await fetch(url, {workspaceRead:true,
                    headers: {'X-Requested-With': 'XMLHttpRequest', Accept: 'text/html'},
                    credentials: 'same-origin', cache: 'no-store',
                    signal: AbortSignal.any([request.signal, AbortSignal.timeout(20000)])
                });
                if (!current() || window.WorkspaceNavigation.showDenial(response, region)) return;
                if (!response.ok || response.redirected) throw new Error('Panel unavailable');
                const html = await response.text();
                if (!current()) return;
                const content = new DOMParser().parseFromString(html, 'text/html').body.firstElementChild;
                if (content?.dataset.clientPanelContent !== panel.id) throw new Error('Unexpected panel');
                window.AppLoading.end(region);
                region.replaceChildren(content);
                if (updatePage) history.replaceState(history.state, '', url);
            } catch {
                if (current()) window.AppLoading.fail(region, {
                    label: region.dataset.loadError, retry: () => load(panel, url, updatePage)
                });
            } finally {
                if (pending === request) pending = null;
            }
        }

        function activate(panel) {
            if (!panel || activePanel === panel || location.pathname !== recordPath) return;
            pending?.abort();
            pending = null;
            const previous = activePanel?.querySelector('[data-client-panel]');
            if (previous) {
                window.AppLoading.end(previous);
                previous.replaceChildren();
            }
            activePanel = panel;
            const region = panel.querySelector('[data-client-panel]');
            if (!region || region.querySelector('[data-client-panel-content]')) return;
            const url = new URL(location.href);
            url.searchParams.set('detailTab', panel.id);
            void load(panel, url);
        }

        workspace.addEventListener('resource-details:activated', event => activate(event.target));
        workspace.addEventListener('click', event => {
            const link = event.target.closest('a[data-history-page]');
            if (!link || event.defaultPrevented || event.button !== 0 || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
            event.preventDefault();
            activePanel.focus({preventScroll: true});
            void load(activePanel, link.href, true);
        });
        activate(workspace.querySelector('[role="tabpanel"]:not([hidden])'));
    }
    window.WorkspaceNavigation.onReady(init);
})();
