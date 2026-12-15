(() => {
  'use strict';
  document.querySelector('[data-loan-print]')?.addEventListener('click', () => window.print());
  const root = document.querySelector('meta[name="app-context-path"]')?.content || '';
  const choiceCleanup = new WeakMap();
  const initChoices = scope => scope.querySelectorAll('[data-loan-choice]').forEach(box => {
    if (choiceCleanup.has(box)) return;
    const lazy = box.hasAttribute('data-lazy-choice');
    const select = box.querySelector('[data-choice-select]'), error = box.querySelector('[data-choice-error]');
    const picker = window.NeoSelect.search(select), search = picker.input, more = picker.more;
    search.setAttribute('aria-label', error.dataset.searchLabel);
    let page = 0, request = 0, controller, loading = false, loadedSearch, failed = false;
    function showError(active,message=error.dataset.error) {
      failed = active;
      picker.setError(active ? message : '');
      if (!lazy) error.textContent = active ? message : '';
    }
    async function load(targetPage = 0) {
      if (!select.isConnected) return;
      controller?.abort(); controller = new AbortController();
      const version = ++request, query = search.value, normalized = query.trim().toLocaleLowerCase();
      loading = true; picker.setLoading(true); showError(false); more.disabled = true;
      try {
        const response = await fetch((box.dataset.choiceUrl || root + '/finance/loan-recording/choices/' + box.dataset.category) + ((box.dataset.choiceUrl || '').includes('?') ? '&' : '?') + new URLSearchParams({search: query, page: targetPage}), {workspaceRead:true,headers: {Accept: 'application/json'}, signal:controller.signal, cache:'no-store', credentials:'same-origin'});
        if(version !== request || controller.signal.aborted || !select.isConnected)return;
        const denial=window.WorkspaceNavigation?.denial?.(response);
        if(denial){
          failed=true;picker.setError(denial);
          if(!lazy)window.WorkspaceNavigation.inlineDenial(error,denial);
          more.hidden=true;binding.cancel();return;
        }
        if (!response.ok || response.redirected) throw new Error('Lookup failed');
        const choices = await response.json(); if (version !== request || controller.signal.aborted || !select.isConnected) return;
        const value = select.value, selected = select.selectedOptions[0]?.cloneNode(true);
        const blank = [...select.options].find(option => option.value === '')?.cloneNode(true) || new Option('', '');
        const pinned = [...select.options].filter(option => option.dataset.choicePinned === 'true').map(option => option.cloneNode(true));
        const previous = targetPage ? [...select.options].filter(option => option.value && option.dataset.choicePinned !== 'true' && option.dataset.searchQuery === normalized) : [];
        const options = new Map(previous.map(option => [option.value, option]));
        const productFields = ['tenureUnit','repaymentFrequency','minimumAmount','maximumAmount','minimumTenure','maximumTenure','monthlyMinimum'];
        choices.slice(0, 25).forEach(choice => {const option = new Option(choice.label, choice.id); option.dataset.searchQuery = normalized;if(box.dataset.category === 'clients')option.dataset.clientKind=choice.purpose;productFields.forEach(key=>{if(choice[key]!=null)option.dataset[key]=choice[key];}); options.set(choice.id, option);});
        const visible = [...options.values()].filter(option => !pinned.some(fixed => fixed.value === option.value)).slice(-100); select.replaceChildren(blank, ...pinned, ...visible);
        if (value && ![...select.options].some(option => option.value === value) && selected) select.add(selected);
        select.value = value; page = targetPage; loadedSearch = query;
        if(['products','top-up-products'].includes(box.dataset.category) && productFields.some(key=>selected?.dataset[key] !== select.selectedOptions[0]?.dataset[key]))
          select.dispatchEvent(new Event('change', {bubbles:true}));
        more.hidden = choices.length <= 25;
      } catch (failure) { if (version === request && select.isConnected && failure.name !== 'AbortError') {showError(true); more.hidden = true; binding.cancel();} }
      finally {if (version === request) {loading = false; picker.setLoading(false); more.disabled = false;}}
    }
    const binding = window.AppSearch.bind(search, () => load(), () => {++request; controller?.abort(); loading = false; picker.setLoading(true); more.hidden = true;});
    more.addEventListener('click', () => {binding.cancel(); load(page + 1);});
    const cancel = () => {binding.cancel(); ++request; controller?.abort(); loading = false; picker.setLoading(false); more.disabled = false;};
    choiceCleanup.set(box, cancel);
    box.addEventListener('loan-choice:reset', () => {
      cancel(); loadedSearch = undefined; page = 0; search.value = ''; showError(false); more.hidden = true;
    });
    select.addEventListener('neo-select:close', cancel);
    select.addEventListener('neo-select:open', () => {if (!loading && (loadedSearch !== search.value || failed || error.textContent)) {binding.cancel(); load();}});
    if(box.hasAttribute('data-hydrate-selection') && select.value){
      const value=select.value;
      fetch(box.dataset.choiceUrl+'?'+new URLSearchParams({selected:value}),{workspaceRead:true,headers:{Accept:'application/json'},credentials:'same-origin',cache:'no-store'})
        .then(response=>{const denial=window.WorkspaceNavigation?.denial?.(response);if(denial)throw Object.assign(new Error(denial.message),{workspaceDenied:denial});if(!response.ok || response.redirected)throw new Error('Lookup failed');return response.json();})
        .then(choices=>{if(select.value===value && select.isConnected){const choice=choices.find(c=>c.id===value);if(choice){select.selectedOptions[0].textContent=choice.label;window.refreshEnhancedSelects?.(box);}else error.textContent=error.dataset.error;}})
        .catch(failure=>{if(!select.isConnected || select.value!==value || failure.name==='AbortError')return;
          if(failure.workspaceDenied)window.WorkspaceNavigation.inlineDenial(error,failure.workspaceDenied);
          else error.textContent=error.dataset.error;});
    }
    if (!lazy) load();
  });
  initChoices(document);
  document.addEventListener('batch:template-ready', event => initChoices(event.target));
  const movements = document.querySelector('[data-loan-statement-base]');
  if (movements) {
    const form = movements.querySelector('form');
    const loan = form.elements.loanId;
    const from = form.elements.from, through = form.elements.through;
    const commands = movements.querySelectorAll('[data-loan-statement-format]');
    const clear = form.querySelector('[data-table-query-for]');
    const syncCriteria = () => {
      for (const command of commands) {
        if (loan.value) {
          command.href = movements.dataset.loanStatementBase + '/loans/' + encodeURIComponent(loan.value)
            + '/statement/' + command.dataset.loanStatementFormat;
          command.removeAttribute('aria-disabled');
        } else {
          command.setAttribute('aria-disabled','true');
          command.removeAttribute('href');
        }
      }
      through.setCustomValidity(from.value && through.value && from.value > through.value ? through.dataset.rangeError : '');
    };
    const syncPage = () => {
      if (!form.isConnected) return;
      const page = new URL(location.href).searchParams.get('page') || '0';
      form.elements.page.value = page;
      const target = new URL(clear.href,location.href);
      target.searchParams.set('page',page);
      clear.href = target.href;
    };
    form.addEventListener('input', syncCriteria);
    form.addEventListener('change', syncCriteria);
    movements.addEventListener('resource-table:updated', syncCriteria);
    const pageScope = new AbortController();
    document.addEventListener('resource-table:query', syncPage,{signal:pageScope.signal});
    document.addEventListener('workspace:navigated', () => {
      if (!movements.isConnected) pageScope.abort();
    }, {signal:pageScope.signal});
    syncCriteria();
  }
  window.addEventListener('pagehide', () => document.querySelectorAll('[data-loan-choice]').forEach(box => choiceCleanup.get(box)?.()));
  const disbursementSelect = document.querySelector('[data-category="disbursement-clients"] select');
  if(disbursementSelect){let sequence=0, controller;disbursementSelect.addEventListener('change',async()=>{
    controller?.abort();controller=new AbortController();const version=++sequence,form=disbursementSelect.form;
    form.elements.amount.value='';form.elements.firstPaymentDate.value='';if(!disbursementSelect.value)return;
    try{const response=await fetch(root+'/finance/loan-recording/loans/'+encodeURIComponent(disbursementSelect.value),{workspaceRead:true,headers:{Accept:'application/json'},credentials:'same-origin',cache:'no-store',signal:controller.signal});
      if(version!==sequence)return;
      const denial=window.WorkspaceNavigation?.denial?.(response);
      if(denial){window.WorkspaceNavigation.inlineDenial(form.querySelector('[data-choice-error]'),denial);return;}
      if(!response.ok || response.redirected)return;const data=await response.json();if(version!==sequence)return;form.elements.amount.value=data.amount;form.elements.firstPaymentDate.value=data.firstPaymentDate;
    }catch(error){if(error.name!=='AbortError')form.querySelector('[data-choice-error]').textContent=form.querySelector('[data-choice-error]').dataset.error;}
  });}
  const recordForm = document.querySelector('form:has(#loanMode)');
  if (recordForm) {
    const mode = recordForm.querySelector('#loanMode'), entry = recordForm.querySelector('#interestEntry'), unit = recordForm.querySelector('#tenureUnit'), method = recordForm.querySelector('#customMethod'), basis = recordForm.querySelector('#interestBasis');
    const tenureValue = recordForm.querySelector('#tenureValue');
    const product = recordForm.querySelector('#productId'), tenureType = recordForm.querySelector('[data-tenure-type]');
    const initialProduct = product.value, initialUnit = unit.value;
    const region = recordForm.querySelector('[data-interest-preview]'), spinner = region.querySelector('[data-interest-spinner]'), output = region.querySelector('[data-interest-value]'), description = region.querySelector('[data-interest-description]');
    const schedule = recordForm.querySelector('[data-schedule-preview]'), rows = schedule?.querySelector('[data-schedule-rows]'), summary = schedule?.querySelector('[data-schedule-summary]');
    const principalTotal = schedule?.querySelector('[data-schedule-principal-total]');
    const interestTotal = schedule?.querySelector('[data-schedule-interest-total]');
    const money = value => new Intl.NumberFormat(document.documentElement.lang || 'en', {minimumFractionDigits:2,maximumFractionDigits:2}).format(value);
    let timer, controller, version = 0;
    const quoteLoading = waiting => {spinner.hidden = !waiting;region.setAttribute('aria-busy',String(waiting));};
    const show = (box, visible) => {box.hidden = !visible;box.querySelectorAll('input,select').forEach(input => input.disabled = !visible);};
    function refresh() {
      const custom = mode.value === 'CUSTOM', reducing = custom && method.value === 'REDUCING_BALANCE';
      const approvedRate=recordForm.querySelector('[data-approved-rate]');
      if(approvedRate && custom)approvedRate.hidden=true;
      tenureType.hidden = !custom;
      unit.required = custom;
      if(!custom){
        const selectedUnit = product.selectedOptions[0]?.dataset.tenureUnit || (product.value === initialProduct ? initialUnit : '');
        const productUnit = ['DAYS','WEEKS','BIWEEKS','MONTHS','YEARS'].includes(selectedUnit) ? selectedUnit : '';
        if(unit.value !== productUnit){unit.value = productUnit;tenureValue.value = '';}
      }
      window.refreshEnhancedSelects?.(tenureType);
      if(reducing)entry.value = 'PERCENTAGE';
      entry.querySelector('option[value="AMOUNT"]').disabled = reducing;
      recordForm.querySelector('[data-reducing-terms-note]').hidden = !reducing || basis.value !== 'WHOLE_LOAN';
      const amount = entry.value === 'AMOUNT';
      show(recordForm.querySelector('[data-configured-product]'), !custom);
      show(recordForm.querySelector('[data-custom-terms]'), custom);
      recordForm.querySelectorAll('[data-custom-percentage]').forEach(box => show(box, custom && !amount));
      show(recordForm.querySelector('[data-custom-amount]'), custom && amount);
      const frequency = recordForm.querySelector('#customFrequency');
      const requiredFrequency = custom && {WEEKS: 'WEEKLY', BIWEEKS: 'BIWEEKLY'}[unit.value];
      for (const option of frequency.options) option.disabled = !!requiredFrequency && option.value !== requiredFrequency;
      if (requiredFrequency) frequency.value = requiredFrequency;
      window.refreshEnhancedSelects?.(recordForm.querySelector('[data-custom-terms]'));
      const recurring=!custom && product.selectedOptions[0]?.dataset.monthlyMinimum==='true';
      const openPeriod = recordForm.querySelector('[data-open-period]');
      if (openPeriod) {
        openPeriod.hidden = !recurring;
        const period = product.selectedOptions[0]?.dataset.repaymentFrequency;
        openPeriod.querySelector('span').textContent = summary.dataset[(period || 'MONTHLY').toLowerCase()];
      }
      const memberGroup=recordForm.elements.loanFor?.value==='GROUP' && recordForm.dataset.groupLoanModel==='MEMBER';
      const minimum=recordForm.elements.monthlyPrincipalMinimum;
      if(minimum){
        minimum.closest('label').hidden=!recurring || memberGroup;
        minimum.disabled=!recurring;
        minimum.required=recurring && !memberGroup;
      }
      recordForm.querySelectorAll('[data-member-minimum]').forEach(box=>{show(box,recurring && memberGroup);box.querySelector('input').required=recurring && memberGroup;});
      const quoteLabel=region.querySelector('[data-quote-label]');
      if(quoteLabel)quoteLabel.textContent=recurring?quoteLabel.dataset.monthly:quoteLabel.dataset.interest;
      show(recordForm.querySelector('[data-tenure-number]'), !!unit.value && !recurring);
      const tenureLabel = recordForm.querySelector('[data-tenure-label]');
      tenureLabel.textContent = tenureLabel.dataset[unit.value.toLowerCase()] || tenureLabel.dataset.empty;
      const selected = !custom && product.value ? product.selectedOptions[0]?.dataset : null;
      tenureValue.min = selected?.minimumTenure || '1';
      tenureValue.max = selected?.maximumTenure || (unit.value === 'DAYS' ? '18250' : unit.value === 'YEARS' ? '50' : '600');
      const amountLimits = recordForm.querySelector('[data-product-amount-limits]'), tenureLimits = recordForm.querySelector('[data-product-tenure-limits]');
      if(amountLimits){
        const minimum = selected?.minimumAmount, maximum = selected?.maximumAmount;
        amountLimits.hidden = !minimum && !maximum;
        amountLimits.querySelector('[data-limit-min]').textContent = minimum ? money(minimum) : amountLimits.dataset.unavailable;
        amountLimits.querySelector('[data-limit-max]').textContent = maximum ? money(maximum) : amountLimits.dataset.unavailable;
      }
      if(tenureLimits){
        tenureLimits.hidden = recurring || !selected?.minimumTenure || !selected?.maximumTenure || !unit.value;
        tenureLimits.querySelector('[data-limit-min]').textContent = selected?.minimumTenure || '';
        tenureLimits.querySelector('[data-limit-max]').textContent = selected?.maximumTenure || '';
        tenureLimits.querySelector('[data-limit-unit]').textContent = region.dataset[unit.value.toLowerCase()] || '';
      }
      clearTimeout(timer); controller?.abort(); ++version;
      if(!spinner.hidden)recordForm.dispatchEvent(new CustomEvent('loan:quote-settled'));
      quoteLoading(false);
      const ready=recordForm.querySelector('#principal').value && (recurring ? minimum?.value : unit.value && tenureValue.value)
        && (custom ? recordForm.querySelector(amount ? '#interestAmount' : '#interestPercent').value : recordForm.querySelector('#productId').value);
      if (!ready) {
        recordForm.dispatchEvent(new CustomEvent('loan:quote-reset'));
        output.textContent='—';description.hidden=true;
        if(schedule){schedule.hidden=true;rows.replaceChildren();summary.textContent='';}
        return;
      }
      const current = version;
      timer = setTimeout(async () => {
        controller = new AbortController();
        quoteLoading(true);
        recordForm.dispatchEvent(new CustomEvent('loan:quote-pending'));
        const data = new URLSearchParams();new FormData(recordForm).forEach((value,key) => {if(typeof value === 'string')data.append(key,value);});
        try {
          const response = await fetch(recordForm.dataset.quoteUrl || root + '/finance/loan-recording/quote', {method:'POST',body:data,headers:{Accept:'application/json'},signal:controller.signal,credentials:'same-origin',cache:'no-store'});
          if(current !== version)return;
          const denial=window.WorkspaceNavigation?.denial?.(response);
          if(denial)throw Object.assign(new Error(denial.message),{workspaceDenied:denial});
          if(response.redirected)throw new Error(region.dataset.error);
          const quote = await response.json();if(current !== version)return;
          if(!response.ok)throw new Error(quote.error || region.dataset.error);
          description.hidden=true;
          recordForm.dispatchEvent(new CustomEvent('loan:quote',{detail:quote}));output.textContent = money(recurring ? quote.installment : quote.interest);
          if(recurring && schedule){schedule.hidden=true;rows.replaceChildren();summary.textContent='';}
          const approvedRate=recordForm.querySelector('[data-approved-rate]');if(approvedRate){approvedRate.hidden=custom;if(!custom)approvedRate.textContent=approvedRate.dataset.label+': '+quote.ratePercent+'% · '+approvedRate.dataset.basis;}
          if(schedule && quote.schedule?.length){
            principalTotal.textContent=money(quote.scheduleTotals.principal);
            interestTotal.textContent=money(quote.scheduleTotals.interest);
            rows.replaceChildren(...quote.schedule.map(payment => {
              const row = document.createElement('tr');
              const period = summary.dataset[quote.frequency.toLowerCase() + 'Period'].replace('{0}', String(payment.number));
              [payment.number,period,money(payment.beginningBalance),money(payment.amount),money(payment.principal),money(payment.interest),money(payment.endingBalance)].forEach(value => {
                const cell = document.createElement('td');cell.textContent = value;row.append(cell);
              });
              return row;
            }));
            summary.textContent = summary.dataset[quote.frequency.toLowerCase()] + ' \u00b7 ' + quote.tenureValue + ' ' + region.dataset[quote.tenureUnit.toLowerCase()];
            schedule.hidden = false;
          }
        } catch(error) {
          if(current === version && error.name !== 'AbortError'){
            output.textContent='—';description.textContent=error.message || region.dataset.error;description.hidden=false;
            if(schedule){schedule.hidden=true;rows.replaceChildren();summary.textContent='';}
            recordForm.dispatchEvent(new CustomEvent('loan:quote-error',{detail:description.textContent}));
            if(error.workspaceDenied)window.WorkspaceNavigation.inlineDenial(description,error.workspaceDenied);
          }
        }
        finally {if(current === version){controller=null;quoteLoading(false);recordForm.dispatchEvent(new CustomEvent('loan:quote-settled'));}}
      }, 150);
    }
    const agreement = recordForm.querySelector('[data-penalty-agreement]');
    if (agreement) {
      const {penaltyAgreed, penaltyPolicy, penaltyReference, penaltyClause, penaltyPdf} = recordForm.elements;
      const showEvidence = () => {
        const hide = penaltyAgreed.value !== 'true';
        agreement.querySelector('#penaltyEvidence').hidden = hide;
        penaltyReference.disabled = penaltyClause.disabled = penaltyPdf.disabled = hide;
        agreement.querySelector('[data-penalty-upload]').hidden = hide || !penaltyPdf.checked;
      };
      const hideAgreement = () => { agreement.hidden = agreement.disabled = true; };
      penaltyAgreed.addEventListener('change', showEvidence);
      penaltyPdf.addEventListener('change', showEvidence);
      for (const event of ['loan:quote-reset','loan:quote-error','loan:quote-pending']) recordForm.addEventListener(event, hideAgreement);
      recordForm.addEventListener('loan:quote', event => {
        const terms = event.detail.penalty;
        if (!terms) { hideAgreement(); return; }
        if (penaltyPolicy.value !== terms.policy) {
          penaltyAgreed.value = penaltyReference.value = penaltyClause.value = '';
          penaltyPdf.checked = false;
        }
        penaltyPolicy.value = terms.policy;
        agreement.querySelector('[data-penalty-summary]').textContent = terms.summary;
        agreement.hidden = agreement.disabled = false;
        showEvidence();
      });
    }
    const pricing = new Set(['loanMode','productId','principal','monthlyPrincipalMinimum','topUpAdditionalAmount','tenureUnit','tenureValue','interestEntry','interestBasis','interestPercent','interestAmount','customFrequency','customMethod','applicationDate','customApplicationCharge','customProcessingCharge','insurancePremium','customProcessingPercent','customInsurancePercent','evidence']);
    const changed = event => {if(pricing.has(event.target.name))refresh();};
    recordForm.addEventListener('input', changed); recordForm.addEventListener('change', changed);
    recordForm.addEventListener('loan:quote-retry',refresh);
    window.addEventListener('pagehide', () => {clearTimeout(timer);controller?.abort();++version;quoteLoading(false);recordForm.dispatchEvent(new CustomEvent('loan:quote-reset'));});
    window.addEventListener('pageshow', refresh);refresh();
  }
  document.querySelectorAll('[data-loan-form]').forEach(form => {
    const summary = form.querySelector('.loan-error-summary'); if (summary) {form.querySelectorAll('details').forEach(d => d.open = true); summary.focus();}
    const submitButtons = [...form.querySelectorAll('button[type="submit"],button:not([type])')];
    const initiallyDisabled = new Set(submitButtons.filter(button => button.disabled));
    let submitting = false;
    // Shared confirmation runs on document before this deferred script binds.
    // Lock only the accepted submission, not the first confirmation request.
    document.addEventListener('submit', event => {
      if (event.target !== form || event.defaultPrevented) return;
      if (form.dataset.workspaceSubmit && window.WorkspaceNavigation?.handlesForm(form,event.submitter)) return;
      if (submitting) {event.preventDefault(); return;}
      if (event.submitter?.name === 'action') {
        let action = form.querySelector('input[name="action"]');
        if (!action) {action=document.createElement('input');action.type='hidden';action.name='action';form.append(action);}
        action.value=event.submitter.value;
      }
      submitting = true;
      // Defer disabling so the clicked action remains part of the submitted form.
      setTimeout(() => form.querySelectorAll('button[type="submit"],button:not([type])').forEach(b => b.disabled = true), 0);
    });
    window.addEventListener('pageshow', event => {if(event.persisted){submitting=false;submitButtons.forEach(b=>b.disabled=initiallyDisabled.has(b));}});
  });
})();

window.WorkspaceNavigation?.onReady(function () {
    document.querySelectorAll('[data-loan-workflow-config]').forEach(function (editor) {
        const route = editor.querySelector('select[name="route"]');
        const sender = editor.querySelector('[data-workflow-sender]');
        if (!route || !sender || editor.dataset.workflowBound) return;
        editor.dataset.workflowBound = 'true';
        const sync = () => { sender.hidden = route.value !== 'DIRECT'; };
        route.addEventListener('change', sync);
        sync();
    });
    const next = document.querySelector('[data-recording-workflow]');
    const form = next?.closest('form');
    if (!form || form.dataset.workflowBound) return;
    form.dataset.workflowBound = 'true';
    const revision = form.elements.workflowRevision;
    const product = form.elements.productId;
    const refresh = async () => {
        const custom = form.elements.loanMode?.value === 'CUSTOM';
        const key = custom ? 'custom' : (product?.value || '');
        if (key === refresh.key) return;
        refresh.key = key;
        refresh.active?.abort();
        revision.value = '';
        next.textContent = '';
        if (!key) return;
        const abort = new AbortController();
        refresh.active = abort;
        const url = new URL(next.dataset.recordingWorkflow, location.href);
        if (custom) url.searchParams.set('custom', 'true');
        else url.searchParams.set('productId', key);
        try {
            const response = await fetch(url, {workspaceRead:true,signal: abort.signal, headers: {Accept: 'application/json'}});
            if(abort.signal.aborted)return;
            const denial=window.WorkspaceNavigation?.denial?.(response);
            if(denial){window.WorkspaceNavigation.inlineDenial(next,denial);return;}
            if (!response.ok || response.redirected) throw new Error();
            const result = await response.json();
            if (abort.signal.aborted) return;
            revision.value = result.revision || '';
            next.textContent = result.label;
        } catch (error) {
            if (abort.signal.aborted) return;
            refresh.key = null;
            next.textContent = next.dataset.loadError;
        }
    };
    form.addEventListener('change', refresh);
    refresh();
});
