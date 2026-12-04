<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ taglib prefix="spring" uri="http://www.springframework.org/tags" %>
<%@ taglib prefix="sec" uri="http://www.springframework.org/security/tags" %>
<%@ taglib prefix="report" tagdir="/WEB-INF/tags" %>
<spring:htmlEscape defaultHtmlEscape="true" />
<%@ include file="../../fragments/header.jspf" %>
<%@ include file="../../fragments/sidebar.jspf" %>
<%@ include file="preview-urls.jspf" %>
<link rel="stylesheet" href="<c:url value='/css/accounting-ledger.css' />" />
<link rel="stylesheet" href="<c:url value='/css/management-reports.css' />" />
<link rel="stylesheet" href="<c:url value='/css/financial-statements.css' />" />
<div class="accounting-workspace management-workspace" data-bank-report
     data-loading="<spring:message code='common.loading' />" data-error="<spring:message code='bankRecon.loadError' />">
  <div class="erp-page-header erp-detail-header" data-aws-page-header>
    <h1 class="erp-page-title"><spring:message code="bankRecon.title" /></h1>
    <c:if test="${not empty results}">
      <div class="report-page-actions" data-aws-action-pin="true">
        <a class="app-btn btn-neutral" href="<c:out value='${bankBase}${parametersQuery}' />"><spring:message code="management.editParameters" /></a>
        <sec:authorize access="@access.has(principal,'FINANCIAL_REPORTS_EXPORT')">
          <c:forEach items="${['print','pdf']}" var="format">
            <a class="app-btn btn-neutral" data-bank-export="${format}" data-print-action="${format=='print'}" href="<c:out value='${previewBase}/${format}${query}' />"><report:reportExport format="${format}" /></a>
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
    <%@ include file="preview.jspf" %>
    <script src="<c:url value='/js/bank-disbursements.js' />" defer></script>
  </c:otherwise></c:choose>
</div>
<%@ include file="../../fragments/footer.jspf" %>
