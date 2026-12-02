(() => {
    'use strict';

    const init = () => {
        const form = document.querySelector('[data-opening-form]');
        if (!form || form.dataset.openingReady) return;
        form.dataset.openingReady = 'true';
        const rows = form.querySelector('[data-opening-rows]');
        const add = form.querySelector('[data-add-opening-row]');
        const template = form.querySelector('[data-opening-row-template]');
        const maxRows = Number(form.dataset.maxRows);
        let nextId = rows.children.length;

        const bindAccount = row => window.VoucherSelect.bind(row.querySelector('select'), {
            url: () => form.dataset.accountUrl,
            choice: item => ({value: item.code, label: item.label}),
            error: form.dataset.accountError
        });
        const updateButtons = () => {
            add.disabled = rows.children.length >= maxRows;
            rows.querySelectorAll('[data-remove-opening-row]').forEach(button => {
                button.disabled = rows.children.length === 1;
            });
        };
        const focusAccount = row => (row.querySelector('.neo-select-button') || row.querySelector('select')).focus();
        const notifyChange = () => form.dispatchEvent(new Event('input', {bubbles: true}));

        Array.from(rows.children).forEach(bindAccount);
        updateButtons();
        add.addEventListener('click', () => {
            if (rows.children.length >= maxRows) return;
            const row = template.content.firstElementChild.cloneNode(true);
            const id = `opening-account-${nextId++}`;
            row.querySelector('select').id = id;
            row.querySelector('label').htmlFor = id;
            rows.append(row);
            bindAccount(row);
            updateButtons();
            focusAccount(row);
            notifyChange();
        });
        rows.addEventListener('click', event => {
            const button = event.target.closest('[data-remove-opening-row]');
            if (!button || rows.children.length <= 1) return;
            const row = button.closest('[data-opening-row]');
            const neighbor = row.nextElementSibling || row.previousElementSibling;
            row.remove();
            updateButtons();
            focusAccount(neighbor);
            notifyChange();
        });
        form.addEventListener('formdata', event => {
            // Keep large openings within the servlet's form parameter limit.
            const data = event.formData;
            const debits = data.getAll('openingDebit');
            const credits = data.getAll('openingCredit');
            const lines = data.getAll('openingCode').map((code, index) => ({
                code, debit: debits[index], credit: credits[index]
            }));
            ['openingCode', 'openingDebit', 'openingCredit'].forEach(name => data.delete(name));
            data.set('rows', JSON.stringify(lines));
        });
    };

    if (window.WorkspaceNavigation) window.WorkspaceNavigation.onReady(init);
    else if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', init, {once: true});
    else init();
})();
