(function () {
    'use strict';
    function initialize(root) {
        root=root&&root.querySelectorAll?root:document;
        root.querySelectorAll('form[data-simple-group]').forEach(function (form) {
            if (form.dataset.simpleGroupReady) return;
            form.dataset.simpleGroupReady = 'true';
            var kind=form.elements.loanFor, panel=form.querySelector('[data-simple-group-fields]'), select=form.querySelector('#simple-group');
            if(!kind||!panel||!select)return;
            var error=form.querySelector('[data-group-load-error]'), pending, request=0;
            var agreement=form.elements.groupAgreement, agreementBox=form.querySelector('[data-group-agreement-upload]');
            var memberPanel=form.querySelector('[data-member-amounts]');
            var roster=memberPanel?.querySelector('[data-member-roster]');
            var schedule=memberPanel?.querySelector('[data-member-schedule]');
            var selectedGroup=select.value;
            var product, memberRows=[];
            const isMemberLoan=()=>kind.value==='GROUP' && form.dataset.groupLoanModel==='MEMBER';
            const principal=form.querySelector('#principal');
            let individualAmount=kind.value==='INDIVIDUAL'?principal?.value:'';

            function field(label, name, value, inputType='text') {
                const wrap=document.createElement('label'), input=document.createElement('input');
                input.name=name;input.type=inputType;input.value=value??'';input.className='aws-control';
                wrap.append(document.createTextNode(label),input);
                return {wrap,input};
            }

            function addEvidence(state,index) {
                state.rules.replaceChildren();
                if(!product)return;
                const base='groupApplication.members['+index+'].details.';
                for(const rule of product.fields) {
                    const name=base+'fields['+rule.name+']';
                    const value=state.savedFields.get(rule.name);
                    if(rule.type==='boolean'||rule.enumOptions?.length){
                        const label=document.createElement('label'), input=document.createElement('select');
                        input.name=name;input.className='aws-control';input.required=rule.required;
                        input.add(new Option('',''));
                        (rule.type==='boolean'?['true','false']:rule.enumOptions).forEach(option=>input.add(new Option(option,option)));
                        input.value=value??'';label.append(rule.label,input);state.rules.append(label);
                    }else{
                        const control=field(rule.label,name,value,['number','integer'].includes(rule.type)?'number':rule.type==='date'?'date':'text');
                        control.input.maxLength=1000;control.input.required=rule.required;
                        if(control.input.type==='number')control.input.step=rule.type==='integer'?'1':'0.01';
                        state.rules.append(control.wrap);
                    }
                }
                const evidence=product.requirements.length?product.requirements:[{name:memberPanel.dataset.documentLabel,id:''}];
                evidence.slice(0,10).forEach((documentRule,slot)=>{
                    const file=field(documentRule.name,'groupApplication.members['+index+'].files['+slot+']','','file');
                    file.input.accept='.pdf,.png,.jpg,.jpeg';
                    state.rules.append(file.wrap);
                    for(const [property,value] of Object.entries({documentNames:documentRule.name,documentTypes:'OTHER',requiredAttachmentIds:documentRule.id})){
                        const input=document.createElement('input');input.type='hidden';input.name=base+property+'['+slot+']';input.value=value;
                        state.rules.append(input);
                    }
                });
                const names=memberPanel.dataset;
                function addRecord(title, kind, key, index, saved) {
                    const section=document.createElement('fieldset'), heading=document.createElement('legend');
                    heading.textContent=title;section.append(heading);
                    const prefix=base+kind+'['+index+'].';
                    const name=field(key==='fullName'?names.nameLabel:names.itemLabel,prefix+key,saved?.dataset.name);
                    const phone=field(names.phoneLabel,prefix+'phone',saved?.dataset.phone,'tel');
                    name.input.required=true;name.input.maxLength=255;phone.input.maxLength=32;
                    section.append(name.wrap,phone.wrap);state.rules.append(section);
                }
                for(let i=0;i<(product.product.guarantors||0);i++)addRecord(names.guarantorLabel,'guarantors','fullName',i,state.saved?.querySelectorAll('[data-member-guarantor]')[i]);
                if(product.product.collateralRequired)addRecord(names.collateralLabel,'collateral','itemName',0,state.saved?.querySelector('[data-member-collateral]'));
            }

            function renderPeople(people, preserve) {
                if(!roster)return;
                const previous=new Map(preserve?memberRows.map(row=>[row.id,row]):[]);
                const saved=new Map(preserve?[...memberPanel.querySelectorAll('[data-member-saved]')].map(node=>[node.dataset.id,node]):[]);
                const selection=schedule.value;
                roster.replaceChildren();schedule.replaceChildren();
                memberRows=people.map((person,index)=>{
                    const old=previous.get(person.id);
                    if(old && old.index===index){roster.append(old.node);schedule.add(new Option(person.name,person.id));return old;}
                    const model=saved.get(person.id);
                    const node=document.createElement('div'), member=document.createElement('strong');
                    node.className='member-loan-row';
                    member.textContent=person.name+' · '+person.number;
                    const base='groupApplication.members['+index+'].';
                    const hidden=document.createElement('input');
                    hidden.type='hidden';hidden.name=base+'clientId';hidden.value=person.id;
                    const amount=field(memberPanel.dataset.amountLabel,base+'principal',old?.amount.value??model?.dataset.amount,'number');
                    amount.input.setAttribute('aria-label',person.name+' · '+memberPanel.dataset.amountLabel);
                    amount.input.required=true;amount.input.min='0.01';amount.input.step='0.01';
                    const minimum=field(memberPanel.dataset.minimumLabel,base+'monthlyPrincipalMinimum',old?.minimum?.value??model?.dataset.minimum,'number');
                    minimum.input.min='0.01';minimum.input.step='0.01';minimum.wrap.dataset.memberMinimum='';
                    const details=document.createElement('details'), summary=document.createElement('summary'), rules=document.createElement('div');
                    summary.textContent=memberPanel.dataset.evidenceLabel;
                    const consent=field(memberPanel.dataset.declarationLabel,base+'details.declarationAccepted','true','checkbox');
                    consent.input.checked=model?.dataset.consent==='true';
                    details.append(summary,consent.wrap,rules);node.append(member,hidden,amount.wrap,minimum.wrap,details);
                    const row={id:person.id,index,node,amount:amount.input,minimum:minimum.input,rules,saved:model,
                        savedFields:new Map([...(model?.querySelectorAll('[data-member-field]')||[])].map(input=>[input.dataset.memberField,input.textContent]))};
                    addEvidence(row,index);roster.append(node);schedule.add(new Option(person.name,person.id));return row;
                });
                if(memberRows.some(row=>row.id===selection))schedule.value=selection;
                refreshTotals();
            }

            function refreshTotals() {
                if(!isMemberLoan()||!memberPanel)return;
                const cents=value=>{
                    if(!/^\d+(\.\d{0,2})?$/.test(value))return 0n;
                    const [whole,decimal='']=value.split('.');
                    return BigInt(whole)*100n+BigInt(decimal.padEnd(2,'0'));
                };
                const total=memberRows.reduce((sum,row)=>sum+cents(row.amount.value),0n);
                memberPanel.querySelector('[data-member-total]').value=new Intl.NumberFormat(document.documentElement.lang||'en').format(total/100n)+'.'+String(total%100n).padStart(2,'0');
                const preview=form.querySelector('#principal');
                const selected=memberRows.find(row=>row.id===schedule.value);
                preview.value=selected?.amount.value||'';
                if(form.elements.monthlyPrincipalMinimum)form.elements.monthlyPrincipalMinimum.value=selected?.minimum?.value||'';
                preview.dispatchEvent(new Event('input',{bubbles:true}));
            }

            if(memberPanel){
                renderPeople([...roster.querySelectorAll('[data-member-source]')].map(node=>node.dataset),true);
                roster.addEventListener('input',event=>{if(event.target.name?.endsWith('.principal') || event.target.name?.endsWith('.monthlyPrincipalMinimum'))refreshTotals();});
                roster.addEventListener('invalid',event=>{
                    const details=event.target.closest('details');
                    if(details)details.open=true;
                },true);
                memberPanel.querySelector('[data-group-reload]')?.addEventListener('click',load);
                schedule.addEventListener('change',refreshTotals);
                form.addEventListener('recording:member-product',event=>{
                    product=event.detail;
                    memberRows.forEach((row,index)=>addEvidence(row,index));
                    toggle();
                });
            }
            function renderAgreement() {
                if(!agreementBox)return;
                var file=agreement.files[0], list=agreementBox.querySelector('[data-group-agreement-selected]');
                var message=file&&(!/\.pdf$/i.test(file.name)||file.size>10*1024*1024)?agreement.dataset.error:'';
                agreement.setCustomValidity(message);
                var localError=agreementBox.querySelector('[data-group-agreement-error]');localError.textContent=message;localError.hidden=!message;
                list.replaceChildren();
                agreementBox.querySelectorAll('[data-group-agreement-saved]').forEach(function(row){row.hidden=!!file||form.elements['groupApplication.removeAgreement'].value==='true';});
                if(!file)return;
                list.append(agreementBox.querySelector('[data-group-agreement-template]').content.cloneNode(true));
                list.querySelector('[data-group-agreement-name]').textContent=file.name;
                list.querySelector('[data-group-agreement-size]').textContent=new Intl.NumberFormat(document.documentElement.lang||'en',{maximumFractionDigits:1}).format(file.size/1024)+' KB';
                var remove=list.querySelector('[data-remove-group-agreement]');remove.setAttribute('aria-label',remove.dataset.removeLabel+' '+file.name);
            }
            function clearAgreement() {
                if(!agreement)return;
                agreement.value='';
                if(agreementBox){form.elements['groupApplication.removeAgreement'].value='true';renderAgreement();}
                agreement.dispatchEvent(new Event('input',{bubbles:true}));
            }
            if(agreementBox){
                agreement.addEventListener('change',renderAgreement);
                agreementBox.addEventListener('click',function(event){if(event.target.closest('[data-remove-group-agreement]')){clearAgreement();agreement.focus();}});
                renderAgreement();
            }
            function toggle() {
                var group=kind.value==='GROUP', separate=isMemberLoan(), shared=group&&!separate;
                form.querySelectorAll('[data-individual-loan]').forEach(function (node) {node.hidden=group;node.querySelectorAll('input,select,textarea').forEach(function (field) {field.disabled=group || (field.name==='clientId' && !!form.elements.topUpSourceLoanId);});});
                panel.hidden=!group;panel.querySelectorAll('input,select,textarea,button').forEach(function (field) {field.disabled=!group;});
                form.querySelectorAll('[data-group-guarantee], [data-group-confirmation], [data-group-agreement-upload], [data-joint-signing]').forEach(function(node){node.hidden=!shared;node.querySelectorAll('input,button').forEach(function(field){field.disabled=!shared;});});
                if(memberPanel){
                    memberPanel.hidden=!separate;
                    memberPanel.querySelectorAll('input,select,textarea').forEach(field=>field.disabled=!separate);
                    const principal=form.querySelector('[data-single-principal]');
                    principal.hidden=separate;principal.querySelector('input').required=!separate;
                    const loanMode=form.elements.loanMode;
                    const mode=loanMode?.querySelector('option[value="CUSTOM"]');
                    if(mode)mode.disabled=separate;
                    if(separate && loanMode?.value==='CUSTOM'){
                        loanMode.value='CONFIGURED';
                        loanMode.dispatchEvent(new Event('change',{bubbles:true}));
                    }
                    form.querySelectorAll('[data-evidence-fields]').forEach(box=>{
                        box.hidden=separate;box.querySelectorAll('input,select,textarea').forEach(field=>field.disabled=separate);
                    });
                }
                var draft=form.querySelector('[data-recording-draft]');if(group&&draft)draft.disabled=false;
            }
            async function load() {
                var sequence=++request;if(pending)pending.abort();error.hidden=true;
                const preserve=selectedGroup===select.value;
                if(!preserve && isMemberLoan())renderPeople([],false);
                selectedGroup=select.value;
                panel.removeAttribute('aria-busy');
                form.elements['groupApplication.expectedVersion'].value='';
                form.elements['groupApplication.checked'].checked=false;clearAgreement();
                if(!select.value)return;
                pending=new AbortController();panel.setAttribute('aria-busy','true');
                try {
                    var response=await fetch(form.dataset.groupRoot+'/'+encodeURIComponent(select.value),{workspaceRead:true,credentials:'same-origin',headers:{Accept:'application/json'},signal:pending.signal});
                    if(sequence!==request)return;
                    if(window.WorkspaceNavigation?.showDenial?.(response,panel))return;
                    if(!response.ok)throw new Error('group');var context=await response.json();if(sequence!==request)return;var data=context.setup;
                    form.elements['groupApplication.expectedVersion'].value=data.version;
                    if(isMemberLoan())renderPeople(data.people||[],preserve);
                    toggle();
                } catch (failure) {if(failure.name!=='AbortError'&&sequence===request)error.hidden=false;}
                finally {if(sequence===request)panel.removeAttribute('aria-busy');}
            }
            form.addEventListener('change',toggle);
            kind.addEventListener('change',()=>{
                if(form.dataset.groupLoanModel==='MEMBER' && principal){
                    if(isMemberLoan()){
                        individualAmount=principal.value;
                        if(!memberRows.length && select.value)load();
                        refreshTotals();
                    }else{
                        principal.value=individualAmount;
                        principal.dispatchEvent(new Event('input',{bubbles:true}));
                    }
                }
            });
            if(error){select.addEventListener('change',load);form.querySelector('[data-group-retry]').addEventListener('click',load);}
            toggle();
        });
    }
    if(window.WorkspaceNavigation)window.WorkspaceNavigation.onReady(initialize);else if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',function(){initialize(document);});else initialize(document);
}());
