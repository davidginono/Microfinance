(() => {
  const form = document.getElementById('bank-transfer-form');
  if (!form || form.dataset.pickerReady) return;
  form.dataset.pickerReady = 'true';
  const account = form.elements.accountId, numbers = form.elements.numbers;
  const search = form.querySelector('#bank-pv-search'), choices = form.querySelector('#bank-pv-choice');
  const add = form.querySelector('#bank-pv-add'), more = form.querySelector('#bank-pv-more'), status = form.querySelector('#bank-pv-status');
  let page = 0, request;
  function clear() {
    request?.abort(); choices.replaceChildren(new Option('—','')); more.hidden = true;
    add.disabled = true; status.textContent = ''; page = 0;
  }
  async function load(next = false) {
    if (!next) clear();
    if (!account.value) return;
    request?.abort(); const current = request = new AbortController(), target = next ? page + 1 : 0;
    choices.setAttribute('aria-busy','true'); more.disabled = true;
    try {
      const query = new URLSearchParams({account: account.value, transfer: form.elements.id.value, search: search.value, page: target});
      const response = await fetch(form.dataset.bankBase + '/vouchers?' + query, {signal:current.signal, headers:{Accept:'application/json'}, cache:'no-store'});
      if (!response.ok || response.redirected) throw new Error();
      const rows = await response.json();
      if (request !== current || current.signal.aborted || !form.isConnected) return;
      // Show one bounded result page. Previously added numbers remain in the form.
      choices.replaceChildren(new Option('—',''));
      rows.slice(0,25).forEach(v => choices.add(new Option([v.number, v.loan, v.client, 'TZS ' + v.amount, v.reversed ? status.dataset.reversed : ''].filter(Boolean).join(' · '), v.number)));
      add.disabled = true; page = target; more.hidden = rows.length <= 25; status.textContent = rows.length ? '' : status.dataset.empty;
    } catch (e) {
      if (e.name !== 'AbortError' && current === request) status.textContent = status.dataset.failed;
    } finally {
      if (current === request) {choices.removeAttribute('aria-busy'); more.disabled = false;}
    }
  }
  form.querySelectorAll('[data-bank-picker]').forEach(el => el.hidden = false);
  const binding = window.AppSearch.bind(search, () => load(), clear);
  account.addEventListener('change', () => {binding.cancel(); load();});
  more.addEventListener('click', () => load(true));
  choices.addEventListener('change', () => add.disabled = !choices.value);
  add.addEventListener('click', () => {
    const selected = new Set(numbers.value.trim().toUpperCase().split(/[,\s]+/).filter(Boolean));
    if (choices.value) selected.add(choices.value);
    numbers.value = [...selected].join('\n'); numbers.dispatchEvent(new Event('input',{bubbles:true}));
    choices.value = ''; add.disabled = true;
  });
  window.addEventListener('pagehide', () => {binding.cancel();request?.abort();},{once:true});
  if(account.value) load();
})();
