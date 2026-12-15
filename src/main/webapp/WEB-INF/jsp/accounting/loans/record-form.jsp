<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ include file="support.jspf" %>
<nav class="erp-page-path"><a href="<c:url value='/finance/loan-records' />"><spring:message code="recording.register.LOAN" /></a><span aria-hidden="true">&#8250;</span><span aria-current="page"><spring:message code="${not empty editingLoanId ? 'common.edit' : empty recordForm.topUpSourceLoanId ? 'recording.create.LOAN' : 'recording.topUp.create'}" /></span></nav>
<div class="erp-page-header" data-aws-page-header><h1 class="erp-page-title"><spring:message code="${not empty editingLoanId ? 'common.edit' : empty recordForm.topUpSourceLoanId ? 'recording.create.LOAN' : 'recording.topUp.create'}" /></h1></div>
<div class="accounting-workspace accounting-create-workspace"><c:url value="${empty editingLoanId ? '/finance/loan-records' : '/finance/loan-records/'.concat(editingLoanId).concat('/edit')}" var="saveUrl" />
<c:url value="${empty editingLoanId ? '/finance/loan-recording/quote' : '/finance/loan-records/'.concat(editingLoanId).concat('/edit/quote')}" var="recordingQuoteUrl" />
<form:form modelAttribute="recordForm" action="${saveUrl}" method="post" enctype="multipart/form-data" data-loan-form="true" data-quote-url="${recordingQuoteUrl}" data-simple-group="true" data-group-loan-model="${not empty editingLoanId ? 'SHARED' : recordForm.expectedGroupLoanModel}" data-group-root="${pageContext.request.contextPath}/finance/loan-recording/groups" data-resource-form-page="true" data-workspace-submit="recover" data-workspace-field-errors="true" cssClass="accounting-create-form"><form:hidden path="requestKey" /><form:hidden path="correctionOf" /><form:hidden path="applicationId"/><form:hidden path="expectedVersion"/><form:hidden path="expectedGroupLoanModel"/><c:if test="${not empty recordForm.topUpSourceLoanId}"><form:hidden path="topUpSourceLoanId" /><form:hidden path="clientId" /></c:if>
<spring:message code="recording.attachments.help" var="recordingAttachmentHelp" />
<spring:message code="applications.add" var="recordingAddLabel" />
<spring:message code="applications.guarantors" var="recordingGuarantorsLabel" />
<spring:message code="simpleGroup.extraGuarantors" var="recordingExtraGuarantorsLabel" />
<spring:message code="recording.addGuarantor" text="${recordingAddLabel}" var="recordingAddGuarantorLabel" />
<spring:message code="simpleGroup.addExtraGuarantor" var="recordingAddExtraGuarantorLabel" />
<spring:message code="applications.documents" var="recordingDocumentsLabel" />
<spring:message code="recording.attachmentsTab" text="${recordingDocumentsLabel}" var="recordingAttachmentsLabel" />
<c:url var="recordingValidationUrl" value="${empty editingLoanId ? '/finance/loan-recording/validate-step' : '/finance/loan-records/'.concat(editingLoanId).concat('/edit/validate-step')}" />
<div class="recording-application-evidence" data-recording-evidence data-root="<c:url value='/finance/loan-recording/evidence'/>" data-validate-url="<c:out value='${recordingValidationUrl}' />" data-validation-unavailable="<spring:message code='recording.validation.unavailable' htmlEscape='true'/>" data-error="<spring:message code='applications.error.details'/>" data-upload-limit="<spring:message code='recording.attachmentLimit' text='${recordingAttachmentHelp}' htmlEscape='true'/>" data-select-placeholder="<c:out value='${chooseLabel}' />">
<nav class="recording-wizard-nav" data-recording-steps aria-label="<spring:message code='applications.title'/>" hidden>
<ol>
<c:forEach items="${['loan','guarantors','collateral','attachments']}" var="step" varStatus="status">
<li><button type="button" data-recording-step-button aria-controls="recording-panel-${step}">
    <span class="recording-step-number" aria-hidden="true">${status.count}</span>
    <span>
    <c:choose>
        <c:when test="${step=='attachments'}"><c:out value="${recordingAttachmentsLabel}" /></c:when>
        <c:when test="${step=='loan'}"><spring:message code="recording.loanDetails" /></c:when>
        <c:when test="${step=='guarantors'}"><span data-guarantor-label data-individual-label="<c:out value='${recordingGuarantorsLabel}'/>" data-group-label="<c:out value='${recordingExtraGuarantorsLabel}'/>"><c:out value="${recordForm.loanFor=='GROUP'?recordingExtraGuarantorsLabel:recordingGuarantorsLabel}" /></span></c:when>
        <c:otherwise><spring:message code="applications.${step}" /></c:otherwise>
    </c:choose>
    </span>
</button></li>
</c:forEach>
</ol>
</nav>
<div class="recording-wizard-content">
<section class="recording-loan-panel" data-validation-step id="recording-panel-loan" aria-labelledby="loan-basic-information">
<c:if test="${not empty recordForm.topUpSourceLoanId}"><%@ include file="topup-quote.jspf" %></c:if>
<section class="accounting-section" aria-labelledby="loan-basic-information"><h2 id="loan-basic-information" tabindex="-1" data-recording-step-heading><spring:message code="recording.loanDetails" /></h2><div class="loan-form-grid">
<c:choose><c:when test="${not empty editingLoanId or not empty recordForm.applicationId or not empty recordForm.topUpSourceLoanId or not empty recordForm.correctionOf}"><form:hidden path="loanFor" /></c:when><c:otherwise><label><spring:message code="simpleGroup.loanFor" /><form:select path="loanFor" cssClass="aws-control"><form:option value="INDIVIDUAL"><spring:message code="simpleGroup.individual" /></form:option><form:option value="GROUP"><spring:message code="simpleGroup.groupLoan" /></form:option></form:select></label></c:otherwise></c:choose>
<%@ include file="simple-group-fields.jspf" %>
<div data-individual-loan data-loan-choice data-category="clients"><label for="clientId"><spring:message code="recording.client" /><form:select path="clientId" id="clientId" required="required" disabled="${not empty recordForm.topUpSourceLoanId}" cssClass="aws-control" data-choice-select="true"><form:option value="" label="${chooseLabel}" /><c:if test="${not empty recordForm.clientId}"><form:option value="${recordForm.clientId}" data-client-kind="${selectedClientType}" label="${empty topUpQuote ? (empty selectedClientLabel ? recordForm.clientId : selectedClientLabel) : topUpQuote.client}" /></c:if></form:select></label><%@ include file="choice-search.jspf" %></div>
<%@ include file="primary-officer.jspf" %>
<div data-loan-choice data-category="${empty recordForm.topUpSourceLoanId ? 'products' : 'top-up-products'}"><label for="productId"><spring:message code="recording.product" /><form:select path="productId" id="productId" required="required" cssClass="aws-control" data-choice-select="true"><form:option value="" label="${chooseLabel}" /><c:if test="${not empty recordForm.productId}"><form:option value="${recordForm.productId}" label="${empty selectedProduct ? recordForm.productId : selectedProduct.label}" data-monthly-minimum="${selectedProduct.monthlyMinimum}" data-repayment-frequency="${selectedProduct.repaymentFrequency}" data-tenure-unit="${selectedProduct.tenureUnit}" data-minimum-amount="${selectedProduct.minimumAmount}" data-maximum-amount="${selectedProduct.maximumAmount}" data-minimum-tenure="${selectedProduct.minimumTenure}" data-maximum-tenure="${selectedProduct.maximumTenure}" /></c:if></form:select></label><%@ include file="choice-search.jspf" %></div>
<label for="applicationDate"><spring:message code="recording.applicationDate" /><form:input path="applicationDate" id="applicationDate" type="date" cssClass="aws-control" required="required" /></label>
<label for="purpose"><spring:message code="recording.purpose" /><form:input path="purpose" id="purpose" maxlength="500" cssClass="aws-control" required="required" /></label>
<div data-evidence-fields>
<c:forEach items="${evidenceProduct.fields}" var="field" varStatus="index">
<div><label for="recording-field-${index.index}"><spring:message code="${field.labelKey}" text="${field.name}"/> ${field.required?'*':''}</label>
<c:choose><c:when test="${not empty field.enumOptions or field.type=='boolean'}"><select class="aws-control" id="recording-field-${index.index}" ${field.required?'required':''} name="applicationDetails.fields[<c:out value='${field.name}'/>]"><option value=""><spring:message code="applications.select"/></option><c:choose><c:when test="${field.type=='boolean'}"><option value="true" ${recordForm.applicationDetails.fields[field.name]=='true'?'selected':''}><spring:message code="common.yes"/></option><option value="false" ${recordForm.applicationDetails.fields[field.name]=='false'?'selected':''}><spring:message code="common.no"/></option></c:when><c:otherwise><c:forEach items="${field.enumOptions}" var="option"><option value="<c:out value='${option}'/>" ${recordForm.applicationDetails.fields[field.name]==option?'selected':''}><c:out value="${option}"/></option></c:forEach></c:otherwise></c:choose></select></c:when>
<c:when test="${field.type=='textarea'}"><textarea class="aws-control" id="recording-field-${index.index}" ${field.required?'required':''} name="applicationDetails.fields[<c:out value='${field.name}'/>]" rows="2" maxlength="1000"><c:out value="${recordForm.applicationDetails.fields[field.name]}"/></textarea></c:when>
<c:otherwise><input class="aws-control" id="recording-field-${index.index}" ${field.required?'required':''} name="applicationDetails.fields[<c:out value='${field.name}'/>]" data-amount-input="${field.type=='number'}" type="${field.type=='number' or field.type=='integer'?'number':field.type=='date'?'date':'text'}" step="${field.type=='integer'?'1':'0.01'}" maxlength="1000" value="<c:out value='${recordForm.applicationDetails.fields[field.name]}'/>"/></c:otherwise></c:choose></div>
</c:forEach>
</div>
</div>
</section>
<%@ include file="member-group-fields.jspf" %>
<section class="accounting-section loan-repayment-terms"><h2><spring:message code="recording.terms" /></h2><div class="loan-form-grid">
<form:hidden path="tenureUnit" id="tenureUnit" />
<p data-open-period hidden><spring:message code="recording.frequency" /> · <span></span></p>
<label data-monthly-minimum hidden><spring:message code="minimumLoan.principal"/> (TZS)<form:input path="monthlyPrincipalMinimum" type="number" min="0.01" step="0.01" cssClass="aws-control"/></label>
<label for="tenureValue" data-tenure-number ${empty recordForm.tenureUnit ? 'hidden' : ''}><span data-tenure-label data-empty="<spring:message code='recording.tenureValue' />" data-days="<spring:message code='recording.tenureValue.DAYS' />" data-weeks="<spring:message code='recording.tenureValue.WEEKS' />" data-biweeks="<spring:message code='recording.tenureValue.BIWEEKS' />" data-months="<spring:message code='recording.tenureValue.MONTHS' />" data-years="<spring:message code='recording.tenureValue.YEARS' />"><spring:message code="recording.tenureValue${recordForm.tenureUnit eq 'DAYS' ? '.DAYS' : recordForm.tenureUnit eq 'WEEKS' ? '.WEEKS' : recordForm.tenureUnit eq 'BIWEEKS' ? '.BIWEEKS' : recordForm.tenureUnit eq 'MONTHS' ? '.MONTHS' : recordForm.tenureUnit eq 'YEARS' ? '.YEARS' : ''}" /></span><form:input path="tenureValue" id="tenureValue" aria-describedby="loan-tenure-limits" type="number" min="1" step="1" cssClass="aws-control" required="required" /><small id="loan-tenure-limits" class="loan-field-hint" data-product-tenure-limits hidden aria-live="polite"><spring:message code="newloan.allowedTenureRange" /> <span data-limit-min></span> <spring:message code="common.to" /> <span data-limit-max></span> <span data-limit-unit></span></small></label>
</div><div class="loan-form-grid loan-amount-row"><label for="principal" data-single-principal><spring:message code="${empty recordForm.topUpSourceLoanId ? 'recording.loanAmount' : 'recording.topUp.additional'}" /> (TZS)<form:input path="${empty recordForm.topUpSourceLoanId?'principal':'topUpAdditionalAmount'}" id="principal" aria-describedby="loan-amount-limits" type="number" data-amount-input="true" min="0.01" step="0.01" cssClass="aws-control" required="required" /><small id="loan-amount-limits" class="loan-field-hint" data-product-amount-limits data-unavailable="<spring:message code='recording.unavailable' />" hidden aria-live="polite"><spring:message code="${empty recordForm.topUpSourceLoanId?'newloan.allowedRange':'recording.topUp.principalRange'}" /> TZS <span data-limit-min></span> <spring:message code="common.to" /> <span data-limit-max></span></small></label>
<div data-interest-preview aria-live="polite" data-error="<spring:message code='recording.quoteError' />" data-days="<spring:message code='recording.tenure.DAYS' />" data-weeks="<spring:message code='recording.tenure.WEEKS' />" data-biweeks="<spring:message code='recording.tenure.BIWEEKS' />" data-months="<spring:message code='recording.tenure.MONTHS' />" data-years="<spring:message code='recording.tenure.YEARS' />"><span class="loan-interest-label loan-quote-heading"><span data-quote-label data-interest="<spring:message code='recording.contractInterest'/>" data-monthly="<spring:message code='minimumLoan.estimate'/>"><spring:message code="recording.contractInterest" /></span> (TZS) <span data-interest-spinner role="status" aria-label="<spring:message code='common.loading' />" hidden><span class="app-loading-spinner" data-loading-size="small" aria-hidden="true"></span></span></span><output data-interest-value>&#8212;</output><p data-interest-description role="alert" hidden></p><p data-approved-rate hidden data-label="<spring:message code='recording.rate' />" data-basis="<spring:message code='recording.basis.ANNUAL' />"></p></div>
</div></section>
<section class="loan-schedule-preview accounting-section" data-schedule-preview hidden aria-labelledby="loan-schedule-heading"><h2 id="loan-schedule-heading"><spring:message code="repayment.estimatedSchedule" /></h2><p><span data-schedule-summary data-biweekly="<spring:message code='recording.frequency.BIWEEKLY' />" data-biweekly-period="<spring:message code='repayment.period.BIWEEKLY' />" data-monthly="<spring:message code='recording.frequency.MONTHLY' />" data-weekly="<spring:message code='recording.frequency.WEEKLY' />" data-weekly-period="<spring:message code='repayment.period.WEEKLY' />" data-monthly-period="<spring:message code='repayment.period.MONTHLY' />"></span> · <spring:message code="recording.beforeDisbursement" /></p><div class="erp-table-scroll erp-table-scroll-sm" role="region" tabindex="0" aria-labelledby="loan-schedule-heading"><table class="erp-table" data-table-sort-mode="local"><thead><tr><th scope="col">#</th><th scope="col"><spring:message code="recording.dueDate" /></th><th scope="col"><spring:message code="repayment.beginningBalance" /> (TZS)</th><th scope="col"><spring:message code="repayment.scheduledPayment" /> (TZS)</th><th scope="col"><spring:message code="recording.principal" /> (TZS)</th><th scope="col"><spring:message code="recording.interest" /> (TZS)</th><th scope="col"><spring:message code="repayment.endingBalance" /> (TZS)</th></tr></thead><tbody data-schedule-rows></tbody><tfoot><tr><th scope="row" colspan="4"><spring:message code="voucher.total" /></th><td><strong data-schedule-principal-total></strong></td><td><strong data-schedule-interest-total></strong></td><td></td></tr></tfoot></table></div></section>
<c:if test="${empty recordForm.applicationId}"><%@ include file="charges-form.jspf" %></c:if>
<%@ include file="penalty-agreement.jspf" %>
<c:if test="${empty recordForm.topUpSourceLoanId and recordForm.loanFor!='GROUP'}"><%@ include file="collection-methods.jspf" %></c:if>
<c:if test="${not empty recordForm.applicationId}"><section class="accounting-section" data-intake-fees hidden><h2><spring:message code="applications.quote"/></h2><dl class="erp-detail-facts"><c:forEach items="${['applicationFee','processingFee','insuranceFee','totalDeductions']}" var="fee"><div><dt><spring:message code="applications.quote.${fee}"/></dt><dd data-intake-fee="${fee}"></dd></div></c:forEach></dl></section></c:if>
<p class="erp-field-error" data-recording-step-error role="alert" tabindex="-1" hidden></p>
<c:if test="${step eq 'loan'}"><a href="<c:url value='/finance/loan-records/new' />" data-reload-group-form hidden><spring:message code="recording.reloadGroupForm" /></a></c:if>
</section>
<%@ include file="recording-evidence-panels.jspf" %>
</div>
</div>
<spring:hasBindErrors name="recordForm">
<div data-workspace-response-error>
<c:if test="${not empty errors.globalErrors}"><div class="loan-error-summary" role="alert" tabindex="-1" data-workspace-global-error><form:errors /></div></c:if>
<c:if test="${groupModelChanged}"><c:url value="/finance/loan-records/new" var="reloadGroupFormUrl"><c:if test="${not empty recordForm.groupApplication.groupId}"><c:param name="groupId" value="${recordForm.groupApplication.groupId}" /></c:if></c:url><a href="<c:out value='${reloadGroupFormUrl}' />" data-workspace-error-link><spring:message code="recording.reloadGroupForm" /></a></c:if>
<div hidden><c:forEach items="${errors.fieldErrors}" var="fieldError"><span class="coa-error" data-field-error-for="<c:out value='${fieldError.field}'/>"><spring:message message="${fieldError}" htmlEscape="true" /><c:if test="${fieldError.code=='recording.error.officerChanged'}"> <button type="button" class="app-btn btn-neutral" data-refresh-officer><spring:message code="officer.refresh"/></button></c:if></span></c:forEach></div>
</div>
</spring:hasBindErrors>
<c:if test="${empty editingLoanId}">
    <input type="hidden" name="workflowRevision" value="<c:out value='${workflowRevision}' />" />
    <c:url value="/finance/loan-recording/workflow" var="loanWorkflowUrl" />
    <p data-recording-workflow="${loanWorkflowUrl}" aria-live="polite"
       data-load-error="<spring:message code='office.reviewLoadError' htmlEscape='true' />"><c:out value="${workflowLabel}" /></p>
</c:if>
<div class="accounting-actions loan-form-actions" data-form-actions><a class="app-btn btn-neutral" href="<c:url value="${empty editingLoanId ? '/finance/loan-records' : '/finance/loan-records/'.concat(editingLoanId)}" />"><spring:message code="common.cancel" /></a><c:if test="${empty editingLoanId}"><sec:authorize access="@access.has(principal,'CLIENT_ONBOARDING_UPDATE')"><button type="submit" class="app-btn btn-neutral" name="action" value="draft" formnovalidate data-recording-draft><spring:message code="applications.save"/></button></sec:authorize></c:if><button type="button" class="app-btn btn-neutral" data-recording-previous hidden><spring:message code="common.previous" /></button>
<button type="button" class="app-btn btn-launch" data-recording-next hidden><spring:message code="common.next" /></button>
<button type="submit" class="app-btn btn-launch" name="action" value="${empty editingLoanId ? 'send' : 'save'}" data-recording-submit><spring:message code="${not empty editingLoanId ? 'kyc.saveChanges' : 'loanGroups.send'}" /></button></div>
</form:form>
<c:if test="${not empty savedApplicationDocuments}">
<c:forEach items="${savedApplicationDocuments}" var="file" varStatus="index">
<form id="recording-remove-${index.index}" method="post" action="<c:url value='/finance/loan-records/applications/${recordForm.applicationId}/documents/${file.id}/remove'/>"
 data-confirm-message="<spring:message code='applications.confirmRemoveDocument'/>">
<input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}"/><input type="hidden" name="requestKey" value="${recordForm.requestKey}"/><input type="hidden" name="expectedVersion" value="${recordForm.expectedVersion}"/>
</form>
</c:forEach><%@ include file="../../fragments/confirm-modal.jspf" %></c:if>
</div><%@ include file="../../fragments/attachment-dropzone.jspf" %><%@ include file="../accounting-form-support.jspf" %><script src="<c:url value='/js/loan-recording.js' />" defer></script><script src="<c:url value='/js/client-primary-officer.js' />" defer></script><script src="<c:url value='/js/loan-recording-evidence.js' />" defer></script><script src="<c:url value='/js/loan-charges.js' />" defer></script><script src="<c:url value='/js/loan-topup.js' />" defer></script><%@ include file="../../fragments/footer.jspf" %>

<script src="<c:url value='/js/simple-group-loans.js' />" defer></script>
