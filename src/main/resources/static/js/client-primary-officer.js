(() => {
    'use strict';
    const box = document.querySelector('[data-primary-officer]');
    if (!box) return;
    const form = box.closest('form');
    const client = form.querySelector('select[name="clientId"]');
    const loanFor = form.elements.loanFor;
    const current = box.querySelector('[data-current-officer]');
    const inputs = box.querySelector('[data-officer-inputs]');
    const change = box.querySelector('[data-change-officer]');
    const changeLabel = change?.textContent;
    const retry = box.querySelector('[data-officer-retry]');
    const choice = inputs.querySelector('[data-loan-choice]');
    const confirmBox = inputs.querySelector('[data-officer-confirm]');
    const role = form.elements['officerChange.role'];
    const officer = form.elements['officerChange.officerId'];
    const revision = form.elements['officerChange.revision'];
    const clientKey = form.elements['officerChange.clientId'];
    const confirm = form.elements['officerChange.confirmed'];
    const blank = officer.options[0].cloneNode(true);
    let state, request, editing = false;
    let restore = clientKey.value ? {client:clientKey.value, revision:revision.value, id:officer.value, confirmed:confirm.checked} : null;

    function showInputs() {
        const editable = !!state && (state.revision === 0 || editing);
        inputs.hidden = !editable;
        role.disabled = !editable;
        const choosing = editable && !!role.value;
        // Send one complete change only when the recorder chooses a role.
        role.name = choosing ? 'officerChange.role' : '';
        clientKey.disabled = revision.disabled = officer.disabled = !choosing;
        officer.required = choosing;
        choice.hidden = !choosing;
        choice.dataset.choiceUrl = box.dataset.root + '/officers/' + encodeURIComponent(role.value);
        confirmBox.hidden = !(choosing && state.revision > 0);
        confirm.disabled = confirmBox.hidden;
        confirm.required = !confirm.disabled;
        if (change) {
            change.hidden = !state || state.revision === 0;
            change.textContent = editing ? change.dataset.cancel : changeLabel;
            change.setAttribute('aria-expanded', String(editing));
        }
        window.refreshEnhancedSelects?.(inputs);
    }

    function resetOfficer() {
        choice.dispatchEvent(new Event('loan-choice:reset'));
        officer.replaceChildren(blank.cloneNode(true));
        confirm.checked = false;
    }

    async function read(url, signal) {
        const response = await fetch(url, {workspaceRead:true,signal, credentials:'same-origin', cache:'no-store', headers:{Accept:'application/json'}});
        const denial = window.WorkspaceNavigation?.denial?.(response);
        if (denial) throw Object.assign(new Error(denial.message), {denial});
        if (!response.ok || response.redirected) throw new Error('Lookup failed');
        return response.json();
    }

    async function load() {
        request?.abort();
        request = new AbortController();
        const signal = request.signal;
        state = null;
        editing = false;
        retry.hidden = true;
        if (!restore || restore.client !== client.value) {
            restore = null;
            role.value = '';
            resetOfficer();
        }
        box.hidden = !client.value || loanFor.value === 'GROUP';
        showInputs();
        if (box.hidden) {
            box.removeAttribute('aria-busy');
            return;
        }
        current.textContent = box.dataset.loading;
        box.setAttribute('aria-busy','true');
        try {
            const result = await read(box.dataset.root + '/clients/' + encodeURIComponent(client.value) + '/primary-officer', signal);
            if (signal.aborted || !box.isConnected) return;
            const stale = restore && Number(restore.revision) !== result.revision;
            if (stale) {
                role.value = '';
                resetOfficer();
            } else if (restore?.id && role.value) {
                const options = await read(box.dataset.root + '/officers/' + encodeURIComponent(role.value)
                    + '?selected=' + encodeURIComponent(restore.id), signal);
                if (signal.aborted || !box.isConnected) return;
                resetOfficer();
                if (options.length) {
                    officer.add(new Option(options[0].label, options[0].id, true, true));
                    confirm.checked = restore.confirmed;
                }
            }
            editing = !!change && !!restore && !stale && result.revision > 0;
            restore = null;
            state = result;
            current.textContent = (state.name || box.dataset.unassigned) + (stale ? ' — ' + box.dataset.changed : '');
            clientKey.value = client.value;
            revision.value = String(state.revision);
            box.querySelector('[data-officer-loans]').textContent = state.activeLoans;
            showInputs();
        } catch (error) {
            if (signal.aborted || !box.isConnected) return;
            if (error.denial) window.WorkspaceNavigation.inlineDenial(current, error.denial);
            else { current.textContent = box.dataset.error; retry.hidden = false; }
        } finally {
            if (!signal.aborted) box.setAttribute('aria-busy','false');
        }
    }

    client.addEventListener('change', load);
    loanFor.addEventListener('change', load);
    retry.addEventListener('click', load);
    form.addEventListener('click', event => {
        if (event.target.closest('[data-refresh-officer]')) {
            window.FormValidation?.applyServerErrors(form, [], box);
            load();
        }
    });
    role.addEventListener('change', () => { resetOfficer(); showInputs(); });
    officer.addEventListener('change', () => { confirm.checked = false; });
    change?.addEventListener('click', () => {
        editing = !editing;
        role.value = '';
        resetOfficer();
        showInputs();
        if (editing) role.focus();
    });
    form.addEventListener('submit', event => {
        if (!box.hidden && !state) {
            event.preventDefault();
            event.stopImmediatePropagation();
            if (!retry.hidden) retry.focus();
        }
    }, true);
    load();
})();
