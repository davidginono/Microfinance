/* Stage documents on the staff client creation form until it is saved. */
(() => {
    'use strict';
    const ready = window.WorkspaceNavigation?.onReady || (fn => document.readyState === 'loading' ? document.addEventListener('DOMContentLoaded', fn, {once:true}) : fn());
    ready(() => document.querySelectorAll('form[data-onboarding-form="create"]').forEach(profile => {
        if (typeof HTMLDialogElement === 'undefined' || !HTMLDialogElement.prototype.showModal) return;
        const link = profile.querySelector('[data-profile-add-documents]'), labels = profile.querySelector('[data-profile-wizard-labels]')?.dataset;
        const stagedSource = profile.querySelector('[data-profile-creation-files]');
        if (!labels || !link || !stagedSource || typeof DataTransfer === 'undefined' || profile.dataset.uploadReady) return;
        profile.dataset.uploadReady = 'true';
        const node = (tag, text, className) => {const el = document.createElement(tag);if (text !== undefined) el.textContent = text;if (className) el.className = className;return el;};
        let dialog;
        const savedList = profile.querySelector('[data-profile-document-list]');
        const number = new Intl.NumberFormat(document.documentElement.lang || 'en', {maximumFractionDigits:1});
        const date = new Intl.DateTimeFormat('en-GB', {timeZone:'Africa/Dar_es_Salaam',day:'2-digit',month:'2-digit',year:'numeric'});
        const fileSize = bytes => bytes < 1024 ? number.format(bytes)+' B' : bytes < 1024*1024 ? number.format(bytes/1024)+' KB' : number.format(bytes/(1024*1024))+' MB';
        const fileToken = (file, index, previews) => {
            const displayName = file.name.replace(/\\/g,'/').split('/').pop();
            const token = node('div', undefined, 'kyc-upload-token');
            const details = node('div', undefined, 'kyc-upload-details');
            const name = node('p', displayName, 'kyc-upload-name');
            name.dataset.profileFileName = '';
            const metadata = node('dl', undefined, 'kyc-upload-metadata');
            const detail = (label, value) => {
                const pair = node('div');pair.append(node('dt',label),node('dd',value));metadata.append(pair);
            };
            detail(labels.fileSize,fileSize(file.size));
            if (Number.isFinite(file.lastModified)) detail(labels.fileModified,date.format(new Date(file.lastModified)));
            details.append(name,metadata);
            let preview;
            if (URL.createObjectURL) {
                preview = URL.createObjectURL(file);previews.add(preview);
                const image = node('img',undefined,'kyc-upload-thumbnail');
                image.src = preview;image.alt = '';image.loading = 'lazy';image.decoding = 'async';
                image.addEventListener('error',()=>image.hidden = true);token.append(image);
            }
            const remove = node('button', undefined, 'erp-icon-btn kyc-upload-remove');remove.type = 'button';
            remove.innerHTML = '<svg class="console-icon" viewBox="0 0 16 16" aria-hidden="true" focusable="false"><path d="M3 3l10 10M13 3L3 13"/></svg>';
            const removeLabel = labels.removeSelected.replace('{0}',String(index)).replace('{1}',displayName);
            remove.setAttribute('aria-label',removeLabel);remove.title = removeLabel;
            token.append(details,remove);
            return {token,detail,remove,preview};
        };
        let staged = [];
        const stagedPreviews = new Set();
        const releaseStagedPreviews = () => {
            stagedPreviews.forEach(url => URL.revokeObjectURL(url));stagedPreviews.clear();
        };
        function renderStaged() {
            releaseStagedPreviews();
            if (!staged.length) {savedList.replaceChildren(node('p',labels.noDocuments));return;}
            const list = node('ul',undefined,'kyc-upload-queue');list.setAttribute('aria-label',labels.selectedImages);
            const payload = node('div');payload.hidden = true;
            const categoryLabel = stagedSource.querySelector('select').closest('label').querySelector('span').textContent;
            const expiryLabel = stagedSource.querySelector('input[type="date"]').closest('label').querySelector('span').textContent;
            staged.forEach(({file,category,categoryText,expiry},index) => {
                const item = node('li',undefined,'kyc-upload-row');item.dataset.profileDocument = '';
                const {token,detail,remove} = fileToken(file,index+1,stagedPreviews);
                detail(categoryLabel,categoryText);
                if (expiry) detail(expiryLabel,expiry.split('-').reverse().join('/'));
                remove.addEventListener('click',()=>{
                    staged.splice(index,1);renderStaged();profile.dispatchEvent(new Event('change',{bubbles:true}));
                    (savedList.querySelector('.kyc-upload-remove') || link).focus();
                });
                item.append(token);list.prepend(item);
                const fileInput = node('input');fileInput.type = 'file';fileInput.name = `documents[${index}].file`;
                const transfer = new DataTransfer();transfer.items.add(file);fileInput.files = transfer.files;
                payload.append(fileInput);
                for (const [field,value] of [['category',category],['expiresOn',expiry]]) {
                    if (!value) continue;
                    const input = node('input');input.type = 'hidden';input.name = `documents[${index}].${field}`;input.value = value;payload.append(input);
                }
            });
            savedList.replaceChildren(list,payload);
        }
        stagedSource.remove();
        link.hidden = false;
        renderStaged();
        const close = () => dialog?.close();
        function open() {
            if (dialog?.open) return;
            const previews = new Set();
            const overflow = document.body.style.overflow;
            const rootOverflow = document.documentElement.style.overflow;
            dialog = node('dialog', undefined, 'app-modal-panel kyc-upload-dialog');dialog.setAttribute('aria-labelledby', 'profile-upload-title');
            const header = node('div', undefined, 'app-modal-header'), title = node('h2', link.textContent.trim(), 'erp-panel-title');title.id = 'profile-upload-title';
            const dismiss = node('button', '×', 'app-modal-close');dismiss.type = 'button';dismiss.setAttribute('aria-label', labels.close);dismiss.addEventListener('click', close);
            header.append(title, dismiss);const body = node('div', undefined, 'app-modal-body');dialog.append(header, body);document.body.append(dialog);
            document.body.style.overflow = 'hidden';document.documentElement.style.overflow = 'hidden';dialog.showModal();
            const fail = (message, anchor) => {
                let error = body.querySelector('[data-upload-error]');
                if (!error) {
                    error = node('div', undefined, 'console-message');
                    error.dataset.uploadError = '';
                    error.dataset.messageType = 'error';
                    error.setAttribute('role', 'alert');
                    error.tabIndex = -1;
                }
                error.textContent = message;
                if (anchor) anchor.after(error);
                else (body.querySelector('form') || body).append(error);
                window.ConsoleResourceDetails?.init(dialog);
                error.focus();
            };
            dialog.addEventListener('close', () => {
                previews.forEach(url => URL.revokeObjectURL(url));
                dialog.remove();
                document.body.style.overflow = overflow;
                document.documentElement.style.overflow = rootOverflow;
                link.focus();
            }, {once:true});
            try {
                const sourcePicker = stagedSource.querySelector('input[type="file"]');
                const maxBytes = Number(sourcePicker.dataset.uploadMaxBytes), remainingFiles = Number(sourcePicker.dataset.uploadRemainingFiles), remainingBytes = Number(sourcePicker.dataset.uploadRemainingBytes);
                const categoryTemplate = stagedSource.querySelector('select'), expiryTemplate = stagedSource.querySelector('input[type="date"]');
                const categoryLabel = categoryTemplate.closest('label').querySelector('span').textContent;
                const expiryLabel = expiryTemplate.closest('label').querySelector('span').textContent;
                const form = node('form', undefined, 'kyc-client-form');form.id = 'profile-document-upload-form';form.dataset.nativeNavigation = '';
                const pickerField = node('div', undefined, 'kyc-field'), pickerLabel = node('label', undefined, 'kyc-field'), picker = node('input');picker.id = 'profile-upload-images';pickerLabel.htmlFor = picker.id;picker.type = 'file';picker.multiple = true;picker.accept = '.png,.jpg,.jpeg';picker.hidden = true;pickerLabel.append(node('span', labels.fileLabel));
                const dropzone = node('div', undefined, 'kyc-upload-dropzone'), choose = node('button', labels.chooseFiles, 'app-btn btn-neutral');choose.type = 'button';choose.addEventListener('click', () => picker.click());dropzone.append(node('span', labels.dropImages), choose, picker);
                const help = node('p', stagedSource.querySelector('.kyc-field-hint')?.textContent || sourcePicker.dataset.uploadFileError, 'kyc-field-hint');help.id = 'profile-upload-help';choose.setAttribute('aria-describedby',help.id);pickerField.append(pickerLabel,dropzone,help);
                const queue = node('ul', undefined, 'kyc-upload-queue');queue.setAttribute('aria-label',labels.selectedImages);
                choose.dataset.profileChoose = '';
                const actions = node('div', undefined, 'app-modal-actions');
                const cancel = node('button', labels.cancel, 'app-btn btn-neutral');cancel.type = 'button';cancel.addEventListener('click', close);
                const submit = node('button', labels.done, 'app-btn btn-launch');
                submit.type = 'submit';
                submit.setAttribute('form', form.id);
                actions.append(cancel, submit);
                form.append(pickerField, queue);
                body.append(form);
                dialog.append(actions);
                const rows = [];
                let tokenIndex = 0;
                const update = () => {
                    queue.hidden = !rows.length;
                    submit.hidden = !rows.length && !staged.length;
                };
                const addFiles = (incoming, initial = []) => {
                    if (!incoming.length) return;
                    const invalid = incoming.find(file => !/\.(png|jpe?g)$/i.test(file.name) || file.size<1 || file.size>maxBytes);
                    if(invalid){fail(invalid.name+': '+sourcePicker.dataset.uploadFileError,pickerField);picker.value='';return;}
                    if(rows.length+incoming.length>remainingFiles || [...rows.map(row=>row.file),...incoming].reduce((total,file)=>total+file.size,0)>remainingBytes){fail(sourcePicker.dataset.uploadLimitError,pickerField);picker.value='';return;}
                    body.querySelector('[data-upload-error]')?.remove();
                    for (const [index,file] of incoming.entries()) {
                        const item = node('li', undefined, 'kyc-upload-row');
                        const {token,remove,preview} = fileToken(file,++tokenIndex,previews);
                        const category = categoryTemplate.cloneNode(true), expiry = expiryTemplate.cloneNode(true);
                        if (initial[index]) {category.value = initial[index].category;expiry.value = initial[index].expiry;}
                        category.removeAttribute('id');expiry.removeAttribute('id');category.name = '';expiry.name = '';category.dataset.nativeSelect = 'true';
                        const categoryField = node('label', undefined, 'kyc-field'), expiryField = node('label', undefined, 'kyc-field');
                        categoryField.append(node('span',categoryLabel),category);expiryField.append(node('span',expiryLabel),expiry);
                        const row = {file,category,expiry,preview};
                        const refresh = () => {const photo = ['PROFILE_PHOTO','SPOUSE_PHOTO'].includes(category.value);expiryField.hidden = photo;expiry.disabled = photo;if (photo) expiry.value = '';};
                        category.addEventListener('change', refresh);
                        refresh();
                        remove.addEventListener('click', () => {
                            const adjacent = item.nextElementSibling || item.previousElementSibling;
                            rows.splice(rows.indexOf(row), 1);
                            if (row.preview) {URL.revokeObjectURL(row.preview);previews.delete(row.preview);}
                            item.remove();
                            update();
                            (adjacent?.querySelector('.kyc-upload-remove:not(:disabled)') || choose).focus();
                        });
                        item.append(token, categoryField, expiryField);
                        // Display newest selections first while uploading in selection order.
                        queue.prepend(item);
                        rows.push(row);
                    }
                    picker.value = '';update();window.refreshEnhancedSelects?.(queue);
                    body.scrollTop = 0;
                    queue.firstElementChild.scrollIntoView?.({block:'nearest'});
                };
                picker.addEventListener('change', () => addFiles([...picker.files]));
                dropzone.addEventListener('dragover',event=>{event.preventDefault();dropzone.classList.add('is-dragging');});
                dropzone.addEventListener('dragleave',event=>{if(!dropzone.contains(event.relatedTarget))dropzone.classList.remove('is-dragging');});
                dropzone.addEventListener('drop',event=>{event.preventDefault();event.stopPropagation();dropzone.classList.remove('is-dragging');addFiles([...(event.dataTransfer?.files || [])]);});
                form.addEventListener('submit', event => {
                    event.preventDefault();
                    event.stopPropagation();
                    staged = rows.map(({file,category,expiry}) => ({
                        file, category:category.value, categoryText:category.selectedOptions[0].textContent, expiry:expiry.value
                    }));
                    renderStaged();
                    profile.dispatchEvent(new Event('change',{bubbles:true}));
                    dialog.close();
                });
                if (staged.length) addFiles(staged.map(row => row.file),staged);
                update();window.FormValidation?.refresh(form);choose.focus();
            } catch {fail(labels.uploadError);}
        }
        link.addEventListener('click', event => {if (event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;event.preventDefault();event.stopPropagation();void open();});
        window.addEventListener('pagehide', event => {
            if (dialog?.open) dialog.close();
            if (!event.persisted) releaseStagedPreviews();
        });
    }));
})();
