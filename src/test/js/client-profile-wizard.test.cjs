const {test}=require('node:test');
const assert=require('node:assert/strict');
const {readFileSync}=require('node:fs');
const {JSDOM}=require('jsdom');
const source=readFileSync('src/main/resources/static/js/client-profile-wizard.js','utf8');
const conditions=readFileSync('src/main/resources/static/js/client-onboarding.js','utf8');
const validation=readFileSync('src/main/resources/static/js/form-validation.js','utf8');
async function setup({error='',saved='',name='Asha',editing=false}={}){
 const dom=new JSDOM(`<form data-onboarding-form="create"><input type="hidden" name="_csrf" value="token"><input type="hidden" name="requestKey" value="request-key">
 <template data-profile-wizard-labels data-personal="Personal details" data-finances="Income and bank details" data-documents="Documents and privacy" data-review="Review and send" data-navigation="Profile steps" data-step="Step" data-edit="Edit" data-empty="Not provided" data-yes="Yes" data-no="No" data-no-documents="No documents" data-document-expiry-error="Expired document" data-acknowledgement-error="Accept consent" data-notice-changed-error="Notice changed"></template>
 <div data-profile-wizard><div><fieldset>
 <section data-profile-section="personal"><h2>Bio data</h2><label class="kyc-field"><span>First name</span><input name="profile.firstName" required value="${name}"></label><div class="kyc-field"><label for="group">Group</label><select name="profile.groupId" id="group"><option value="">Individual / no group</option></select><button type="button"><span>Individual / no group</span></button></div><select data-profile-marital-status name="profile.maritalStatus"><option value="SINGLE">Single</option><option value="MARRIED">Married</option></select>${error==='field'?'<span class="field-error" id="profile.firstName.errors">Correct your name</span>':''}</section>
 <section data-profile-section="personal" data-profile-spouse-section><h2>Spouse details</h2><fieldset data-profile-spouse-fields><label class="kyc-field"><span>Spouse name</span><input name="profile.spouseName" value="Spouse value"></label></fieldset></section>
 <section data-profile-section="finances"><h2>Income sources</h2><fieldset class="kyc-income-choices"><legend>Business or employment</legend><label class="kyc-checkbox"><input type="checkbox" name="profile.incomeActivities" value="BUSINESS" checked><span>Business</span></label><label class="kyc-checkbox"><input type="checkbox" name="profile.incomeActivities" value="EMPLOYMENT" checked><span>Employment</span></label></fieldset><label class="kyc-field"><span>Other income sources</span><input name="profile.otherIncomeSources" value="Rent"></label></section>
 </fieldset></div>
 <section data-profile-section="documents"><h3>Attachments and Documents</h3><p data-profile-document>Identity: identity.png</p><a href="/documents/new">Add document</a></section></div>
 ${error==='documents'?'<div data-workspace-form-error role="alert">Expired document</div>':''}
 <a href="/profile">Cancel</a><button type="button" data-profile-previous hidden>Previous</button><button type="button" data-profile-next hidden>Next</button><button type="submit" name="action" value="CREATE" data-profile-send>Create client</button></form>`,{url:'http://localhost/finance/clients/onboarding/new',runScripts:'outside-only',pretendToBeVisual:true});
 const {window:w}=dom,d=w.document;
 if(editing){
  d.querySelector('form').dataset.onboardingForm='profile';
  d.querySelector('a[href="/profile"]').remove();
  d.querySelector('[data-profile-previous]').remove();
  const save=d.querySelector('[data-profile-send]');save.value='RECORDED';save.textContent='Save';
 }
 if(saved)w.sessionStorage.setItem('client-profile-step:v1:/finance/clients/onboarding/new',saved);
 w.eval(conditions);w.eval(validation);w.eval(source);
 await new Promise(resolve=>d.addEventListener('DOMContentLoaded',resolve,{once:true}));await Promise.resolve();
 const next=()=>d.querySelector('[data-profile-next]').click();
 return {dom,w,d,form:d.querySelector('form'),next,active:()=>d.querySelector('[aria-current="step"]').textContent};
}

test('staff creation progresses through optional documents to Create without a draft command',async()=>{
 const {dom,w,d,form,next,active}=await setup();try{
  next();next();assert.match(active(),/Documents/);assert.equal(form.querySelector('[value="DRAFT"]'),null);
  next();assert.match(active(),/Review/);assert.equal(form.querySelector('[data-profile-send]').hidden,false);
  let submitted;form.addEventListener('submit',event=>{event.preventDefault();submitted=new w.FormData(form,event.submitter);});
  d.querySelector('[data-profile-send]').click();assert.equal(submitted.get('action'),'CREATE');assert.equal(submitted.get('_csrf'),'token');assert.equal(submitted.get('profile.firstName'),'Asha');
 }finally{dom.window.close();}
});
test('registered profile edits can save from any step while Next only navigates',async()=>{
 const {dom,w,d,form,next,active}=await setup({editing:true});try{
  const save=d.querySelector('[data-profile-send]');
  const submissions=[];
  form.addEventListener('submit',event=>{event.preventDefault();submissions.push(new w.FormData(form,event.submitter));});
  assert.equal(save.hidden,false);
  save.click();assert.equal(submissions.length,1);assert.equal(submissions[0].get('action'),'RECORDED');
  assert.match(active(),/Personal details/);
  next();assert.match(active(),/Income and bank/);assert.equal(submissions.length,1);
  assert.equal(save.hidden,false);assert.equal(d.querySelector('[value="DRAFT"]'),null);
  d.querySelector('nav button').click();assert.match(active(),/Personal details/);
 }finally{dom.window.close();}
});
test('steps preserve live controls and both income choices',async()=>{
 const {dom,w,d,form,next,active}=await setup();try{
  const input=d.querySelector('[name="profile.firstName"]');input.value='Changed client';
  assert.match(active(),/Personal details/);assert.equal(d.querySelector('[value="CREATE"]').hidden,true);
  assert.equal(d.querySelector('[data-profile-previous]').hidden,true);assert.equal(d.querySelectorAll('nav button')[2].disabled,true);
  next();assert.match(active(),/Income and bank/);next();assert.match(active(),/Documents and privacy/);next();assert.match(active(),/Review and send/);
  assert.equal(d.querySelector('[value="CREATE"]').hidden,false);assert.equal(d.querySelector('[data-profile-next]').hidden,true);
  assert.equal(d.querySelectorAll('[name="profile.firstName"]').length,1);assert.equal(d.querySelector('[name="profile.firstName"]'),input);
  const data=new w.FormData(form);assert.equal(data.get('_csrf'),'token');assert.equal(data.get('requestKey'),'request-key');assert.equal(data.get('profile.firstName'),'Changed client');assert.deepEqual(data.getAll('profile.incomeActivities'),['BUSINESS','EMPLOYMENT']);
  assert.match(d.querySelector('#profile-step-review').textContent,/Changed client/);assert.match(d.querySelector('#profile-step-review').textContent,/Business, Employment/);assert.match(d.querySelector('#profile-step-review').textContent,/identity.png/);assert.doesNotMatch(d.querySelector('#profile-step-review').textContent,/Spouse value/);
  assert.ok([...d.querySelectorAll('#profile-step-review dt')].some(dt=>dt.textContent==='Group' && dt.nextElementSibling.textContent==='Individual / no group'));
  const edit=d.querySelector('[aria-label="Edit: Bio data"]');edit.click();assert.match(active(),/Personal details/);assert.equal(d.activeElement.id,'profile-step-personal-heading');
  input.value='<img src=x onerror=alert(1)>';d.querySelectorAll('nav button')[3].click();assert.equal(d.querySelector('#profile-step-review img'),null);assert.match(d.querySelector('#profile-step-review').textContent,/<img src=x/);
  assert.equal(w.sessionStorage.length,1);assert.equal(w.sessionStorage.getItem(w.sessionStorage.key(0)),'review');
 }finally{dom.window.close();}
});
test('final native validation opens the first invalid step and keeps all form fields enabled',async()=>{
 const {dom,d,form,active}=await setup({saved:'review'});try{
  d.querySelector('[name="profile.firstName"]').value='';
  assert.equal(form.checkValidity(),false);assert.match(active(),/Personal details/);
  assert.equal(d.querySelector('[name="profile.otherIncomeSources"]').disabled,false);
 }finally{dom.window.close();}
});
test('server errors override a restored step and document failures return to Documents',async()=>{
 for(const [error,expected] of [['field','Personal details'],['documents','Documents and privacy']]){
  const {dom,active}=await setup({error,saved:'review'});try{assert.match(active(),new RegExp(expected));}finally{dom.window.close();}
 }
 const {dom,w,d,form,next,active}=await setup();try{
  next();next();next();const error=d.createElement('div');error.dataset.workspaceFormError='';error.textContent='Expired document';form.append(error);
  d.dispatchEvent(new w.CustomEvent('workspace:form-settled',{detail:{form}}));assert.match(active(),/Documents and privacy/);
 }finally{dom.window.close();}
});
test('review reflects conditional sections and edited values without creating another mutation',async()=>{
 const {dom,w,d,form,next}=await setup();try{
  const marital=d.querySelector('[data-profile-marital-status]');marital.value='MARRIED';marital.dispatchEvent(new w.Event('change',{bubbles:true}));
  next();next();next();assert.match(d.querySelector('#profile-step-review').textContent,/Spouse value/);
  let submits=0;form.addEventListener('submit',e=>{e.preventDefault();submits++;});
  d.querySelector('[aria-label="Edit: Income sources"]').click();d.querySelector('[name="profile.otherIncomeSources"]').value='Pension';next();next();
  assert.match(d.querySelector('#profile-step-review').textContent,/Pension/);assert.equal(submits,0);
 }finally{dom.window.close();}
});
test('Enter advances a text input while the final command still requires review',async()=>{
 const {dom,w,d,form,active}=await setup();try{
  const input=d.querySelector('[name="profile.firstName"]');const event=new w.KeyboardEvent('keydown',{key:'Enter',bubbles:true,cancelable:true});input.dispatchEvent(event);
  assert.equal(event.defaultPrevented,true);assert.match(active(),/Income and bank/);
  const send=d.querySelector('[value="CREATE"]'),submit=new w.SubmitEvent('submit',{submitter:send,bubbles:true,cancelable:true});
  form.dispatchEvent(submit);assert.equal(submit.defaultPrevented,true);assert.match(active(),/Review and send/);
 }finally{dom.window.close();}
});
test('the shared shell keeps wizard navigation labels while enhancing ordinary page links',async()=>{
 const {dom,w,d}=await setup();try{
  const pager=d.createElement('a');pager.className='app-btn';pager.href='/registry?page=1';pager.textContent='Next';d.body.append(pager);
  w.WorkspaceNavigation={onReady:callback=>callback()};w.matchMedia=()=>({matches:false,addEventListener(){}});
  w.eval(readFileSync('src/main/resources/static/js/shell.js','utf8'));
  assert.equal(d.querySelector('[data-profile-next]').textContent,'Next');assert.equal(d.querySelector('[data-profile-previous]').textContent,'Previous');
  assert.equal(d.querySelector('[data-profile-next]').classList.contains('aws-pagination-chevron'),false);
  assert.equal(pager.classList.contains('aws-pagination-chevron'),true);assert.equal(pager.getAttribute('aria-label'),'Next page');
 }finally{dom.window.close();}
});
