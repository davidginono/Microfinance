(() => {
  function init() {
    document.querySelectorAll('[data-funding-queue]').forEach(queue => {
      const dialog = queue.querySelector('[data-batch-dialog]');
      if (!dialog || queue.dataset.fundingBound) return;
      queue.dataset.fundingBound = 'true';
      const inside = key => dialog.querySelector('[data-' + key + ']');
      const form = dialog.querySelector('form');
      const batch = queue.querySelector('[data-batch-open]');
      const fee = queue.querySelector('[data-fee-open]');
      const returnButton = queue.querySelector('[data-return-open]');
      const all = queue.querySelector('[data-batch-all]');
      const review = inside('funding-quote');
      const confirm = inside('funding-confirm');
      const collect = inside('funding-fee');
      const returnLoan = inside('funding-return');
      const result = queue.querySelector('[data-batch-result]');
      let fingerprint, mode, opener, controller, posted, key;
      const rows = () => [...queue.querySelectorAll('[data-batch-loan]:not(:disabled)')].filter(row => !row.closest('tr').hidden);
      const selected = () => rows().filter(row => row.checked);
      const eligible = () => rows().filter(row => row.dataset.fundable === 'true');
      function sync() {
        const chosen = selected(), payable = eligible();
        all.disabled = !payable.length;
        all.checked = payable.length > 0 && payable.every(row => row.checked);
        all.indeterminate = !all.checked && payable.some(row => row.checked);
        if (batch) batch.disabled = !chosen.length || chosen.length > 25 || chosen.some(row => row.dataset.fundable !== 'true');
        if (fee) fee.disabled = chosen.length !== 1 || chosen[0].dataset.feeDue !== 'true';
        if (returnButton) returnButton.disabled = chosen.length !== 1 || chosen[0].dataset.returnable !== 'true';
      }
      function reset() {
        rows().forEach(row => { row.checked = false; });
        sync();
      }
      function showError(message) {
        const error = inside('funding-error');
        error.hidden = !message;
        error.textContent = message || '';
      }
      function clearPreview() {
        fingerprint = null;
        inside('funding-preview').hidden = true;
        review.hidden = mode !== 'batch';
        confirm.hidden = true;
        showError('');
      }
      function open(button, action) {
        opener = button;
        mode = action;
        posted = false;
        key = crypto.randomUUID ? crypto.randomUUID() : form.elements.key.value;
        clearPreview();
        inside('funding-vouchers').hidden = true;
        collect.hidden = mode !== 'fee';
        returnLoan.hidden = mode !== 'return';
        inside('funding-inputs').hidden = mode === 'return';
        inside('funding-reason').hidden = mode !== 'return';
        form.elements.account.required = mode !== 'return';
        form.elements.returnReason.required = mode === 'return';
        inside('upfront-method').hidden = mode !== 'fee';
        inside('upfront-date').hidden = mode !== 'fee';
        form.elements.feeDate.required = mode === 'fee';
        if (mode === 'fee') {
          const unpaid = selected()[0].dataset.fees.split(',');
          for (const option of form.elements.fee.options) option.disabled = !unpaid.includes(option.value);
          form.elements.fee.value = unpaid[0];
        }
        dialog.querySelector('h2').textContent = button.textContent.trim();
        document.body.append(dialog);
        dialog.showModal();
      }
      dialog.addEventListener('close', () => {
        controller?.abort();
        if (queue.isConnected) queue.append(dialog);
        else dialog.remove();
        if (opener?.isConnected && !opener.disabled) opener.focus();
        if (posted) {
          reset();
          queue.dispatchEvent(new Event('resource-table:refresh', {bubbles: true, cancelable: true}));
        }
      });
      queue.addEventListener('change', event => {
        if (event.target === all) {
          const checked = all.checked;
          rows().forEach(row => { row.checked = checked && row.dataset.fundable === 'true'; });
        }
        if (event.target === all || event.target.matches('[data-batch-loan]')) sync();
      });
      queue.addEventListener('resource-table:reset', reset);
      window.addEventListener('pageshow', () => { if (queue.isConnected) reset(); });
      window.addEventListener('pagehide', () => {
        controller?.abort();
        if (dialog.open) {
          posted = false;
          dialog.close();
        }
        reset();
      });
      batch?.addEventListener('click', () => open(batch, 'batch'));
      fee?.addEventListener('click', () => open(fee, 'fee'));
      returnButton?.addEventListener('click', () => open(returnButton, 'return'));
      inside('funding-close').addEventListener('click', () => dialog.close());
      form.elements.account.addEventListener('change', clearPreview);
      form.elements.reference.addEventListener('input', clearPreview);
      function showPreview(value) {
        const preview = value.quote;
        const fields = { date: preview.date, account: preview.accountName, count: preview.rows.length,
          principal: preview.principal, deductions: preview.deductions, payout: preview.payout };
        for (const [name, value] of Object.entries(fields)) inside('preview-' + name).textContent = value;
        const list = inside('preview-rows');
        list.replaceChildren();
        preview.rows.forEach(row => {
          const item = document.createElement('li');
          const status = value.issues[row.loan] || [queue.dataset.first, row.firstDate, '· TZS', row.payout].join(' ');
          item.textContent = [row.number, row.client, status].join(' · ');
          list.append(item);
        });
        inside('funding-preview').hidden = false;
        const blocked = Object.keys(value.issues).length > 0;
        fingerprint = blocked ? null : preview.fingerprint;
        confirm.hidden = blocked;
        if (blocked) showError(queue.dataset.blocked);
      }
      function showPosted(value, chosen) {
        posted = true;
        result.hidden = false;
        result.textContent = value.returned ? queue.dataset.returned : queue.dataset.posted + ' ' + value.reference;
        chosen.forEach(row => { row.checked = false; row.disabled = true; });
        review.hidden = confirm.hidden = collect.hidden = returnLoan.hidden = true;
        const section = inside('funding-vouchers'), list = inside('voucher-list');
        list.replaceChildren();
        const heading = document.createElement('li');
        heading.textContent = result.textContent;
        if (value.posting && section.dataset.linkVouchers === 'true') {
          const link = document.createElement('a');
          link.href = section.dataset.postingRoot + encodeURIComponent(value.posting);
          link.className = 'resource-table-id-link';
          link.textContent = result.textContent;
          heading.replaceChildren(link);
        }
        list.append(heading);
        for (const voucher of value.vouchers || []) {
          const item = document.createElement('li');
          const link = document.createElement(section.dataset.linkVouchers === 'true' ? 'a' : 'span');
          if (link.tagName === 'A') {
            link.href = section.dataset.voucherRoot + encodeURIComponent(voucher.journal);
            link.className = 'resource-table-id-link';
          }
          link.textContent = [voucher.number, voucher.loan, 'TZS ' + voucher.amount].join(' · ');
          item.append(link);
          list.append(item);
        }
        section.hidden = false;
        sync();
      }
      form.addEventListener('submit', async event => {
        event.preventDefault();
        const trigger = event.submitter, chosen = selected();
        if (!trigger || controller || posted || !chosen.length) return;
        const data = new FormData(form);
        data.set('key', key);
        let url = queue.dataset.batchUrl;
        if (mode === 'fee' || mode === 'return') {
          url += mode === 'fee' ? '/fees' : '/returns';
          data.set('loan', chosen[0].value);
        } else {
          chosen.forEach(row => data.append('selected', row.value));
          if (trigger === confirm) {
            if (!fingerprint) return;
            for (const row of chosen) {
              const proof = row.closest('tr').querySelector('[data-batch-proof]');
              if (proof && !proof.files.length) { showError(queue.dataset.proof); return; }
              if (proof) for (const file of proof.files) data.append(proof.name, file);
            }
            data.set('fingerprint', fingerprint);
          } else url += '/preview';
        }
        controller = new AbortController();
        trigger.disabled = true;
        trigger.setAttribute('aria-busy', 'true');
        showError('');
        try {
          const response = await fetch(url, { method: 'POST', workspaceCommand:!url.endsWith('/preview'), body: data, credentials: 'same-origin',
            headers: { Accept: 'application/json' }, signal: controller.signal });
          if (controller.signal.aborted) return;
          const denial = window.WorkspaceNavigation?.denial?.(response);
          if (denial) {showError(denial.message);window.WorkspaceNavigation.renderDenial(inside('funding-error'),denial);return;}
          if (response.redirected || !response.headers.get('content-type')?.includes('application/json')) {
            showError(queue.dataset.retry);
            return;
          }
          const value = await response.json();
          if (!response.ok) {
            if (mode === 'batch' && trigger === confirm && response.status < 500) clearPreview();
            showError(value.error || queue.dataset.retry);
          } else if (value.quote) showPreview(value);
          else showPosted(value, chosen);
        } catch (failure) {
          if (failure.name !== 'AbortError' && !failure.submissionReported) showError(queue.dataset.retry);
        } finally {
          controller = null;
          trigger.disabled = false;
          trigger.removeAttribute('aria-busy');
        }
      });
      sync();
    });
  }
  if (window.WorkspaceNavigation?.onReady) window.WorkspaceNavigation.onReady(init);
  else if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', init, { once: true });
  else init();
})();
