(() => {
    'use strict';
    const toolbar = document.querySelector('[data-voucher-export]');
    if (!toolbar) return;
    const paper = toolbar.querySelector('[data-voucher-paper]');
    const pdfLink = toolbar.querySelector('[data-download-action]');
    const printLink = toolbar.querySelector('[data-print-action]');
    const previews = document.querySelector('[data-strip-previews]');
    const library = new URL('browser-print.mjs', document.currentScript.src);
    let request;

    function sizedUrl(link, size) {
        const url = new URL(link.href);
        if (size === 'A4') url.searchParams.delete('paperSize');
        else url.searchParams.set('paperSize', size);
        return url.href;
    }

    async function preview(figure, signal) {
        if (figure.dataset.ready || signal.aborted) return;
        window.AppLoading?.begin(figure);
        let loading;
        const abort = () => { void loading?.destroy().catch(() => {}); };
        signal.addEventListener('abort', abort, {once: true});
        try {
            const response = await fetch(sizedUrl(pdfLink, figure.dataset.stripSize), {signal, redirect: 'error'});
            if (!response.ok || !response.headers.get('Content-Type')?.includes('application/pdf')) throw Error();
            const data = await response.arrayBuffer();
            const {loadPdf} = await import(library.href);
            signal.throwIfAborted();
            loading = await loadPdf(data);
            signal.throwIfAborted();
            const pdf = await loading.promise;
            const page = await pdf.getPage(1);
            signal.throwIfAborted();
            const viewport = page.getViewport({scale: 2.5});
            const placeholder = figure.querySelector('canvas');
            const canvas = placeholder.cloneNode(false);
            canvas.width = Math.ceil(viewport.width);
            canvas.height = Math.ceil(viewport.height);
            await page.render({canvasContext: canvas.getContext('2d'), viewport}).promise;
            signal.throwIfAborted();
            canvas.hidden = false;
            placeholder.replaceWith(canvas);
            figure.dataset.ready = 'true';
            if (pdf.numPages > 1) figure.querySelector('[data-strip-pages]').textContent =
                previews.dataset.page + ' 1 / ' + pdf.numPages;
        } catch (error) {
            if (!signal.aborted) window.AppLoading?.fail(figure, {
                label: previews.dataset.error, retry: () => preview(figure, signal)
            });
        } finally {
            signal.removeEventListener('abort', abort);
            await loading?.destroy();
            if (request?.signal === signal) window.AppLoading?.end(figure);
        }
    }

    function cancel() {
        request?.abort();
        request = null;
        previews.querySelectorAll('figure').forEach(figure => window.AppLoading?.end(figure));
    }

    function update() {
        const size = paper.value;
        pdfLink.href = sizedUrl(pdfLink, size);
        printLink.href = sizedUrl(printLink, size);
        previews.hidden = size === 'A4';
        if (previews.hidden) { cancel(); return; }
        if (request) return;
        request = new AbortController();
        const signal = request.signal;
        // Render in sequence so both previews also work with a single export permit.
        (async () => {
            for (const figure of previews.querySelectorAll('figure')) await preview(figure, signal);
        })();
    }

    paper.addEventListener('change', update);
    window.addEventListener('pagehide', cancel);
    window.addEventListener('pageshow', update);
    update();
})();
