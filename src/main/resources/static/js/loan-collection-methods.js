(() => {
  function init() {
    document.querySelectorAll('[data-loan-collection-methods]').forEach(area => {
      if (area.dataset.collectionBound) return;
      area.dataset.collectionBound = 'true';
      const form = area.closest('form');
      const product = form.elements.productId;
      let current;
      const render = rules => {
        for (const row of area.querySelectorAll('[data-collection-kind]')) {
          const select = row.querySelector('select'), value = rules[row.dataset.collectionKind];
          const fixed = value === 'DEDUCT' || value === 'LATER';
          row.hidden = !value;
          select.hidden = fixed;
          select.disabled = fixed || !value;
          const output = row.querySelector('output');
          output.hidden = !fixed;
          if (fixed) output.textContent = [...select.options].find(option => option.value === value)?.textContent || '';
          for (const option of select.options) {
            option.disabled = option.value === 'UPFRONT' && value !== 'UPFRONT';
          }
          if (select.selectedOptions[0]?.disabled) select.value = '';
        }
        area.hidden = Object.keys(rules).length === 0;
      };
      async function refresh() {
        current?.abort();
        if (form.elements.loanFor?.value === 'GROUP' || form.elements.topUpSourceLoanId?.value) { render({}); return; }
        if (form.elements.loanMode?.value === 'CUSTOM') {
          render({ APPLICATION: 'CHOICE', PROCESSING: 'CHOICE', INSURANCE: 'CHOICE' });
          return;
        }
        if (!product?.value) { render({}); return; }
        const request = new AbortController();
        current = request;
        const url = new URL(area.dataset.optionsUrl, location.href);
        url.searchParams.set('product', product.value);
        if (form.elements.applicationDate?.value) url.searchParams.set('date', form.elements.applicationDate.value);
        try {
          const response = await fetch(url, {workspaceRead:true, credentials: 'same-origin', cache: 'no-store', signal: request.signal });
          if (window.WorkspaceNavigation?.showDenial?.(response,form)) return;
          if (response.ok && !response.redirected) render(await response.json());
        } catch (error) {
          if (error.name !== 'AbortError') render({});
        }
      }
      form.addEventListener('change', event => {
        if (['productId','loanFor','loanMode','applicationDate'].includes(event.target.name)) refresh();
      });
      refresh();
    });
  }
  if (window.WorkspaceNavigation?.onReady) window.WorkspaceNavigation.onReady(init);
  else if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', init, { once: true });
  else init();
})();
