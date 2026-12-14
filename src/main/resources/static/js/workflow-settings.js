(() => {
    function initialize() {
        for (const editor of document.querySelectorAll('[data-review-steps]')) {
            const actions = editor.querySelector('[data-step-actions]');
            if (!actions || editor.dataset.stepsReady) continue;
            editor.dataset.stepsReady = 'true';
            const rows = Array.from(editor.querySelectorAll('[data-review-step]'));
            let visible = Math.max(1, rows.findLastIndex(row => row.querySelector('select').value !== '') + 1);
            const add = actions.querySelector('[data-add]');
            const remove = actions.querySelector('[data-remove]');
            const refresh = () => {
                rows.forEach((row, index) => {
                    row.hidden = index >= visible;
                    row.querySelectorAll('select,input').forEach(field => { field.disabled = row.hidden; });
                });
                add.disabled = visible >= rows.length;
                remove.disabled = visible <= 1;
                actions.hidden = false;
            };
            add.addEventListener('click', () => {
                visible++;
                refresh();
                rows[visible - 1].querySelector('select').focus();
            });
            remove.addEventListener('click', () => {
                const row = rows[--visible];
                row.querySelectorAll('select').forEach(select => { select.selectedIndex = 0; });
                row.querySelectorAll('input').forEach(input => { input.value = input.name.startsWith('approvals') ? '1' : ''; });
                refresh();
                add.focus();
            });
            refresh();
        }
        for (const form of document.querySelectorAll('[data-workflow-rule], [data-workflow-loan]')) {
            if (form.dataset.workflowReady) continue;
            form.dataset.workflowReady = 'true';
            const refresh = () => {
                form.querySelectorAll('[data-reviewer]').forEach(field => {
                    const show = field.dataset.reviewer === form.elements.mode.value;
                    field.hidden = !show;
                    field.querySelector('select').disabled = !show;
                    field.querySelector('select').required = show;
                });
                const sender = form.querySelector('[data-workflow-sender]');
                if (sender) sender.hidden = form.elements.route.value !== 'DIRECT';
            };
            form.addEventListener('change', refresh);
            refresh();
        }
    }
    if (window.WorkspaceNavigation) window.WorkspaceNavigation.onReady(initialize);
    else if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', initialize, {once:true});
    else initialize();
})();
