<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ taglib prefix="spring" uri="http://www.springframework.org/tags" %>
<%@ taglib prefix="fmt" uri="jakarta.tags.fmt" %>
<%@ taglib prefix="sec" uri="http://www.springframework.org/security/tags" %>
<%@ taglib prefix="report" tagdir="/WEB-INF/tags" %>
<spring:htmlEscape defaultHtmlEscape="true" />
<%@ include file="../../fragments/header.jspf" %>
<%@ include file="../../fragments/sidebar.jspf" %>
<c:url var="bankBase" value="/reports/financial/bank-disbursements" />
<link rel="stylesheet" href="<c:url value='/css/accounting-ledger.css' />" />
<link rel="stylesheet" href="<c:url value='/css/management-reports.css' />" />
<div class="accounting-workspace management-workspace">
  <div class="erp-page-header erp-detail-header" data-aws-page-header>
    <h1 class="erp-page-title"><spring:message code="bankRecon.title" /></h1>
    <c:if test="${not empty results}">
      <div class="report-page-actions" data-aws-action-pin="true">
        <a class="app-btn btn-neutral" href="<c:out value='${bankBase}${parametersQuery}' />"><spring:message code="management.editParameters" /></a>
        <sec:authorize access="@access.has(principal,'FINANCIAL_REPORTS_EXPORT')">
          <c:forEach items="${['print','pdf']}" var="format">
            <a class="app-btn btn-neutral" data-print-action="${format=='print'}" href="<c:out value='${bankBase}/${format}${query}' />"><report:reportExport format="${format}" /></a>
          </c:forEach>
        </sec:authorize>
      </div>
    </c:if>
  </div>
  <c:choose><c:when test="${empty results}">
    <form class="management-report-form" method="get" action="${bankBase}">
      <input type="hidden" name="run" value="true" />
      <section class="erp-panel management-parameters">
        <div class="erp-panel-header"><h2 class="erp-panel-title"><spring:message code="management.parameters" /></h2></div>
        <c:if test="${not empty formError}"><p class="coa-error" role="alert" tabindex="-1"><spring:message code="${formError}" /></p></c:if>
        <div class="management-filter-grid">
          <label><spring:message code="report.startDate" /><input class="aws-control" type="date" name="from" value="<c:out value='${empty formError ? filter.from : param.from}' />" max="${today}" required /></label>
          <label><spring:message code="report.endDate" /><input class="aws-control" type="date" name="through" value="<c:out value='${empty formError ? filter.through : param.through}' />" max="${today}" required /></label>
          <label data-loan-choice data-lazy-choice data-choice-url="${bankBase}/accounts">
            <spring:message code="bankRecon.account" />
            <select class="aws-control" name="accountId" data-choice-select data-searchable="true">
              <option value="" data-empty-option="true"><spring:message code="bankRecon.allAccounts" /></option>
              <c:if test="${not empty account}"><option value="${account.id}" selected><c:out value="${account.label}" /></option></c:if>
            </select>
            <%@ include file="../loans/choice-search.jspf" %>
          </label>
          <label><spring:message code="bankRecon.searchReference" /><input class="aws-control" type="search" name="search" maxlength="100" value="<c:out value='${empty formError ? filter.search : param.search}' />" /></label>
        </div>
      </section>
      <div class="accounting-actions accounting-form-actions report-form-actions"><button class="app-btn btn-launch" type="submit"><spring:message code="management.run" /></button></div>
    </form>
    <script src="<c:url value='/js/loan-recording.js' />" defer></script>
  </c:when><c:otherwise>
    <section class="erp-table-wrap management-preview">
      <div class="app-table-titlebar"><h2 id="bank-preview-title"><spring:message code="management.preview" /> <span class="app-table-count">(${results.totals.batches})</span></h2></div>
      <div class="management-canvas management-canvas--reference" role="region" aria-labelledby="bank-preview-title" tabindex="0">
        <article class="reference-document bank-disbursement-document">
          <header><h2><spring:message code="bankRecon.title" /></h2>
            <p><c:out value="${scopeLabel}" /> · TZS</p>
            <p><spring:message code="management.period" /> · ${appTime:date(filter.from)} — ${appTime:date(filter.through)}</p>
            <p class="reference-stamp"><spring:message code="bankRecon.cutoff" /> · ${appTime:display(filter.cutoff)}</p>
          </header>
          <p><spring:message code="bankRecon.account" /> · <c:choose><c:when test="${empty account}"><spring:message code="bankRecon.allAccounts" /></c:when><c:otherwise><c:out value="${account.label}" /></c:otherwise></c:choose></p>
          <c:if test="${not empty filter.search}"><p><spring:message code="bankRecon.searchReference" /> · <c:out value="${filter.search}" /></p></c:if>
          <p class="reference-basis"><spring:message code="bankRecon.basis" /></p>
          <table class="reference-table" data-table-sort-mode="none" data-table-sort-reason="document">
            <thead><tr><c:forEach items="${['date','account','batch','reference','count','totalTzs','status','details']}" var="column"><th scope="col"><spring:message code="bankRecon.${column}" /></th></c:forEach></tr></thead>
            <tbody><c:forEach items="${results.rows}" var="batch"><tr>
              <c:set var="detailsUrl" value="${bankBase}/${batch.id}${query}" />
              <td>${appTime:date(batch.date)}</td><td><c:out value="${batch.account}" /></td>
              <td><a class="resource-table-id-link console-resource-link" href="<c:out value='${detailsUrl}' />"><c:out value="${batch.batchReference()}" /></a></td>
              <td><c:out value="${batch.historical() or empty batch.reference ? '—' : batch.reference}" /></td>
              <td>${batch.count}</td><td class="reference-money"><fmt:formatNumber value="${batch.total}" minFractionDigits="2" maxFractionDigits="2" /></td>
              <td><spring:message code="bankRecon.${batch.status()}" /></td>
              <td><a class="console-resource-link" href="<c:out value='${detailsUrl}' />" aria-label="<spring:message code='bankRecon.details' /> · <c:out value='${batch.batchReference()}' />"><spring:message code="bankRecon.details" /></a></td>
            </tr></c:forEach>
            <c:if test="${empty results.rows}"><tr><td colspan="8"><spring:message code="bankRecon.empty" /></td></tr></c:if></tbody>
            <tfoot><tr><th scope="row" colspan="4"><spring:message code="bankRecon.reportTotal" /></th><td>${results.totals.vouchers}</td><td class="reference-money"><fmt:formatNumber value="${results.totals.payout}" minFractionDigits="2" maxFractionDigits="2" /></td><td colspan="2"></td></tr></tfoot>
          </table>
        </article>
      </div>
      <div class="management-pager accounting-actions">
        <span><spring:message code="management.page" arguments="${filter.page+1}" /></span>
        <c:if test="${filter.page>0}"><a class="app-btn btn-neutral" href="<c:out value='${bankBase}${previous}' />"><spring:message code="common.previous" /></a></c:if>
        <c:if test="${results.hasNext}"><a class="app-btn btn-neutral" href="<c:out value='${bankBase}${next}' />"><spring:message code="common.next" /></a></c:if>
      </div>
    </section>
  </c:otherwise></c:choose>
</div>
<%@ include file="../../fragments/footer.jspf" %>
