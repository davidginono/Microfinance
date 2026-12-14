(() => {
    'use strict';
    const toolbar = document.querySelector('[data-voucher-export]');
    if (!toolbar) return;
    const paper = toolbar.querySelector('[data-voucher-paper]');
    const pdfLink = toolbar.querySelector('[data-download-action]');
    const printLink = toolbar.querySelector('[data-print-action]');
    const region = document.querySelector('[data-voucher-preview]');
    const pages = region.querySelector('[data-voucher-preview-pages]');
    const library = new URL('browser-print.mjs', document.currentScript.src);
    let request;

    function sizedUrl(link, size) {
        const url = new URL(link.href);
        if (size === 'A4') url.searchParams.delete('paperSize');
        else url.searchParams.set('paperSize', size);
        return url.href;
    }

    async function preview(url, signal) {
        window.AppLoading?.begin(region);
        let loading, renderTask;
        const cancelRender = () => renderTask?.cancel();
        signal.addEventListener('abort', cancelRender, {once: true});
        try {
            const response = await fetch(url, {signal, redirect: 'error'});
            if (signal.aborted || window.WorkspaceNavigation?.showDenial?.(response, region)) return;
            if (!response.ok || !response.headers.get('Content-Type')?.includes('application/pdf')) throw Error();
            const data = await response.arrayBuffer();
            const {loadPdf} = await import(library.href);
            signal.throwIfAborted();
            loading = await loadPdf(data);
            const pdf = await loading.promise;
            signal.throwIfAborted();
            const page = await pdf.getPage(1);
            signal.throwIfAborted();
            const viewport = page.getViewport({scale: 2.5});
            const placeholder = region.querySelector('canvas');
            const canvas = placeholder.cloneNode(false);
            canvas.width = Math.ceil(viewport.width);
            canvas.height = Math.ceil(viewport.height);
            renderTask = page.render({canvasContext: canvas.getContext('2d'), viewport});
            await renderTask.promise;
            signal.throwIfAborted();
            canvas.hidden = false;
            placeholder.replaceWith(canvas);
            if (pdf.numPages > 1) pages.textContent = region.dataset.page + ' 1 / ' + pdf.numPages;
        } catch (error) {
            if (!signal.aborted) window.AppLoading?.fail(region, {
                label: region.dataset.error, retry: update
            });
        } finally {
            signal.removeEventListener('abort', cancelRender);
            if (request?.signal === signal) {
                window.AppLoading?.end(region);
                request = null;
            }
            await loading?.destroy();
        }
    }

    function cancel() {
        request?.abort();
        request = null;
        window.AppLoading?.end(region);
    }

    function update() {
        cancel();
        const size = paper.value;
        pdfLink.href = sizedUrl(pdfLink, size);
        printLink.href = sizedUrl(printLink, size);
        region.hidden = false;
        region.querySelector('canvas').hidden = true;
        pages.textContent = '';
        region.dataset.size = size;
        region.querySelector('figcaption').textContent = paper.selectedOptions[0].textContent;
        request = new AbortController();
        void preview(pdfLink.href, request.signal);
    }

    paper.addEventListener('change', update);
    window.addEventListener('pagehide', cancel);
    window.addEventListener('pageshow', event => { if (event.persisted) update(); });
    if (window.WorkspaceNavigation?.onReady) window.WorkspaceNavigation.onReady(update);
    else update();
})();
