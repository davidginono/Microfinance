/* Shared exact-decimal balance feedback for voucher creation and batch correction. */
(() => {
 'use strict';
 if(window.VoucherBalance)return;
 const bound=new WeakSet(),checkedRows=new WeakSet(),submittedRows=new WeakSet();
 const rowSelector='[data-voucher-row],[data-editor-line]';
 const amountName=/^rows\[\d+\]\.(?:entries\[\d+\]\.)?amount$/;
 const cents=value=>{
  const match=/^(\d*)(?:\.(\d*))?(?:[eE]([+-]?\d+))?$/.exec(value);
  if(!match||!(match[1]||match[2]))return null;
  const fraction=match[2]||'',shift=2+Number(match[3]||0)-fraction.length;
  if(!Number.isInteger(shift)||Math.abs(shift)>20)return null;
  const digits=BigInt((match[1]||'0')+fraction),power=10n**BigInt(Math.abs(shift));
  return shift>=0?digits*power:digits%power===0n?digits/power:null;
 };
 const raw=value=>(value/100n).toString()+'.'+(value%100n).toString().padStart(2,'0');
 const format=value=>(value/100n).toLocaleString(document.documentElement.lang||'en')+'.'+(value%100n).toString().padStart(2,'0');
 const visible=field=>field.closest('.erp-amount-control')?.querySelector('[data-amount-display]')||field;
 const amountControl=target=>{
  const field=target?.matches?.('[data-amount-display]')
   ?target.closest('.erp-amount-control')?.querySelector('input[name]')
   :target;
  return field?.matches?.('input:not([type="hidden"]):enabled')&&amountName.test(field.name)?field:null;
 };
 function refresh(form,attempt=false){
  let invalid=false,first;
  const readOnly=form.dataset.readonly==='true',errorPrefix=(form.id||'voucher')+'-balance-';
  form.querySelectorAll(rowSelector).forEach((row,index)=>{
   const fields=[...row.querySelectorAll('input[name]')],amount=fields.find(f=>/^rows\[\d+\]\.amount$/.test(f.name));
   const error=row.querySelector('[data-balance-error]');
   const visibleSplit=!row.querySelector('[data-split-totals][hidden]');
   const sides=fields.filter(f=>/\.entries\[\d+\]\.side$/.test(f.name)&&!f.matches(':disabled'));
   let debit=0n,credit=0n,complete=true,missing;
   const amounts=[];
   sides.forEach(side=>{
    const field=fields.find(f=>f.name===side.name.replace(/\.side$/,'.amount'));if(!field){complete=false;return;}
    amounts.push(field);const value=cents(field.value);
    if(value===null||value<=0n||!['DEBIT','CREDIT'].includes(side.value)){complete=false;missing||=field;}
    else if(side.value==='DEBIT')debit+=value;else credit+=value;
   });
   if(sides.length && amount?.type==='hidden')amount.value=raw(debit);
   if(amount&&amount.type!=='hidden'){
    amounts.unshift(amount);
    const total=cents(amount.value);
    if(total===null||total<=0n){complete=false;missing||=amount;}
   }
   const unbalanced=visibleSplit&&sides.length>0&&(!complete||debit<=0n||debit!==credit||debit!==cents(amount?.value||''));
   if(attempt&&unbalanced){invalid=true;submittedRows.add(row);first||=missing||amounts[0];}
   const show=unbalanced&&(submittedRows.has(row)||complete&&(checkedRows.has(row)||readOnly));
   if(error){error.id=errorPrefix+index;error.setAttribute('aria-hidden',String(!show));}
   row.querySelectorAll('[data-debit-total]').forEach(output=>output.value=format(debit));
   row.querySelectorAll('[data-credit-total]').forEach(output=>output.value=format(credit));
   for(const control of amounts){
    for(const node of new Set([control,visible(control)])){
     const descriptions=(node.getAttribute('aria-describedby')||'').split(/\s+/).filter(value=>value&&!value.startsWith(errorPrefix));
     if(show&&error)descriptions.push(error.id);
     if(descriptions.length)node.setAttribute('aria-describedby',descriptions.join(' '));else node.removeAttribute('aria-describedby');
    }
   }
  });
  return {invalid,first};
 }
 function bind(form){
  if(bound.has(form))return;bound.add(form);
  form.addEventListener('input',event=>{
   const row=amountControl(event.target)?.closest(rowSelector);
   if(row){checkedRows.delete(row);submittedRows.delete(row);}
  },true);
  form.addEventListener('focusout',event=>{
   const row=amountControl(event.target)?.closest(rowSelector);
   if(!row||amountControl(event.relatedTarget)?.closest(rowSelector)===row)return;
   checkedRows.add(row);
   refresh(form);
  });
  form.addEventListener('submit',event=>{
   if(event.submitter?.formNoValidate)return;
   const {invalid,first}=refresh(form,true);if(!invalid)return;
   event.preventDefault();event.stopImmediatePropagation();
   if(first){const control=visible(first);control.focus({preventScroll:true});control.scrollIntoView?.({block:'center',behavior:'instant'});}
  },true);
  window.addEventListener('pageshow',()=>setTimeout(()=>{if(form.isConnected)refresh(form);},0));
  form.addEventListener('reset',()=>{
   form.querySelectorAll(rowSelector).forEach(row=>{checkedRows.delete(row);submittedRows.delete(row);});
   setTimeout(()=>refresh(form),0);
  });
  refresh(form);
 }
 window.VoucherBalance={cents,format,refresh,bind};
})();
