(() => {
  'use strict';
  const region=document.querySelector('[data-charge-preview]');if(!region)return;
  const form=region.closest('form'),error=form.querySelector('[data-charge-error]');
  const rows=[...region.querySelectorAll('[data-charge-kind]')],loading=region.querySelector('[data-charge-loading]');
  const topUp=region.dataset.topUpCharges==='true';
  const noFees=region.querySelector('[data-top-up-no-fees]');
  function feedback(message=''){
    if (!error) return;
    error.textContent = message;
    error.hidden = !message;
  }
  function end(){window.AppLoading?.end(loading);if(loading)loading.hidden=true;region.setAttribute('aria-busy','false');}
  function clear(){
    end();feedback();
    for (const row of rows) {
      row.hidden = true;
      row.querySelector('[data-charge-display]').textContent = '';
    }
    noFees.hidden = true;
  }
  form.addEventListener('loan:quote-reset',clear);
  form.addEventListener('loan:quote-pending',()=>{if(!topUp)clear();region.setAttribute('aria-busy','true');if(loading){loading.hidden=false;window.AppLoading?.begin(loading,{table:false,size:'small'});}});
  form.addEventListener('loan:quote-settled',end);
  form.addEventListener('loan:quote-error',clear);
  form.addEventListener('loan:quote',event=>{
    end();const plan=event.detail.charges;if(!plan){clear();return;}
    for(const row of rows){
      const term=plan.terms.find(term=>term.code===row.dataset.chargeKind);
      row.hidden=!term;
      if(term)row.querySelector('[data-charge-display]').textContent=term.percentage
        ? term.amount+' ('+term.percentage+'%)':term.amount;
    }
    noFees.hidden=!topUp || plan.terms.length!==0;
    feedback(plan.error||'');
  });
  window.addEventListener('pagehide',clear);
})();
