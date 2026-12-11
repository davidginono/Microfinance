(() => {
    'use strict';
    function init(root) {
        root.querySelectorAll('[data-asset-account]').forEach(select => {
            window.VoucherSelect.bind(select, {
                url: () => select.dataset.url,
                error: select.dataset.error,
                choice: item => ({value: item.id, label: item.code + ' ' + item.name}),
                changed: () => {}
            });
        });
        root.querySelectorAll('[data-asset-form]').forEach(form => {
            if (form.dataset.assetReady) return;
            form.dataset.assetReady = 'true';
            const basis = form.querySelector('[data-asset-basis]');
            const life = form.querySelector('[data-asset-life]');
            function update() {
                form.querySelectorAll('[data-asset-source]').forEach(group => {
                    group.hidden = group.dataset.assetSource !== basis.value;
                    group.querySelectorAll('input,select').forEach(field => { field.disabled = group.hidden; });
                });
                life.textContent = basis.value === 'OPENING' ? life.dataset.remaining : life.dataset.full;
            }
            basis.addEventListener('change', update);
            update();
        });
    }
    if (window.WorkspaceNavigation?.onReady) window.WorkspaceNavigation.onReady(() => init(document));
    else document.addEventListener('DOMContentLoaded', () => init(document), {once: true});
})();
