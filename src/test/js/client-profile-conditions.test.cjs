const {test}=require('node:test');
const assert=require('node:assert/strict');
const {readFileSync}=require('node:fs');
const {JSDOM}=require('jsdom');
const source=readFileSync('src/main/resources/static/js/client-onboarding.js','utf8');

async function setup({prefix='profile.',readOnly=false,savedAddress=false}={}){
 const dom=new JSDOM(`<form><input name="_csrf" value="token"><fieldset ${readOnly?'disabled':''}>
  <input data-profile-legal-name name="${prefix}firstName">
  <input data-profile-legal-name name="${prefix}middleName" value="aïsha">
  <input data-profile-legal-name name="${prefix}lastName" value="juma">
  <input name="${prefix}familiarName" value="Asha">
  <input name="${prefix}incomeActivities" type="checkbox" data-profile-income-source value="BUSINESS">
  <input name="${prefix}incomeActivities" type="checkbox" data-profile-income-source value="EMPLOYMENT">
  <section id="profile-business-details"><fieldset data-profile-income-details="BUSINESS">
   <input name="${prefix}businessName" value="Unsaved shop"><input name="${prefix}dailySales" type="number" min="0" value="-1">
  </fieldset></section>
  <fieldset data-profile-income-details="EMPLOYMENT"><input name="${prefix}employerName" value="Example company"></fieldset>
  <fieldset data-profile-income-details="BUSINESS EMPLOYMENT" data-profile-saved-address="${savedAddress}"><input name="${prefix}activityAddress" value="Work address"></fieldset>
  <select name="${prefix}maritalStatus" data-profile-marital-status><option value="SINGLE" selected>Single</option><option value="MARRIED">Married</option><option value="SEPARATED">Separated</option><option value="DIVORCED">Divorced</option><option value="WIDOWED">Widowed</option><option value="NOT_DISCLOSED">Prefer not to say</option></select>
  <section data-profile-spouse-section><fieldset data-profile-spouse-fields><input name="${prefix}spouseName" value="Unsaved spouse"></fieldset></section>
  <input name="${prefix}otherIncomeSources" value="Rent">
 </fieldset></form>`,{url:'http://localhost/profile',runScripts:'outside-only',pretendToBeVisual:true});
 const w=dom.window,d=w.document,form=d.querySelector('form'),marital=d.querySelector('[data-profile-marital-status]');
 w.eval(source);await new Promise(resolve=>d.addEventListener('DOMContentLoaded',resolve,{once:true}));
 const input=name=>form.elements.namedItem(prefix+name);
 const choose=value=>{marital.value=value;marital.dispatchEvent(new w.Event('change',{bubbles:true}));};
 const business=d.querySelector('[value=BUSINESS]'),employment=d.querySelector('[value=EMPLOYMENT]');
 const check=(control,checked)=>{control.checked=checked;control.dispatchEvent(new w.Event('change',{bubbles:true}));};
 const has=name=>new w.FormData(form).has(prefix+name);
 return {dom,w,d,form,input,choose,business,employment,check,has};
}
for(const prefix of ['profile.','registration.profile.'])test(`income checkboxes independently reveal and submit their own fields for ${prefix}`,async()=>{
 const {dom,w,d,form,input,business,employment,check,has}=await setup({prefix});
 try{
  const businessPanel=d.querySelector('#profile-business-details');
  assert.equal(businessPanel.hidden,true);
  for(const name of ['businessName','employerName','activityAddress'])assert.equal(has(name),false);
  assert.equal(new w.FormData(form).get(prefix+'otherIncomeSources'),'Rent');
  check(employment,true);
  assert.equal(has('employerName'),true);
  assert.equal(has('activityAddress'),true);
  assert.equal(businessPanel.hidden,true);
  assert.equal(form.checkValidity(),true);
  check(business,true);
  assert.equal(businessPanel.hidden,false);
  assert.equal(has('businessName'),true);
  assert.deepEqual(new w.FormData(form).getAll(prefix+'incomeActivities'),['BUSINESS','EMPLOYMENT']);
  assert.equal(form.checkValidity(),false);
  check(employment,false);
  assert.equal(has('employerName'),false);
  assert.equal(has('activityAddress'),true);
  check(business,false);
  assert.equal(has('activityAddress'),false);
  check(business,true);
  assert.equal(input('businessName').value,'Unsaved shop');
  check(employment,true);
  assert.equal(input('employerName').value,'Example company');
 }finally{dom.window.close();}
});
test('spouse details and form reset keep their original behavior',async()=>{
 const {dom,d,form,choose,business,check,has}=await setup();
 try{
  assert.equal(d.querySelector('[data-profile-spouse-section]').hidden,true);
  for(const state of ['MARRIED','SEPARATED','NOT_DISCLOSED']){choose(state);assert.equal(has('spouseName'),true);}
  for(const state of ['SINGLE','DIVORCED','WIDOWED']){choose(state);assert.equal(has('spouseName'),false);}
  choose('MARRIED');check(business,true);form.reset();await Promise.resolve();
  assert.equal(has('businessName'),false);
  assert.equal(has('spouseName'),false);
 }finally{dom.window.close();}
});
test('existing work address remains available until the income selection changes',async()=>{
 const {dom,form,employment,check,has}=await setup({savedAddress:true});
 try{
  assert.equal(has('activityAddress'),true);
  check(employment,true);check(employment,false);
  assert.equal(has('activityAddress'),false);
  form.reset();await Promise.resolve();assert.equal(has('activityAddress'),true);
 }finally{dom.window.close();}
});
test('conditional initialization never enables controls in a read-only profile',async()=>{
 const {dom,input,business,employment,check,choose}=await setup({readOnly:true});
 try{
  check(business,true);check(employment,true);choose('MARRIED');
  for(const name of ['businessName','employerName','activityAddress','spouseName'])assert.equal(input(name).matches(':disabled'),true);
  assert.equal(input('middleName').value,'aïsha');
 }finally{dom.window.close();}
});
test('legal names become uppercase with the caret preserved and other fields retain case',async()=>{
 const {dom,w,input}=await setup();
 try{
  const first=input('firstName');
  first.value='großa';first.setSelectionRange(4,4);
  first.dispatchEvent(new w.InputEvent('input',{bubbles:true,inputType:'insertFromPaste'}));
  assert.equal(first.value,'GROSSA');assert.equal(first.selectionStart,5);
  assert.equal(input('middleName').value,'AÏSHA');assert.equal(input('lastName').value,'JUMA');
  assert.equal(input('familiarName').value,'Asha');assert.equal(input('employerName').value,'Example company');
  first.value='emeka';first.dispatchEvent(new w.InputEvent('input',{bubbles:true,isComposing:true}));
  assert.equal(first.value,'emeka');
  first.dispatchEvent(new w.CompositionEvent('compositionend',{bubbles:true}));
  assert.equal(first.value,'EMEKA');
 }finally{dom.window.close();}
});
