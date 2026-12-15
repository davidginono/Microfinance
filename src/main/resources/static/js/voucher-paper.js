(() => {
    'use strict';
    const toolbar = document.querySelector('[data-voucher-export]');
    if (!toolbar) return;
    const paper = toolbar.querySelector('[data-voucher-paper]');
    const pdfLink = toolbar.querySelector('[data-download-action]');
    const printLink = toolbar.querySelector('[data-print-action]');
    const region = document.querySelector('[data-voucher-preview]');
    const pages = region.querySelector('[data-voucher-preview-pages]');
    const pager = pages.parentElement;
    const previous = pager.querySelector('[data-preview-previous]');
    const next = pager.querySelector('[data-preview-next]');
    const library = new URL('browser-print.mjs', document.currentScript.src);
    let request;

    function sizedUrl(link, size) {
        const url = new URL(link.href);
        if (size === 'A4') url.searchParams.delete('paperSize');
        else url.searchParams.set('paperSize', size);
        return url.href;
    }

    async function preview(number) {
        const current = request;
        const {signal} = current.controller;
        previous.disabled = next.disabled = true;
        window.AppLoading?.begin(region);
        try {
            const {loadPdf, renderPrintPage} = await import(library.href);
            if (!current.pdf) {
                const response = await fetch(pdfLink.href, {signal, redirect: 'error'});
                if (signal.aborted || window.WorkspaceNavigation?.showDenial?.(response, region)) return;
                if (!response.ok || !response.headers.get('Content-Type')?.includes('application/pdf')) throw Error();
                const data = await response.arrayBuffer();
                signal.throwIfAborted();
                current.loading = await loadPdf(data);
                if (signal.aborted) return await current.loading.destroy();
                current.pdf = await current.loading.promise;
            }
            const page = await current.pdf.getPage(number);
            signal.throwIfAborted();
            const placeholder = region.querySelector('canvas');
            const canvas = placeholder.cloneNode(false);
            current.renderTask = renderPrintPage(page, canvas);
            await current.renderTask.promise;
            current.renderTask = null;
            page.cleanup();
            signal.throwIfAborted();
            canvas.hidden = false;
            placeholder.replaceWith(canvas);
            current.number = number;
            pager.hidden = current.pdf.numPages === 1;
            previous.disabled = number === 1;
            next.disabled = number === current.pdf.numPages;
            pages.textContent = region.dataset.page + ' ' + number + ' / ' + current.pdf.numPages;
        } catch (error) {
            if (!signal.aborted) window.AppLoading?.fail(region, {
                label: region.dataset.error, retry: update
            });
        } finally {
            if (!signal.aborted) window.AppLoading?.end(region);
        }
    }

    function cancel() {
        request?.controller.abort();
        request?.renderTask?.cancel();
        void request?.loading?.destroy().catch(() => {});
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
        pager.hidden = true;
        region.dataset.size = size;
        region.querySelector('figcaption').textContent = paper.selectedOptions[0].textContent;
        request = {controller: new AbortController()};
        void preview(1);
    }

    paper.addEventListener('change', update);
    previous.addEventListener('click', () => preview(request.number - 1));
    next.addEventListener('click', () => preview(request.number + 1));
    window.addEventListener('pagehide', cancel);
    window.addEventListener('pageshow', event => { if (event.persisted) update(); });
    if (window.WorkspaceNavigation?.onReady) window.WorkspaceNavigation.onReady(update);
    else update();
})();
