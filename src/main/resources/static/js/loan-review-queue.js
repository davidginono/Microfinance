(() => {
    'use strict';

    function init() {
        const region=document.querySelector('[data-review-queue]');
        const dialog=document.querySelector('[data-review-dialog]');
        if(!region || !dialog || region.dataset.reviewReady)return;
        region.dataset.reviewReady='true';

        const table=region.querySelector('table');
        const commands=[...region.querySelectorAll('[data-review-decision]')];
        const form=dialog.querySelector('[data-review-form]');
        const body=dialog.querySelector('[data-review-confirmation]');
        const title=dialog.querySelector('h2');
        const error=dialog.querySelector('[data-review-error]');
        const reason=form.elements.namedItem('reason');
        const reasonLabel=reason.closest('label');
        const submit=dialog.querySelector('[data-review-submit]');
        const reload=dialog.querySelector('[data-review-reload]');
        const closeButtons=[...dialog.querySelectorAll('[data-review-close]')];
        const selected=()=>table.querySelector('[data-review-loan] input[type="checkbox"]:checked')?.closest('tr');
        const sync=()=>{
            const row=selected();
            commands.forEach(command=>{
                const permission = {APPROVE:'canApprove', REJECT:'canReject', VERIFY:'canVerify', RETURN:'canVerify'};
                command.disabled = row?.dataset[permission[command.dataset.reviewDecision]] !== 'true';
            });
        };
        let target, preview, saving=false, loaded=false, refreshOnClose=false;

        function feedback(message,canReload=false) {
            if(message?.code)window.WorkspaceNavigation.renderDenial(error,message);
            else{
                error.classList.remove('workspace-permission-notice');
                delete error.dataset.workspaceDenial;
                error.textContent=message;
            }
            error.hidden=!message;
            reload.hidden=!canReload;
        }

        async function loadConfirmation() {
            preview?.abort();
            const pending=new AbortController();
            preview=pending;
            loaded=false;
            submit.disabled=true;
            feedback('');
            const spinner=document.createElement('span');
            spinner.className='app-loading-spinner';
            spinner.setAttribute('aria-hidden','true');
            body.replaceChildren(spinner);
            body.setAttribute('aria-busy','true');
            try {
                const url=new URL(target.path+'/preview',location.href);
                url.searchParams.set('decision',target.decision);
                const signal=AbortSignal.any([pending.signal,AbortSignal.timeout(20000)]);
                const response=await fetch(url,{workspaceRead:true,signal,headers:{Accept:'text/html'}});
                if(preview!==pending)return;
                const denial=window.WorkspaceNavigation?.denial?.(response);
                if(denial){feedback(denial);return;}
                if(response.status===409 || response.status===403){
                    refreshOnClose=true;
                    feedback(region.dataset.reviewChanged,response.status===409);
                    return;
                }
                if(!response.ok || response.redirected)throw new Error('Confirmation unavailable');
                const page=new DOMParser().parseFromString(await response.text(),'text/html');
                const details=page.querySelector('[data-review-confirmation-content]');
                if(!details)throw new Error('Confirmation unavailable');
                if(preview!==pending || !dialog.open)return;
                body.replaceChildren(document.importNode(details,true));
                reasonLabel.hidden=false;
                loaded=true;
                refreshOnClose=false;
                submit.disabled=false;
            } catch {
                if(preview===pending && !pending.signal.aborted)feedback(region.dataset.reviewError,true);
            } finally {
                if(preview===pending){
                    spinner.remove();
                    body.removeAttribute('aria-busy');
                }
            }
        }

        table.addEventListener('click',event=>{
            if(event.target.closest('input,button,a,select,textarea,label,summary'))return;
            event.target.closest('[data-review-loan]')?.querySelector('input[type="checkbox"]').click();
        });
        table.addEventListener('change',event=>{
            if(event.target.matches('input[type="checkbox"]:checked') && event.target.closest('[data-review-loan]'))
                table.querySelectorAll('[data-review-loan] input[type="checkbox"]:checked').forEach(input=>{
                    if(input!==event.target)input.checked=false;
                });
            sync();
        });
        region.addEventListener('resource-table:reset',sync);
        region.addEventListener('resource-table:updated',sync);
        commands.forEach(command=>command.addEventListener('click',()=>{
            const row=selected();
            if(!row || dialog.open)return;
            target={path:region.dataset.queueUrl+'/'+row.dataset.reviewLoan,decision:command.dataset.reviewDecision};
            title.textContent=command.textContent.trim();
            submit.textContent=title.textContent;
            reason.value='';
            reasonLabel.hidden=true;
            refreshOnClose=false;
            document.body.append(dialog);
            dialog.showModal();
            void loadConfirmation();
        }));

        reload.addEventListener('click',()=>void loadConfirmation());
        closeButtons.forEach(button=>button.addEventListener('click',()=>{if(!saving)dialog.close();}));
        dialog.addEventListener('cancel',event=>{if(saving)event.preventDefault();});
        dialog.addEventListener('close',()=>{
            preview?.abort();
            preview=null;
            body.replaceChildren();
            reason.value='';
            if(refreshOnClose)window.ResourceTable?.refresh(region);
            refreshOnClose=false;
        });
        window.addEventListener('pagehide',()=>{
            preview?.abort();
            refreshOnClose=false;
            dialog.close();
            // Return the dialog to its workspace so navigation can replace it.
            region.after(dialog);
        });

        form.addEventListener('submit',async event=>{
            event.preventDefault();
            if(saving || !loaded)return;
            if(!reason.value.trim()){
                reason.setCustomValidity(reasonLabel.dataset.requiredMessage);
                reason.reportValidity();
                return;
            }
            const data=new URLSearchParams(new FormData(form));
            data.set('decision',target.decision);
            saving=true;
            submit.disabled=true;
            reason.readOnly=true;
            closeButtons.forEach(button=>{button.disabled=true;});
            feedback('');
            const finish=window.AppLoading?.action(submit);
            try {
                const response=await fetch(target.path+'/decide',{
                    method:'POST',workspaceCommand:true,headers:{Accept:'application/json'},body:data,signal:AbortSignal.timeout(65000)
                });
                if(!region.isConnected)return;
                const denial=window.WorkspaceNavigation?.denial?.(response);
                if(denial){loaded=false;feedback(denial);return;}
                const result=response.headers.get('Content-Type')?.includes('application/json')?await response.json():null;
                if(!region.isConnected)return;
                if(response.ok && !response.redirected && result?.message){
                    dialog.close();
                    window.showToast?.('success',result.message,{placement:'workspace'});
                    window.ResourceTable?.refresh(region);
                }else if(response.status===409 || response.status===403){
                    loaded=false;
                    refreshOnClose=true;
                    feedback(result?.message || region.dataset.reviewChanged,response.status===409);
                }else{
                    feedback(result?.message || region.dataset.saveError);
                }
            } catch (error) {
                if(region.isConnected && !error.submissionReported)feedback(region.dataset.saveError);
            } finally {
                finish?.();
                saving=false;
                reason.readOnly=false;
                closeButtons.forEach(button=>{button.disabled=false;});
                submit.disabled=!loaded;
            }
        });
        reason.addEventListener('input',()=>reason.setCustomValidity(''));
        sync();
    }

    if(window.WorkspaceNavigation)window.WorkspaceNavigation.onReady(init);
    else if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',init,{once:true});
    else init();
})();
