(() => {
    const ready = window.WorkspaceNavigation?.onReady || (fn => document.addEventListener('DOMContentLoaded', fn, {once:true}));
    ready(() => {
        const form = document.querySelector('[data-assign-officer]');
        if (!form || form.dataset.officerReady) return;
        form.dataset.officerReady = 'true';
        const role = form.elements.role, officer = form.elements.officerId;
        const box = officer.closest('[data-loan-choice]');
        role.addEventListener('change', () => {
            box.dispatchEvent(new CustomEvent('loan-choice:reset'));
            box.dataset.choiceUrl = form.dataset.officersUrl + encodeURIComponent(role.value);
            officer.replaceChildren(officer.options[0]);
            officer.value = '';
            officer.disabled = !role.value;
            window.refreshEnhancedSelects?.(form);
        });
    });
})();
