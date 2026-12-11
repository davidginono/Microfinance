<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ taglib prefix="loanui" tagdir="/WEB-INF/tags" %>
<c:choose><c:when test="${applicationWorkspace}"><%@ include file="application-details.jspf" %></c:when><c:otherwise>
<%@ taglib prefix="appTime" uri="https://sacco.local/tags/time" %>
<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ include file="support.jspf" %>
<div class="accounting-workspace" data-resource-details-page="hub" data-copy-policy="explicit">
<c:if test="${not empty memberGroupId}"><sec:authorize access="@access.has(principal,'GROUP_LENDING_VIEW')"><p><a class="resource-table-id-link" href="<c:url value='/finance/member-group-loans/${memberGroupId}'/>"><spring:message code="memberGroup.separate"/></a></p></sec:authorize></c:if>
<c:if test="${not empty fundingReturnReason}">
    <div class="console-message" role="status"><strong><spring:message code="funding.returned" /></strong>
        <c:out value="${fundingReturnReason}" />
        <c:if test="${canReplaceFunding}"><a href="<c:url value='/finance/loan-records/returned/${detail.loan.id}' />"><spring:message code="funding.correct" /></a></c:if>
    </div>
</c:if>
<c:if test="${not empty agreement}">
    <section class="erp-panel"><div class="erp-panel-body">
<sec:authorize access="@access.has(principal,'LOAN_DOCUMENTS_VIEW') and @access.has(principal,'LOAN_RECORDING_VIEW')"><c:set var="penaltyLoanId" value="${detail.loan.id}" /></sec:authorize>
        <%@ include file="../../fragments/penalty-terms.jspf" %>
        <c:if test="${agreement.agreed}"><dl class="erp-detail-facts">
            <div><dt><spring:message code="penalty.fees" /> (TZS)</dt><dd><fmt:formatNumber value="${detail.loan.ordinaryFees}" minFractionDigits="2" /></dd></div>
            <div><dt><spring:message code="penalty.due" /> (TZS)</dt><dd><fmt:formatNumber value="${detail.loan.penalties}" minFractionDigits="2" /></dd></div>
        </dl></c:if>
        <c:if test="${agreement.agreed and not empty detail.firstPaymentDate}">
            <sec:authorize access="@access.has(principal,'LOAN_PENALTIES_VIEW')">
                <a class="resource-table-id-link" href="<c:url value='/finance/overdue-penalties/${detail.loan.id}' />"><spring:message code="penalty.history" /></a>
            </sec:authorize>
        </c:if>
    </div></section>
</c:if>
<c:if test="${not empty approvedCollectionMethods}">
    <section class="erp-panel"><div class="erp-panel-body">
        <h2><spring:message code="funding.collection" /></h2>
        <dl class="accounting-grid">
            <c:forEach items="${approvedCollectionMethods}" var="method">
                <div><dt><spring:message code="charges.kind.${method.key}" /></dt><dd><spring:message code="funding.collection.${method.value}" /></dd></div>
            </c:forEach>
        </dl>
    </div></section>
</c:if>
<c:if test="${reviewSubmitted}"><div class="console-message" data-message-type="success" role="status"><spring:message code="recording.status.SUBMITTED" /></div></c:if>
<c:if test="${recordingSaved}">
    <spring:message code="recording.status.${detail.loan.status}" var="savedLoanStatus" />
    <div data-workspace-flashbar><div class="console-message" data-message-type="success" data-app-toast role="status">
        <spring:message code="recording.savedStatus"><spring:argument value="${savedLoanStatus}" /></spring:message>
        <button type="button" class="erp-icon-btn" data-feedback-dismiss aria-label="<spring:message code='common.close' />">&#215;</button>
    </div></div>
</c:if>
<c:if test="${loanEditSaved}"><div data-workspace-flashbar><div class="console-message" data-message-type="success" data-app-toast role="status"><spring:message code="approval.saved" /><button type="button" class="erp-icon-btn" data-feedback-dismiss aria-label="<spring:message code='common.close' />">&#215;</button></div></div></c:if><c:if test="${loanCancelled}"><div data-workspace-flashbar><div class="console-message" data-message-type="success" data-app-toast role="status"><spring:message code="cancellation.saved" /><button type="button" class="erp-icon-btn" data-feedback-dismiss aria-label="<spring:message code='common.close' />">&#215;</button></div></div></c:if><nav class="erp-page-path"><a href="<c:url value='/finance/loan-records' />"><spring:message code="recording.register.LOAN" /></a><span>›</span><span aria-current="page"><spring:message code="recording.loanDetails" /></span></nav><div class="erp-page-header erp-detail-header" data-aws-page-header><h1 class="erp-page-title"><spring:message code="recording.loanDetails" /></h1><details class="page-action-menu" data-page-action-menu data-aws-action-pin="true">
        <summary class="app-btn btn-neutral"><spring:message code="common.actions" /></summary>
        <div class="page-action-options">
<c:if test="${not empty waiverPageLink}"><a href="<c:url value='${waiverPageLink}' />"><sec:authorize access="@access.has(principal,'LOAN_INTEREST_WAIVE')" var="mayWaiveInterest" /><spring:message code="${mayWaiveInterest?'prepayment.waiveAction':'prepayment.history'}" /></a></c:if>
<c:if test="${detail.loan.status=='DISBURSED' or detail.loan.status=='PAR' or detail.loan.status=='DEFAULTED' or detail.loan.status=='PAID'}"><a href="<c:url value='/finance/loan-records/${detail.loan.id}/full-payoff' />"><spring:message code="prepayment.payoffQuote" /></a></c:if>
<sec:authorize access="@access.has(principal,'LOAN_INTEREST_TERMS_UPDATE')">
    <c:if test="${detail.loan.status=='DISBURSED' or detail.loan.status=='PAR' or detail.loan.status=='DEFAULTED'}"><a href="<c:url value='/finance/loan-records/${detail.loan.id}/interest-terms' />"><spring:message code="prepayment.amendTitle" /></a></c:if>
</sec:authorize>
<c:if test="${not empty detail.loan.clientId and empty topUpPosting and (detail.loan.status=='DISBURSED' or detail.loan.status=='PAR' or detail.loan.status=='DEFAULTED')}">
<sec:authorize access="@access.has(principal,'LOAN_FEE_RECOVERY_SUBMIT') or @access.has(principal,'LOAN_FEE_RECOVERY_APPROVE')">
<a href="<c:url value='/finance/loan-records/${detail.loan.id}/fee-recovery' />"><spring:message code="charges.recoveryReview" /></a>
</sec:authorize></c:if><sec:authorize access="@access.has(principal,'LOAN_RECORDING_CANCEL')" var="canCancelLoan" /><sec:authorize access="@access.has(principal,'LOAN_ADJUSTMENTS_VIEW') and @access.has(principal,'LOAN_ADJUSTMENTS_CREATE')" var="canCancelFundedLoan" /><a href="<c:url value='/finance/loan-records/${detail.loan.id}/cancel' />"><spring:message code="${detail.loan.cancelEligible and canCancelLoan and (canCancelFundedLoan or (detail.loan.status!='DISBURSED' and detail.loan.status!='PAR' and detail.loan.status!='DEFAULTED'))?'cancellation.title':'cancellation.history'}" /></a><c:if test="${detail.loan.topUpEligible}"><sec:authorize access="@access.has(principal,'LOAN_RECORDING_CREATE')"><a href="<c:url value='/finance/loan-records/new?topUpLoanId=${detail.loan.id}' />"><spring:message code="recording.topUp.create" /></a></sec:authorize></c:if><c:if test="${empty topUpPosting and (detail.loan.status=='DISBURSED' or detail.loan.status=='PAR' or detail.loan.status=='DEFAULTED' or detail.loan.status=='WRITTEN_OFF')}"><sec:authorize access="@access.has(principal,'LOAN_ADJUSTMENTS_CREATE')"><a href="<c:url value='/finance/loan-adjustments/new?loanId=${detail.loan.id}&amp;kind=${detail.loan.status=="WRITTEN_OFF"?"WRITE_BACK":"PROVISION"}' />"><spring:message code="adjustment.create" /></a></sec:authorize></c:if><sec:authorize access="@access.has(principal,'LOAN_RECORDING_EXPORT')"><a href="<c:url value='/finance/loan-records/${detail.loan.id}/pdf' />"><spring:message code="voucher.pdf" /></a><a data-print-action="false" data-loan-print-preview href="<c:url value='/finance/loan-records/${detail.loan.id}/print' />"><spring:message code="voucher.print" /></a></sec:authorize><c:if test="${hasGroupHistory}"><a href="<c:url value='/finance/loan-records/${detail.loan.id}/group-history' />"><spring:message code="simpleGroup.history" /></a></c:if><c:if test="${canWithdrawGroup and not (canCancelLoan and detail.loan.cancelEligible)}"><sec:authorize access="@access.has(principal,'LOAN_RECORDING_CREATE') and @access.has(principal,'GROUP_LENDING_UPDATE')"><a href="<c:url value='/finance/loan-records/${detail.loan.id}/withdraw' />"><spring:message code="simpleGroup.withdraw" /></a></sec:authorize></c:if><c:if test="${detail.loan.status=='READY_FOR_DISBURSEMENT'}"><sec:authorize access="@access.has(principal,'DISBURSEMENT_QUEUE_DISBURSE')"><a href="<c:url value='/disbursement/loan-applications/${detail.loan.id}' />"><spring:message code="recording.reviewDisbursement" /></a></sec:authorize></c:if><c:if test="${detail.loan.status=='DISBURSED' or detail.loan.status=='PAR' or detail.loan.status=='DEFAULTED'}"><sec:authorize access="@access.has(principal,'LOAN_RECORDING_POST')"><a href="<c:url value='/finance/loan-repayments/new?loanId=${detail.loan.id}' />"><spring:message code="recording.create.PAYMENT" /></a></sec:authorize></c:if><c:if test="${not empty detail.loan.clientId}"><a href="<c:url value='/finance/client-ledgers/${detail.loan.clientId}' />"><spring:message code="recording.statement" /></a></c:if></div></details></div>

<c:if test="${not empty interestTermsSaved}"><p class="console-message" data-message-type="success" role="status"><spring:message code="prepayment.amendSaved" /> <c:out value="${interestTermsSaved}" /></p></c:if>
<c:if test="${not productAccountsLinked and (detail.loan.status=='DISBURSED' or detail.loan.status=='PAR' or detail.loan.status=='DEFAULTED')}">
<section class="console-prerequisite" data-detail-persistent role="region" aria-labelledby="product-accounts-prerequisite">
<svg class="console-icon" viewBox="0 0 16 16" aria-hidden="true"><path class="stroke-linejoin-round" d="M8 5V9" />
<path class="stroke-linejoin-round" d="M8 10L8 12" />
<path class="stroke-linejoin-round" d="M6.52 1.88L1.19 11.64C1.06 11.87 1 12.14 1 12.4C1 13.28 1.71 13.99 2.59 13.99H13.4C14.28 13.99 14.99 13.28 14.99 12.4C14.99 12.13 14.92 11.87 14.8 11.64L9.48 1.88C9.18 1.34 8.62 1 8 1C7.38 1 6.82 1.34 6.52 1.88Z" /></svg>
<div class="console-prerequisite-body"><h2 id="product-accounts-prerequisite"><spring:message code="productAccounts.title" /></h2>
<p><spring:message code="productAccounts.existingHelp" /></p>
<c:if test="${not empty productAccountsError}"><p class="coa-error" role="alert"><spring:message code="${productAccountsError}" /></p></c:if>
</div><sec:authorize access="@access.has(principal,'LOAN_RECORDING_POST')"><form method="post" action="<c:url value='/finance/loan-records/${detail.loan.id}/link-product-accounts' />">
<input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}" /><button class="app-btn btn-neutral"><spring:message code="productAccounts.link" /></button></form></sec:authorize></section></c:if>
<section class="accounting-section erp-detail-card"><h2><spring:message code="resource.details.summary" /></h2><dl class="erp-detail-facts"><div><dt><spring:message code="simpleGroup.loanFor" /></dt><dd><spring:message code="${not empty simpleGroup or retiredGroupApplication ? 'simpleGroup.groupLoan' : 'simpleGroup.individual'}" /></dd></div><div><dt><spring:message code="${not empty simpleGroup ? 'simpleGroup.group' : 'recording.borrower'}" /></dt><dd><c:out value="${not empty simpleGroup ? simpleGroup.name : detail.loan.client}" /></dd></div>
<div><dt><spring:message code="loan.loanId" /></dt><dd data-copyable><c:out value="${detail.loan.number}" /></dd></div>
<div><dt><spring:message code="${not empty simpleGroup or retiredGroupApplication ? 'simpleGroup.groupNumber' : 'voucher.print.clientNumber'}" /></dt><dd data-copyable><c:out value="${detail.loan.clientNumber}" /></dd></div>
<div><dt><spring:message code="voucher.status" /></dt><dd><span class="voucher-status"><loanui:loanStatus status="${detail.loan.status}" reviewGroup="${detail.loan.reviewGroup}" /></span></dd></div>
<div><dt><spring:message code="recording.product" /></dt><dd><c:out value="${detail.loan.product}" /></dd></div><div><dt><spring:message code="recording.applicationDate" /></dt><dd>${appTime:display(detail.loan.applicationDate)}</dd></div><div><dt><spring:message code="recording.principal" /> (TZS)</dt><dd><fmt:formatNumber value="${detail.loan.principal}" minFractionDigits="2" maxFractionDigits="2" /></dd></div><div><dt><spring:message code="recording.firstPaymentDate" /></dt><dd><c:choose><c:when test="${empty detail.firstPaymentDate}"><spring:message code="recording.beforeDisbursement" /></c:when><c:otherwise>${appTime:display(detail.firstPaymentDate)}</c:otherwise></c:choose></dd></div><div><dt><spring:message code="recording.tenureUnit" /></dt><dd><c:if test="${detail.tenureUnit ne 'OPEN'}">${detail.tenureValue} </c:if><spring:message code="recording.tenure.${detail.tenureUnit}" /></dd></div><c:choose><c:when test="${not empty detail.monthlyPrincipalMinimum}"><div><dt><spring:message code="minimumLoan.principal" /> (TZS)</dt><dd><fmt:formatNumber value="${detail.monthlyPrincipalMinimum}" minFractionDigits="2" maxFractionDigits="2" /></dd></div><div><dt><spring:message code="prepayment.accrualMode" /></dt><dd><spring:message code="prepayment.accrualMode.${detail.accrualMode eq 'DAILY' ? 'daily' : 'periodic'}" /></dd></div></c:when><c:otherwise><div><dt><spring:message code="recording.installment" /> (TZS)</dt><dd><fmt:formatNumber value="${detail.installment}" minFractionDigits="2" maxFractionDigits="2" /></dd></div><div><dt><spring:message code="recording.contractInterest" /> (TZS)</dt><dd><fmt:formatNumber value="${detail.contractualInterest}" minFractionDigits="2" maxFractionDigits="2" /></dd></div></c:otherwise></c:choose><div><dt><spring:message code="recording.purpose" /></dt><dd><c:out value="${detail.purpose}" /></dd></div>
<div><dt><spring:message code="recording.recordedBy" /></dt><dd><c:out value="${detail.recordedBy}" /> · <c:out value="${appTime:display(detail.recordedAt)}" /></dd></div>
</dl><p><c:if test="${detail.interestEntry ne 'AMOUNT'}"><fmt:formatNumber value="${detail.rate*100}" />% <c:choose><c:when test="${detail.loanMode eq 'CUSTOM'}"><spring:message code="recording.basis.${detail.interestBasis}" /></c:when><c:otherwise><spring:message code="recording.annual" /></c:otherwise></c:choose> &#183; </c:if><spring:message code="recording.method.${detail.method}" /> · <spring:message code="recording.frequency.${detail.frequency}" /></p></section>
<%@ include file="topup-details.jspf" %><%@ include file="charges-details.jspf" %>
<c:set var="showLoanReviewFinances" value="${groupReview.canSubmit or groupReview.canApprove or groupReview.canReject or groupReview.canVerify}" />
<%@ include file="simple-group-details.jspf" %>
<%@ include file="recording-application-details.jspf" %>
<section class="accounting-section erp-detail-card"><h2><spring:message code="recording.balances" /> (TZS)</h2><dl class="erp-detail-facts"><div><dt><spring:message code="recording.outstandingPrincipal" /></dt><dd><fmt:formatNumber value="${detail.loan.outstandingPrincipal}" minFractionDigits="2" maxFractionDigits="2" /></dd></div><div><dt><spring:message code="recording.dueInterest" /></dt><dd><fmt:formatNumber value="${detail.loan.dueInterest}" minFractionDigits="2" maxFractionDigits="2" /></dd></div><c:if test="${detail.loan.accruedInterest gt detail.loan.dueInterest}"><div><dt><spring:message code="prepayment.accruedUnpaid" /></dt><dd><fmt:formatNumber value="${detail.loan.accruedInterest}" minFractionDigits="2" maxFractionDigits="2" /></dd></div></c:if><div><dt><spring:message code="recording.arrears" /></dt><dd><fmt:formatNumber value="${detail.loan.arrears}" minFractionDigits="2" maxFractionDigits="2" /></dd></div><div><dt><spring:message code="recording.futureInterest" /></dt><dd><fmt:formatNumber value="${detail.loan.futureInterest}" minFractionDigits="2" maxFractionDigits="2" /></dd></div><div><dt><spring:message code="recording.principalPaid" /></dt><dd><fmt:formatNumber value="${detail.loan.principalPaid}" minFractionDigits="2" maxFractionDigits="2" /></dd></div><div><dt><spring:message code="recording.interestPaid" /></dt><dd><fmt:formatNumber value="${detail.loan.interestPaid}" minFractionDigits="2" maxFractionDigits="2" /></dd></div></dl><p><spring:message code="recording.balanceHelp" /></p></section>
<section class="accounting-section erp-detail-card"><h2><spring:message code="recording.supporting" /></h2><dl class="erp-detail-facts"><div><dt><spring:message code="recording.business" /></dt><dd><c:out value="${detail.business}" /></dd></div><c:if test="${not empty detail.guarantors}"><div><dt><spring:message code="recording.guarantorNotes" /></dt><dd><c:out value="${detail.guarantors}" /></dd></div></c:if><div><dt><spring:message code="recording.collateral" /></dt><dd><c:out value="${detail.collateral}" /></dd></div><div><dt><spring:message code="voucher.evidence" /></dt><dd><c:out value="${detail.evidence}" /></dd></div><div><dt><spring:message code="voucher.description" /></dt><dd><c:out value="${detail.notes}" /></dd></div></dl><p><spring:message code="recording.source.${detail.informationSource}" /></p></section>
<c:set var="datedSchedule" value="${not empty detail.firstPaymentDate}" />
<section data-resource-table="loan-repayment-schedule" data-table-page-param="schedulePage"
         data-table-preserve-page-query="true" class="erp-table-wrap" data-aws-table-region>
  <div class="app-table-titlebar"><h2 id="repayment-schedule-title"><spring:message code="${datedSchedule?'recording.schedule.contractual':'repayment.estimatedSchedule'}" /></h2></div>
  <c:if test="${not datedSchedule}"><p class="voucher-help px-4"><spring:message code="recording.beforeDisbursement" /></p></c:if>
  <div class="erp-table-scroll" role="region" tabindex="0" aria-labelledby="repayment-schedule-title">
    <table class="erp-table">
      <thead><tr>
        <th scope="col" data-table-order="number">#</th>
        <th scope="col" data-table-order="date" data-table-column-locked><spring:message code="${datedSchedule?'repayment.dueDate':'recording.schedule.period'}" /></th>
        <th scope="col"><spring:message code="voucher.type" /></th>
        <th scope="col" data-table-order="beginning" data-table-column-locked><spring:message code="repayment.beginningBalance" /> (TZS)</th>
        <th scope="col" data-table-order="payment" data-table-column-locked><spring:message code="voucher.total" /> (TZS)</th>
        <th scope="col" data-table-order="principal" data-table-column-locked><spring:message code="recording.principal" /> (TZS)</th>
        <th scope="col" data-table-order="interest" data-table-column-locked><spring:message code="recording.interest" /> (TZS)</th>
        <th scope="col" data-table-order="ending" data-table-column-locked><spring:message code="repayment.endingBalance" /> (TZS)</th>
      </tr></thead>
      <tbody>
        <c:forEach items="${repaymentSchedule.rows}" var="row">
          <tr data-repayment-row="scheduled">
            <td><c:out value="${row.number}" /></td>
            <td><c:choose>
              <c:when test="${empty row.date}"><spring:message code="repayment.period.${detail.frequency}" arguments="${row.number}" /></c:when>
              <c:otherwise><c:out value="${appTime:display(row.date)}" /></c:otherwise>
            </c:choose></td>
            <td><spring:message code="recording.schedule.instalment" /></td>
            <c:forEach items="${[row.beginningBalance, row.amount, row.principal, row.interest, row.endingBalance]}" var="amount">
              <td><c:choose>
                <c:when test="${amount ne null}"><fmt:formatNumber value="${amount}" minFractionDigits="2" maxFractionDigits="2" /></c:when>
                <c:otherwise>&mdash;</c:otherwise>
              </c:choose></td>
            </c:forEach>
          </tr>
        </c:forEach>
        <c:if test="${empty repaymentSchedule.rows}"><tr><td colspan="8" class="erp-table-empty"><div class="resource-table-empty-message"><spring:message code="recording.scheduleEmptyPage" /></div></td></tr></c:if>
      </tbody>
      <c:if test="${not empty detail.schedule}">
        <tfoot><tr>
          <th scope="row" colspan="5"><spring:message code="voucher.total" /></th>
          <td><strong><fmt:formatNumber value="${scheduleTotals.principal}" minFractionDigits="2" maxFractionDigits="2" /></strong></td>
          <td><strong><fmt:formatNumber value="${scheduleTotals.interest}" minFractionDigits="2" maxFractionDigits="2" /></strong></td>
          <td></td>
        </tr></tfoot>
      </c:if>
    </table>
  </div>
  <div data-table-pagination data-page="${repaymentSchedule.page}" data-table-for="loan-repayment-schedule">
    <c:if test="${repaymentSchedule.page>0}"><a data-page-direction="previous" href="?schedulePage=${repaymentSchedule.page-1}&amp;repaymentHistoryPage=${repaymentHistory.page}"><spring:message code="common.previous" /></a></c:if>
    <c:if test="${repaymentSchedule.hasNext}"><a data-page-direction="next" href="?schedulePage=${repaymentSchedule.page+1}&amp;repaymentHistoryPage=${repaymentHistory.page}"><spring:message code="common.next" /></a></c:if>
  </div>
</section>
<section data-resource-table="loan-repayment-history" data-table-page-param="repaymentHistoryPage"
         data-table-preserve-page-query="true" class="erp-table-wrap" data-aws-table-region>
  <div class="app-table-titlebar"><h2 id="repayment-history-title"><spring:message code="recording.repaymentHistory" /></h2></div>
  <p class="voucher-help px-4"><spring:message code="recording.repaymentHistory.balanceScope" /></p>
  <div class="erp-table-scroll" role="region" tabindex="0" aria-labelledby="repayment-history-title">
    <table class="erp-table">
      <thead><tr>
        <th scope="col" data-table-group="<spring:message code='table.group.transaction' />" data-table-order="date"><spring:message code="voucher.date" /></th>
        <th scope="col" data-table-group="<spring:message code='table.group.transaction' />" data-table-order="kind"><spring:message code="voucher.type" /></th>
        <th scope="col" data-table-group="<spring:message code='table.group.transaction' />" data-table-order="reference" data-table-column-locked><spring:message code="voucher.reference" /></th>
        <th scope="col" data-table-group="<spring:message code='table.group.transaction' />" data-table-order="payment" data-table-column-locked><spring:message code="voucher.total" /> (TZS)</th>
        <th scope="col" data-table-group="<spring:message code='table.group.due' />" data-table-column-locked><spring:message code="management.field.principalDue" /> (TZS)</th>
        <th scope="col" data-table-group="<spring:message code='table.group.due' />" data-table-column-locked><spring:message code="management.field.interestDue" /> (TZS)</th>
        <th scope="col" data-table-group="<spring:message code='table.group.allocation' />" data-table-order="principal" data-table-column-locked><spring:message code="recording.principal" /> (TZS)</th>
        <th scope="col" data-table-group="<spring:message code='table.group.allocation' />" data-table-order="interest" data-table-column-locked><spring:message code="recording.interest" /> (TZS)</th>
        <th scope="col" data-table-group="<spring:message code='table.group.remaining' />" data-table-order="remainingPrincipal" data-table-column-locked><spring:message code="recording.remainingPrincipal" /> (TZS)</th>
        <th scope="col" data-table-group="<spring:message code='table.group.remaining' />" data-table-order="remainingInterest" data-table-column-locked><spring:message code="recording.remainingInterest" /> (TZS)</th>
        <th scope="col" data-table-group="<spring:message code='table.group.remaining' />" data-table-order="remainingTotal" data-table-column-locked><spring:message code="recording.remainingTotal" /> (TZS)</th>
      </tr></thead>
      <tbody>
        <c:forEach items="${repaymentHistory.rows}" var="row">
          <tr data-repayment-row="posted">
            <td><c:out value="${appTime:display(row.date)}" /></td>
            <td>
              <spring:message code="${row.kind=='PAYMENT'?'recording.schedule.postedPayment':'recording.document.'.concat(row.kind)}" />
              <c:if test="${row.reversed}"> · <span data-resource-status="REVERSED"><spring:message code="voucher.status.REVERSED" /></span></c:if>
            </td>
            <td><a class="resource-table-id-link" href="<c:url value='/finance/loan-postings/${row.postingId}' />"><c:out value="${row.reference}" /></a></td>
            <c:forEach items="${[row.amount, row.principalDue, row.interestDue, row.principal, row.interest, row.remainingPrincipal, row.remainingInterest, row.remainingTotal]}" var="amount">
              <td><c:choose>
                <c:when test="${amount ne null}"><fmt:formatNumber value="${amount}" minFractionDigits="2" maxFractionDigits="2" /></c:when>
                <c:otherwise><span role="img" aria-label="<spring:message code='common.notAvailable' />">&mdash;</span></c:otherwise>
              </c:choose></td>
            </c:forEach>
          </tr>
        </c:forEach>
        <c:if test="${empty repaymentHistory.rows}"><tr><td colspan="11" class="erp-table-empty"><div class="resource-table-empty-message"><spring:message code="recording.repaymentHistory.empty" /></div></td></tr></c:if>
      </tbody>
    </table>
  </div>
  <div data-table-pagination data-page="${repaymentHistory.page}" data-table-for="loan-repayment-history">
    <c:if test="${repaymentHistory.page>0}"><a data-page-direction="previous" href="?schedulePage=${repaymentSchedule.page}&amp;repaymentHistoryPage=${repaymentHistory.page-1}"><spring:message code="common.previous" /></a></c:if>
    <c:if test="${repaymentHistory.hasNext}"><a data-page-direction="next" href="?schedulePage=${repaymentSchedule.page}&amp;repaymentHistoryPage=${repaymentHistory.page+1}"><spring:message code="common.next" /></a></c:if>
  </div>
</section>
<section class="accounting-section"><h2><spring:message code="recording.attachments" /></h2><c:forEach items="${attachments}" var="file"><p><a class="resource-table-id-link" href="<c:url value='/finance/loan-records/${detail.loan.id}/attachments/${file.id}' />"><c:out value="${file.originalName}" /></a><c:if test="${file.superseded}"> &#183; <spring:message code="recording.history" /></c:if></p></c:forEach><c:if test="${empty attachments}"><p><spring:message code="loan.attachments.empty" /></p></c:if></section><%@ include file="review-details.jspf" %></div><%@ include file="print-preview.jspf" %><%@ include file="../../fragments/footer.jspf" %>

</c:otherwise></c:choose>
