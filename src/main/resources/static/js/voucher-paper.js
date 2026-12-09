(() => {
    'use strict';
    const toolbar = document.querySelector('[data-voucher-export]');
    if (!toolbar) return;
    const paper = toolbar.querySelector('[data-voucher-paper]');
    const pdfLink = toolbar.querySelector('[data-download-action]');
    const printLink = toolbar.querySelector('[data-print-action]');
    const standard = document.querySelector('[data-voucher-a4]');
    const strip = document.querySelector('[data-strip-preview]');
    const pages = strip.querySelector('[data-strip-pages]');
    const library = new URL('browser-print.mjs', document.currentScript.src);
    let request;

    function sizedUrl(link, size) {
        const url = new URL(link.href);
        if (size === 'A4') url.searchParams.delete('paperSize');
        else url.searchParams.set('paperSize', size);
        return url.href;
    }

    async function preview(url, signal) {
        window.AppLoading?.begin(strip);
        let loading, renderTask;
        const cancelRender = () => renderTask?.cancel();
        signal.addEventListener('abort', cancelRender, {once: true});
        try {
            const response = await fetch(url, {signal, redirect: 'error'});
            if (signal.aborted || window.WorkspaceNavigation?.showDenial?.(response,strip)) return;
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
            const placeholder = strip.querySelector('canvas');
            const canvas = placeholder.cloneNode(false);
            canvas.width = Math.ceil(viewport.width);
            canvas.height = Math.ceil(viewport.height);
            renderTask = page.render({canvasContext: canvas.getContext('2d'), viewport});
            await renderTask.promise;
            signal.throwIfAborted();
            canvas.hidden = false;
            placeholder.replaceWith(canvas);
            if (pdf.numPages > 1) pages.textContent = strip.dataset.page + ' 1 / ' + pdf.numPages;
        } catch (error) {
            if (!signal.aborted) window.AppLoading?.fail(strip, {
                label: strip.dataset.error, retry: update
            });
        } finally {
            signal.removeEventListener('abort', cancelRender);
            if (request?.signal === signal) {
                window.AppLoading?.end(strip);
                request = null;
            }
            await loading?.destroy();
        }
    }

    function cancel() {
        request?.abort();
        request = null;
        window.AppLoading?.end(strip);
    }

    function update() {
        cancel();
        const size = paper.value;
        pdfLink.href = sizedUrl(pdfLink, size);
        printLink.href = sizedUrl(printLink, size);
        standard.hidden = size !== 'A4';
        strip.hidden = !standard.hidden;
        strip.querySelector('canvas').hidden = true;
        pages.textContent = '';
        if (strip.hidden) return;
        strip.dataset.size = size;
        strip.querySelector('figcaption').textContent = paper.selectedOptions[0].textContent;
        request = new AbortController();
        void preview(pdfLink.href, request.signal);
    }

    paper.addEventListener('change', update);
    window.addEventListener('pagehide', cancel);
    window.addEventListener('pageshow', event => { if (event.persisted) update(); });
    update();
})();
