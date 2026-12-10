<%@ page pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ taglib prefix="fmt" uri="jakarta.tags.fmt" %>
<%@ taglib prefix="fn" uri="jakarta.tags.functions" %>
<%@ taglib prefix="spring" uri="http://www.springframework.org/tags" %>
<%@ taglib prefix="sec" uri="http://www.springframework.org/security/tags" %>
<%@ include file="../fragments/header.jspf" %>
<%@ include file="../fragments/sidebar.jspf" %>
<%@ include file="../fragments/alerts.jspf" %>
<sec:authorize access="@access.has(principal,'DISBURSEMENT_QUEUE_DISBURSE')" var="canDisburseBatch" />
<sec:authorize access="@access.has(principal,'LOAN_RECORDING_POST')" var="canRecordUpfront" />
<sec:authorize access="@access.has(principal,'ACCOUNTING_BUSINESS_VIEW') and @access.has(principal,'LOAN_RECORDING_VIEW')" var="canReadPv" />
<c:url var="batchUrl" value="/disbursement/batches" />
<c:url var="queueUrl" value="/disbursement/loan-applications" />
<spring:message code="funding.posted" var="fundingPosted" />
<spring:message code="funding.retry" var="fundingRetry" />
<spring:message code="funding.proof" var="fundingProof" />
<spring:message code="funding.blocked" var="fundingBlocked" />
<spring:message code="funding.firstInstallment" var="firstDueLabel" />
<spring:message code="funding.returned" var="fundingReturned" />

<div class="erp-table-wrap" data-aws-table-region data-resource-table="disbursement-queue-1" data-table-track-by="loan" data-table-workspace
     data-table-title-id="disbursement-queue-title" data-funding-queue
     data-batch-url="${batchUrl}" data-posted="<c:out value='${fundingPosted}' />"
     data-retry="<c:out value='${fundingRetry}' />" data-proof="<c:out value='${fundingProof}' />"
     data-blocked="<c:out value='${fundingBlocked}' />" data-first="<c:out value='${firstDueLabel}' />"
     data-returned="<c:out value='${fundingReturned}' />">
    <div class="app-table-titlebar"><h1 class="erp-panel-title" data-workspace-title id="disbursement-queue-title"><spring:message code="disbursement.queue.title" /></h1></div>
    <form action="${queueUrl}" method="get" class="erp-filter-form aws-filter-toolbar" data-aws-filter-toolbar data-table-filter-for="disbursement-queue-1">
        <input type="hidden" name="sort" value="<c:out value='${queueSort}' />" />
        <input type="hidden" name="direction" value="<c:out value='${queueDirection}' />" />
        <label><spring:message code="bankRecon.loan" /><input type="search" name="searchId" value="<c:out value='${queueSearchValue}' />" inputmode="numeric" class="aws-control" /></label>
        <button type="submit" class="app-btn btn-neutral"><spring:message code="common.search" /></button>
    </form>
    <c:if test="${canDisburseBatch or canRecordUpfront}">
        <div data-table-toolbar-for="disbursement-queue-1">
            <c:if test="${canDisburseBatch}"><button type="button" class="app-btn btn-neutral" data-table-command data-batch-open disabled><spring:message code="funding.disburse" /></button></c:if>
            <c:if test="${canDisburseBatch}"><button type="button" class="app-btn btn-neutral" data-table-command data-return-open disabled><spring:message code="funding.return" /></button></c:if>
            <c:if test="${canRecordUpfront}"><button type="button" class="app-btn btn-neutral" data-table-command data-fee-open disabled><spring:message code="funding.recordFee" /></button></c:if>
        </div>
    </c:if>
    <p role="status" data-batch-result hidden></p>
    <div class="erp-table-scroll">
    <table class="erp-table">
        <thead><tr>
            <c:if test="${canDisburseBatch or canRecordUpfront}"><th scope="col"><input type="checkbox" data-batch-all aria-label="<spring:message code='funding.selectPage' />" /></th></c:if>
            <th scope="col" data-table-order="number"><spring:message code="bankRecon.loan" /></th>
            <th scope="col" data-table-order="applicant"><spring:message code="recording.client" /></th>
            <th scope="col" data-table-order="product"><spring:message code="reports.loanProduct" /></th>
            <th scope="col" data-table-order="amount" data-split-group="<spring:message code='common.amount' />"><spring:message code="funding.principal" /></th>
            <th scope="col" data-table-order="deductions" data-split-group="<spring:message code='common.amount' />"><spring:message code="funding.deductions" /></th>
            <th scope="col" data-table-order="payout" data-split-group="<spring:message code='common.amount' />"><spring:message code="funding.payout" /></th>
            <th scope="col" data-table-order="status"><spring:message code="common.status" /></th>
        </tr></thead>
        <tbody>
        <c:forEach items="${apps}" var="app">
            <c:set var="fund" value="${queueFunding[app.id]}" />
            <tr data-funding-row data-loan="${app.id}">
                <c:if test="${canDisburseBatch or canRecordUpfront}">
                    <td><input type="checkbox" data-batch-loan value="${app.id}"
                        data-fundable="${canDisburseBatch and fund.selectable and fund.feePaid}"
                        data-returnable="${canDisburseBatch and fund.selectable}"
                        data-fee-due="${canRecordUpfront and fund.upfront and not fund.feePaid and app.status=='READY_FOR_DISBURSEMENT'}"
                        data-fees="<c:out value='${fund.unpaidFees}' />"
                        aria-label="<spring:message code='bankRecon.loan' /> ${app.applicationNumber}"
                        ${(canDisburseBatch and fund.selectable) or (canRecordUpfront and fund.upfront and not fund.feePaid and app.status=='READY_FOR_DISBURSEMENT') ? '' : 'disabled'} /></td>
                </c:if>
                <td><a class="resource-table-id-link" href="<c:url value='/disbursement/loan-applications/${app.id}' />"><c:out value="${empty app.loanId ? app.applicationNumber : app.loanId}" /></a></td>
                <td><c:out value="${app.client}" default="—" /></td>
                <td><c:out value="${app.product}" default="—" /></td>
                <td><fmt:formatNumber value="${app.amount}" minFractionDigits="2" maxFractionDigits="2" /></td>
                <td><c:choose><c:when test="${not empty fund}"><fmt:formatNumber value="${fund.deductions}" minFractionDigits="2" maxFractionDigits="2" />
                    <c:if test="${not empty fund.deductedFees}">
                        <c:forEach items="${fn:split(fund.deductedFees,',')}" var="deducted"><div><spring:message code="charges.kind.${deducted}" /></div></c:forEach>
                    </c:if>
                    </c:when><c:otherwise>—</c:otherwise></c:choose></td>
                <td><c:choose><c:when test="${not empty fund}"><fmt:formatNumber value="${fund.payout}" minFractionDigits="2" maxFractionDigits="2" /></c:when><c:otherwise>—</c:otherwise></c:choose></td>
                <td>
                    <spring:message code="loan.status.${app.status}" text="${app.status}" />
                    <c:if test="${fund.direct}"><div><spring:message code="funding.direct.title" /></div></c:if>
                    <c:if test="${fund.upfront}"><div><spring:message code="${fund.feePaid?'funding.feePaid':'recording.error.upfrontFee'}" /> <c:out value="${fund.feeReferences}" /></div></c:if>
                    <c:if test="${canDisburseBatch and fund.selectable and fund.proof}">
                        <label><spring:message code="funding.proof" /><input type="file" name="proof-${app.id}" data-batch-proof accept=".pdf,.png,.jpg,.jpeg" /></label>
                    </c:if>
                </td>
            </tr>
        </c:forEach>
        <c:if test="${empty apps}"><tr><td colspan="${canDisburseBatch or canRecordUpfront ? 8 : 7}"><div class="resource-table-empty-message"><spring:message code="funding.empty" /></div></td></tr></c:if>
        </tbody>
    </table>
    </div>
    <div data-table-pagination data-page="${queuePage}" data-table-for="disbursement-queue-1">
        <c:forEach items="${['previous','next']}" var="pageDirection">
            <c:if test="${pageDirection=='previous' ? queuePage>0 : queueHasNext}">
                <c:url var="pageUrl" value="/disbursement/loan-applications"><c:param name="page" value="${queuePage+(pageDirection=='previous'?-1:1)}" /><c:param name="searchId" value="${queueSearchValue}" /><c:param name="sort" value="${queueSort}" /><c:param name="direction" value="${queueDirection}" /></c:url>
                <a data-page-direction="${pageDirection}" href="<c:out value='${pageUrl}' />"><spring:message code="common.${pageDirection}" /></a>
            </c:if>
        </c:forEach>
    </div>
    <c:if test="${canDisburseBatch or canRecordUpfront}">
    <dialog class="app-modal-dialog funding-dialog" data-batch-dialog aria-labelledby="funding-dialog-title">
        <form class="app-modal-content" data-funding-form>
            <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}" />
            <input type="hidden" name="key" value="${batchKey}" />
            <div class="app-modal-header"><h2 id="funding-dialog-title"><spring:message code="funding.disburse" /></h2></div>
            <div class="app-modal-scroll">
                <div data-funding-inputs>
                    <div data-loan-choice data-category="money" data-choice-url="${batchUrl}/accounts">
                        <label><spring:message code="funding.account" /><select name="account" class="aws-control" required data-choice-select="true"><option value=""><spring:message code="voucher.choose" /></option></select></label>
                        <%@ include file="../accounting/loans/choice-search.jspf" %>
                    </div>
                    <label><spring:message code="funding.reference" /><input name="reference" maxlength="100" class="aws-control" /></label>
                    <label data-upfront-method hidden><spring:message code="funding.recordFee" /><select name="fee" class="aws-control">
                        <option value="APPLICATION"><spring:message code="charges.kind.APPLICATION" /></option>
                        <option value="PROCESSING"><spring:message code="charges.kind.PROCESSING" /></option>
                    </select></label>
                    <label data-upfront-date hidden><spring:message code="funding.feeDate" /><input type="date" name="feeDate" value="${fundingToday}" max="${fundingToday}" class="aws-control" /></label>
                </div>
                <label data-funding-reason hidden><spring:message code="funding.returnReason" /><textarea name="returnReason" maxlength="500" class="aws-control"></textarea></label>
                <p role="alert" data-funding-error hidden></p>
                <section data-funding-preview hidden>
                    <p><spring:message code="funding.confirmDates" /></p>
                    <dl class="accounting-grid">
                        <div><dt><spring:message code="funding.today" /></dt><dd data-preview-date></dd></div>
                        <div><dt><spring:message code="funding.account" /></dt><dd data-preview-account></dd></div>
                        <div><dt><spring:message code="funding.count" /></dt><dd data-preview-count></dd></div>
                        <div><dt><spring:message code="funding.principal" /></dt><dd data-preview-principal></dd></div>
                        <div><dt><spring:message code="funding.deductions" /></dt><dd data-preview-deductions></dd></div>
                        <div><dt><spring:message code="funding.payout" /></dt><dd data-preview-payout></dd></div>
                    </dl>
                    <ul data-preview-rows></ul>
                </section>
                <section data-funding-vouchers hidden data-voucher-root="<c:url value='/finance/vouchers/payments/' />"
                         data-posting-root="<c:url value='/finance/loan-postings/' />" data-link-vouchers="${canReadPv}"><ul data-voucher-list></ul></section>
            </div>
            <div class="app-modal-footer">
                <button type="button" class="app-btn btn-neutral" data-funding-close><spring:message code="common.close" /></button>
                <button type="submit" class="app-btn btn-neutral" data-funding-quote><spring:message code="voucher.preview" /></button>
                <button type="submit" class="app-btn btn-primary" data-funding-confirm hidden><spring:message code="funding.disburse" /></button>
                <button type="submit" class="app-btn btn-primary" data-funding-fee hidden><spring:message code="funding.recordFee" /></button>
                <button type="submit" class="app-btn btn-primary" data-funding-return hidden><spring:message code="funding.return" /></button>
            </div>
        </form>
    </dialog>
    </c:if>
</div>
<link rel="stylesheet" href="<c:url value='/css/disbursement-batch.css' />" />
<script src="<c:url value='/js/loan-recording.js' />" defer></script>
<script src="<c:url value='/js/disbursement-batch.js?v=20261204-refresh' />" defer></script>
<%@ include file="../fragments/footer.jspf" %>
