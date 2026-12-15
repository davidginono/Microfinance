(() => {
    'use strict';

    function init() {
        const workspace = document.querySelector('[data-bank-report]');
        let current = workspace?.querySelector('[data-bank-preview]');
        if (!current || !window.AppLoading || !AbortSignal.any || !AbortSignal.timeout) return;

        const exports = workspace.querySelectorAll('[data-bank-export]');
        const lock = busy => exports.forEach(link => { link.inert = busy; });
        let pending;
        // Pin the generated cutoff before the first drill-down, including browser Back.
        history.replaceState({...history.state, bankPreview: true}, '', current.dataset.url);
        let rendered = location.href;

        function cancel() {
            pending?.abort();
            pending = null;
            window.AppLoading.end(current);
            lock(false);
        }

        async function show(url, push) {
            cancel();
            if (url === rendered) return;
            const request = new AbortController();
            pending = request;
            lock(true);
            window.AppLoading.begin(current, {table: false, size: 'large', label: workspace.dataset.loading});
            try {
                const response = await fetch(url, {workspaceRead:true,
                    credentials: 'same-origin', cache: 'no-store',
                    headers: {'X-Statement-Fragment': 'report'},
                    signal: AbortSignal.any([request.signal, AbortSignal.timeout(20000)])
                });
                if (request.signal.aborted || !workspace.isConnected) return;
                if (window.WorkspaceNavigation?.showDenial?.(response,current)) return;
                if (!response.ok || response.redirected) throw new Error('Report unavailable');
                const html = new DOMParser().parseFromString(await response.text(), 'text/html');
                const next = html.querySelector('[data-bank-preview]');
                if (!next?.dataset.url || !next.querySelector('.reference-table')) throw new Error('Missing preview');
                if (request.signal.aborted || !workspace.isConnected) return;

                const batch = current.dataset.batch;
                window.AppLoading.end(current);
                current.replaceWith(next);
                current = next;
                for (const link of exports) {
                    link.href = next.dataset.exportBase + '/' + link.dataset.bankExport + next.dataset.query;
                }
                if (push) history.pushState({...history.state, bankPreview: true}, '', next.dataset.url);
                rendered = location.href;
                const source = batch && !next.dataset.batch && next.querySelector('[data-bank-id="' + batch + '"]');
                (source || next.querySelector('[role="region"]'))?.focus();
            } catch (error) {
                if (request.signal.aborted) return;
                window.AppLoading.fail(current, {label: workspace.dataset.error, retry: () => show(url, push)});
            } finally {
                if (pending === request) {
                    pending = null;
                    lock(false);
                }
            }
        }

        workspace.addEventListener('click', event => {
            const link = event.target.closest('a[data-bank-link]');
            if (!link || event.defaultPrevented || event.button !== 0 || event.ctrlKey || event.metaKey ||
                event.shiftKey || event.altKey || link.origin !== location.origin) return;
            event.preventDefault();
            void show(link.href, true);
        });
        window.addEventListener('popstate', event => {
            if (event.state?.bankPreview) void show(location.href, false);
        });
        window.addEventListener('pagehide', cancel);
    }

    if (window.WorkspaceNavigation) window.WorkspaceNavigation.onReady(init);
    else if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', init, {once: true});
    else init();
})();
