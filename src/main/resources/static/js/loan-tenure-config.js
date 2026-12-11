(() => {
  'use strict';
  document.querySelectorAll('[data-tenure-config]').forEach(box => {
    const unit = box.querySelector('[data-tenure-unit]'), values = box.querySelector('[data-tenure-values]');
    const schedule=box.closest('form')?.elements.monthlyMinimum;
    const refresh = () => {
      const openEnded=schedule?.value==='true';
      box.hidden=openEnded;
      unit.disabled=openEnded;
      values.hidden = !unit.value;
      box.querySelector('[data-weekly-product-frequency]').hidden = unit.value !== 'WEEKS';
      values.querySelectorAll('input').forEach(input => {input.disabled = openEnded || !unit.value; input.max = unit.value === 'DAYS' ? '18250' : unit.value === 'YEARS' ? '50' : '600';});
    };
    schedule?.addEventListener('change',refresh);
    unit.addEventListener('change', refresh);
    refresh();
  });
})();
