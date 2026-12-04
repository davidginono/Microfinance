<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ taglib prefix="spring" uri="http://www.springframework.org/tags" %>
<%@ taglib prefix="sec" uri="http://www.springframework.org/security/tags" %>
<%@ taglib prefix="report" tagdir="/WEB-INF/tags" %>
<spring:htmlEscape defaultHtmlEscape="true" />
<%@ include file="../../fragments/header.jspf" %>
<%@ include file="../../fragments/sidebar.jspf" %>
<c:url var="bankBase" value="/reports/financial/bank-disbursements" />
<link rel="stylesheet" href="<c:url value='/css/accounting-ledger.css' />" />
<link rel="stylesheet" href="<c:url value='/css/management-reports.css' />" />
<div class="accounting-workspace management-workspace">
  <nav class="erp-page-path"><a href="<c:out value='${bankBase}${query}' />"><spring:message code="bankRecon.title" /></a><span aria-hidden="true">›</span><span aria-current="page"><c:out value="${transfer.batchReference()}" /></span></nav>
  <div class="erp-page-header erp-detail-header" data-aws-page-header>
    <h1 class="erp-page-title"><spring:message code="bankRecon.vouchers" /></h1>
    <sec:authorize access="@access.has(principal,'FINANCIAL_REPORTS_EXPORT')">
      <div class="report-page-actions" data-aws-action-pin="true"><c:forEach items="${['print','pdf']}" var="format">
        <a class="app-btn btn-neutral" data-print-action="${format=='print'}" href="<c:out value='${bankBase}/${transfer.id}/${format}${query}' />"><report:reportExport format="${format}" /></a>
      </c:forEach></div>
    </sec:authorize>
  </div>
  <section class="erp-table-wrap management-preview">
    <div class="app-table-titlebar"><h2 id="bank-detail-preview"><spring:message code="management.preview" /> <span class="app-table-count">(${transfer.count})</span></h2></div>
    <div class="management-canvas management-canvas--reference" role="region" aria-labelledby="bank-detail-preview" tabindex="0">
      <article class="reference-document bank-disbursement-document">
        <header><h2><spring:message code="bankRecon.title" /></h2>
          <p><c:out value="${scopeLabel}" /> · TZS</p>
          <p><spring:message code="bankRecon.batch" /> · <c:out value="${transfer.batchReference()}" /></p>
          <p class="reference-stamp"><spring:message code="bankRecon.cutoff" /> · ${appTime:display(filter.cutoff)}</p>
        </header>
        <dl class="accounting-grid">
          <div><dt><spring:message code="bankRecon.date" /></dt><dd>${appTime:date(transfer.date)}</dd></div>
          <div><dt><spring:message code="bankRecon.account" /></dt><dd><c:out value="${transfer.account}" /></dd></div>
          <c:if test="${not transfer.historical()}"><div><dt><spring:message code="bankRecon.reference" /></dt><dd><c:out value="${empty transfer.reference ? '—' : transfer.reference}" /></dd></div></c:if>
          <div><dt><spring:message code="bankRecon.totalTzs" /></dt><dd><report:reportMoney value="${transfer.total}" /></dd></div>
          <div><dt><spring:message code="bankRecon.status" /></dt><dd><spring:message code="bankRecon.${transfer.status()}" /></dd></div>
          <c:if test="${transfer.historical()}">
            <div><dt><spring:message code="bankRecon.evidence" /></dt><dd><c:out value="${transfer.evidence}" default="—" /></dd></div>
            <div><dt><spring:message code="bankRecon.debitTzs" /></dt><dd><report:reportMoney value="${transfer.debit}" /></dd></div>
            <div><dt><spring:message code="bankRecon.difference" /></dt><dd><report:reportMoney value="${transfer.difference()}" /></dd></div>
          </c:if>
        </dl>
        <p class="reference-basis"><spring:message code="bankRecon.basis" /></p>
        <sec:authorize access="@access.has(principal,'ACCOUNTING_BUSINESS_VIEW') and @access.has(principal,'LOAN_RECORDING_VIEW')" var="canReadPv" />
        <table class="reference-table" data-table-sort-mode="none" data-table-sort-reason="document">
          <thead><tr><c:forEach items="${['voucher','date','loan','client','amountTzs','reversal']}" var="column"><th scope="col"><spring:message code="bankRecon.${column}" /></th></c:forEach></tr></thead>
          <tbody><c:forEach items="${results.rows}" var="v"><tr>
            <td><c:choose><c:when test="${canReadPv}"><a class="resource-table-id-link console-resource-link" href="<c:url value='/finance/vouchers/payments/${v.journalId}' />"><c:out value="${v.number}" /></a></c:when><c:otherwise><c:out value="${v.number}" /></c:otherwise></c:choose></td>
            <td>${appTime:date(v.date)}</td><td><c:out value="${v.loan}" /></td><td><c:out value="${v.client}" default="—" /></td>
            <td class="reference-money"><report:reportMoney value="${v.amount}" /></td><td><c:choose><c:when test="${v.reversed}"><spring:message code="bankRecon.reversed" /></c:when><c:otherwise>—</c:otherwise></c:choose></td>
          </tr></c:forEach>
          <c:if test="${empty results.rows}"><tr><td colspan="6"><spring:message code="bankRecon.noVouchers" /></td></tr></c:if></tbody>
        </table>
      </article>
    </div>
    <div class="management-pager accounting-actions"><span><spring:message code="management.page" arguments="${detailPage+1}" /></span>
      <c:forEach items="${['previous','next']}" var="direction"><c:if test="${direction=='previous'?detailPage>0:results.hasNext}"><a class="app-btn btn-neutral" href="<c:out value='${bankBase}/${transfer.id}${query}&detailPage=${detailPage+(direction=="previous"?-1:1)}' />"><spring:message code="common.${direction}" /></a></c:if></c:forEach>
    </div>
  </section>
</div>
<%@ include file="../../fragments/footer.jspf" %>
