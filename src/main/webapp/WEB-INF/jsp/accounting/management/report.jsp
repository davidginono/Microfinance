<%@ taglib prefix="report" tagdir="/WEB-INF/tags" %>
<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ taglib prefix="fmt" uri="jakarta.tags.fmt" %>
<%@ taglib prefix="spring" uri="http://www.springframework.org/tags" %>
<%@ taglib prefix="sec" uri="http://www.springframework.org/security/tags" %>
<spring:htmlEscape defaultHtmlEscape="true" />
<%@ include file="../../fragments/header.jspf" %>
<%@ include file="../../fragments/sidebar.jspf" %>
<link rel="stylesheet" href="<c:url value='/css/accounting-ledger.css' />" />
<link rel="stylesheet" href="<c:url value='/css/management-reports.css' />" />
<div class="accounting-workspace management-workspace">
<div class="erp-page-header erp-detail-header" data-aws-page-header>
  <h1 class="erp-page-title"><spring:message code="management.nav.${kind}" /></h1>
  <c:if test="${not empty report}">
    <c:url value="/reports/financial/operations/${reportName}" var="parametersUrl">
      <c:param name="from" value="${filter.from}" /><c:param name="through" value="${filter.through}" />
      <c:param name="startAccount" value="${filter.startAccount}" /><c:param name="endAccount" value="${filter.endAccount}" />
      <c:param name="clientId" value="${filter.clientId}" /><c:param name="product" value="${filter.product}" /><c:param name="productId" value="${filter.productId}" />
      <c:if test="${kind.isMonthlyDisbursement()}"><c:param name="breakdown" value="${report.parameters.breakdown}" /></c:if>
      <c:if test="${not empty filter.officerId}"><c:param name="officerId" value="${filter.officerId}" /></c:if>
    </c:url>
    <div class="report-page-actions" data-aws-action-pin="true">
      <a class="app-btn btn-neutral" href="<c:out value='${parametersUrl}' />"><spring:message code="management.editParameters" /></a>
      <sec:authorize access="@access.has(principal,'FINANCIAL_REPORTS_EXPORT')">
        <c:forEach items="${report.hasSpreadsheet() ? ['print','pdf','excel'] : ['print','pdf']}" var="output">
          <c:url value="/reports/financial/operations/${reportName}/${output}" var="outputUrl">
            <c:param name="from" value="${filter.from}" /><c:param name="through" value="${filter.through}" />
            <c:param name="cutoff" value="${filter.cutoff}" />
            <c:if test="${kind.isMonthlyDisbursement()}"><c:param name="breakdown" value="${report.parameters.breakdown}" /></c:if>
            <c:param name="startAccount" value="${filter.startAccount}" /><c:param name="endAccount" value="${filter.endAccount}" />
            <c:param name="clientId" value="${filter.clientId}" /><c:param name="product" value="${filter.product}" /><c:param name="productId" value="${filter.productId}" />
            <c:if test="${not empty filter.officerId}"><c:param name="officerId" value="${filter.officerId}" /></c:if>
          </c:url>
          <a class="app-btn btn-neutral" href="<c:out value='${outputUrl}' />" data-print-action="${output eq 'print'}"><report:reportExport format="${output}" /></a>
        </c:forEach>
      </sec:authorize>
    </div>
  </c:if>
</div>
<c:choose>
<c:when test="${empty report}">
<c:url value="/reports/financial/operations/${reportName}" var="runUrl" />
<form method="get" action="<c:out value='${runUrl}' />" class="management-report-form">
<section class="erp-panel management-parameters">
  <div class="erp-panel-header"><h2 class="erp-panel-title"><spring:message code="management.parameters" /></h2></div>
  <c:if test="${not empty formError}"><p class="coa-error" role="alert" tabindex="-1"><spring:message code="${formError}" /></p></c:if>
  <input type="hidden" name="run" value="true" />
  <div class="management-filter-grid">
    <c:if test="${kind.isMonthlyDisbursement()}">
      <c:set var="selectedBreakdown" value="${filter.breakdown}" />
      <%@ include file="monthly-breakdown.jspf" %>
    </c:if>
    <c:if test="${kind!='PORTFOLIO_RISK' and kind!='PORTFOLIO_ANALYSIS'}"><label><spring:message code="report.startDate" /><input class="aws-control" name="from" type="date" value="<c:out value='${filter.from}' />" max="${kind=='EXPECTED_REPAYMENTS'?today.plusDays(366):today}" required /></label></c:if>
    <label><spring:message code="${kind=='PORTFOLIO_RISK' or kind=='PORTFOLIO_ANALYSIS'?'management.asAt':'report.endDate'}" /><input class="aws-control" name="through" type="date" value="<c:out value='${filter.through}' />" max="${kind=='EXPECTED_REPAYMENTS'?today.plusDays(366):today}" required /></label>
    <c:if test="${kind=='DAILY_COLLECTIONS' or kind=='CASHBOOK'}">
      <c:url value="/reports/financial/operations/${reportName}/choices/accounts" var="accountLookup" />
      <c:forEach items="${['start','end']}" var="edge">
        <c:set var="choice" value="${edge=='start'?startChoice:endChoice}" />
        <label data-loan-choice data-choice-url="<c:out value='${accountLookup}' />">
          <spring:message code="management.${edge}${kind=='DAILY_COLLECTIONS'?'Posting':''}Account" />
          <select class="aws-control" name="${edge}Account" data-choice-select data-searchable="true">
            <option value="" data-empty-option="true"><spring:message code="management.noAccountBound" /></option>
            <c:if test="${not empty choice}"><option selected value="${choice.id}"><c:out value="${choice.label}" /></option></c:if>
          </select>
          <%@ include file="../loans/choice-search.jspf" %>
        </label>
      </c:forEach>
    </c:if>
    <c:if test="${!kind.isMonthlyDisbursement()}">
    <label data-loan-choice data-choice-url="<c:url value='/reports/financial/operations/${reportName}/choices/clients' />"><spring:message code="management.client" /><select class="aws-control" name="clientId" data-choice-select data-searchable="true"><option value="" data-empty-option="true"><spring:message code="management.allClients" /></option><c:if test="${not empty clientChoice}"><option selected value="${clientChoice.id}"><c:out value="${clientChoice.getLabel()}" /></option></c:if></select><%@ include file="../loans/choice-search.jspf" %></label>
    </c:if>
    <c:if test="${kind!='DAILY_COLLECTIONS' and kind!='CASHBOOK'}">
      <c:url value="/reports/financial/operations/${reportName}/choices/products" var="productLookup" />
      <label data-loan-choice data-lazy-choice data-choice-url="<c:out value='${productLookup}' />">
        <spring:message code="management.productSearch" />
        <select class="aws-control" name="productId" data-choice-select data-searchable="true">
          <option value="" data-empty-option="true"><spring:message code="management.allLoans" /></option>
          <c:if test="${not empty productChoice}"><option selected value="${productChoice.id}"><c:out value="${productChoice.getLabel()}" /></option></c:if>
        </select>
        <%@ include file="../loans/choice-search.jspf" %>
      </label>
    </c:if>
    <c:if test="${kind.supportsStaffFilter()}">
      <c:choose><c:when test="${ownOfficer}">
        <label><spring:message code="management.officer" />
          <input class="aws-control" readonly value="<c:out value='${staffChoice.label}' />" />
        </label>
      </c:when><c:otherwise>
      <c:url value="/reports/financial/operations/${reportName}/choices/staff" var="staffLookup" />
      <label data-loan-choice data-lazy-choice data-choice-url="<c:out value='${staffLookup}' />">
        <spring:message code="management.officer" />
        <select class="aws-control" name="officerId" data-choice-select data-searchable="true">
          <option value="" data-empty-option="true"><spring:message code="management.allOfficers" /></option>
          <c:if test="${not empty staffChoice}"><option selected value="${staffChoice.id}"><c:out value="${staffChoice.label}" /></option></c:if>
        </select>
        <%@ include file="../loans/choice-search.jspf" %>
      </label>
      </c:otherwise></c:choose>
    </c:if>
  </div>
</section>
<div class="accounting-actions accounting-form-actions report-form-actions"><button type="submit" class="app-btn btn-launch"><spring:message code="management.run" /></button></div>
</form>
<script src="<c:url value='/js/loan-recording.js' />" defer></script>
</c:when>
<c:otherwise>
<sec:authorize access="@access.has(principal,'LOAN_RECORDING_VIEW')" var="canOpenReportLoans" />
<div data-report-preview>
<c:if test="${!kind.isMonthlyDisbursement()}"><%@ include file="../report-preview-search.jspf" %></c:if>
<section class="erp-table-wrap management-preview" data-aws-no-titlebar="true" data-report-preview-results data-ui-loading-region data-report-cutoff="<c:out value='${filter.cutoff}' />" data-report-from="<c:out value='${filter.from}' />" data-report-through="<c:out value='${filter.through}' />">
  <c:if test="${searchEmpty}"><p role="status"><spring:message code="report.noMatches" /></p></c:if>
  <div class="management-canvas ${report.kind.isMonthlyDisbursement()?'management-canvas--monthly':report.isReferenceLayout()?'management-canvas--reference':''}" role="region" aria-label="<spring:message code='management.${report.getTitleKey()}' />"<c:if test="${!report.kind.isMonthlyDisbursement()}"> tabindex="0"</c:if>>
    <%@ include file="document.jspf" %>
  </div>
  <c:if test="${!report.kind.isMonthlyDisbursement() or filter.page gt 0 or report.hasNext}">
  <div class="management-pager accounting-actions">
    <span><spring:message code="management.page" arguments="${filter.page+1}" /></span>
    <c:forEach items="${['previous','next']}" var="move">
      <c:if test="${move=='previous'?filter.page>0:report.hasNext}">
        <c:url value="/reports/financial/operations/${reportName}" var="pageUrl">
          <c:param name="run" value="true" /><c:param name="page" value="${filter.page+(move=='previous'?-1:1)}" />
          <c:if test="${not empty previewSearch}"><c:param name="previewSearch" value="${previewSearch}" /></c:if>
          <c:param name="from" value="${filter.from}" /><c:param name="through" value="${filter.through}" /><c:param name="cutoff" value="${filter.cutoff}" />
          <c:if test="${kind.isMonthlyDisbursement()}"><c:param name="breakdown" value="${report.parameters.breakdown}" /></c:if>
          <c:param name="startAccount" value="${filter.startAccount}" /><c:param name="endAccount" value="${filter.endAccount}" />
          <c:param name="clientId" value="${filter.clientId}" /><c:param name="product" value="${filter.product}" /><c:param name="productId" value="${filter.productId}" />
          <c:if test="${not empty filter.officerId}"><c:param name="officerId" value="${filter.officerId}" /></c:if>
        </c:url>
        <a class="app-btn btn-neutral" data-report-preview-page href="<c:out value='${pageUrl}' />"><spring:message code="common.${move}" /></a>
      </c:if>
    </c:forEach>
  </div>
  </c:if>
</section></div>
<script src="<c:url value='/js/report-preview-search.js' />" defer></script>
</c:otherwise>
</c:choose>
<script src="<c:url value='/js/management-reports.js' />" defer></script>
</div>
<%@ include file="../../fragments/footer.jspf" %>
