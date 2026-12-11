(() => {
  'use strict';
  const ready = window.WorkspaceNavigation?.onReady || (callback => callback());
  ready(() => document.querySelectorAll('[data-tenure-config]').forEach(box => {
    if (box.dataset.tenureReady) return;
    box.dataset.tenureReady = 'true';
    const unit = box.querySelector('[data-tenure-unit]'), values = box.querySelector('[data-tenure-values]');
    const period = box.closest('form').querySelector('[data-open-frequency]');
    const schedule=box.closest('form')?.elements.monthlyMinimum;
    const refresh = () => {
      const openEnded=schedule?.value==='true';
      box.hidden=openEnded;
      period.hidden = !openEnded;
      period.querySelector('select').disabled = !openEnded;
      unit.disabled=openEnded;
      values.hidden = !unit.value;
      box.querySelector('[data-weekly-product-frequency]').hidden = unit.value !== 'WEEKS';
      box.querySelector('[data-biweekly-product-frequency]').hidden = unit.value !== 'BIWEEKS';
      values.querySelectorAll('input').forEach(input => {input.disabled = openEnded || !unit.value; input.max = unit.value === 'DAYS' ? '18250' : unit.value === 'YEARS' ? '50' : '600';});
    };
    schedule?.addEventListener('change',refresh);
    unit.addEventListener('change', refresh);
    refresh();
  }));
})();
