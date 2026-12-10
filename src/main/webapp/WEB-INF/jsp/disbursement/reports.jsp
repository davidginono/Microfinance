<%@ taglib prefix="report" tagdir="/WEB-INF/tags" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ taglib prefix="fmt" uri="jakarta.tags.fmt" %>
<%@ taglib prefix="spring" uri="http://www.springframework.org/tags" %>
<%@ include file="../fragments/header.jspf" %>
<%@ include file="../fragments/sidebar.jspf" %>
<%@ include file="../fragments/alerts.jspf" %>

<div class="erp-page-header erp-detail-header" data-aws-page-header>
    <p class="erp-breadcrumb"><spring:message code="disbursement.reports.breadcrumb" text="Disbursement Panel / Reports" /></p>
    <h1 class="erp-page-title" id="disbursement-reports-title"><spring:message code="disbursement.reports.title" text="Disbursement Reports" /></h1>
</div>

<div class="erp-table-wrap" data-aws-table-region data-loading-label="Loading results..." data-table-sync-query="true" data-resource-table="disbursement-reports-1" data-table-workspace data-resource-split data-table-title-id="disbursement-reports-title">
    <form method="get" action="/documents/reports/disbursement-loans.pdf" data-page-preloader="false" data-table-export-for="disbursement-reports-1" class="report-page-actions" data-table-toolbar-for="disbursement-reports-1">
        <input type="hidden" name="fromDate" value="${fromDateValue}" />
        <input type="hidden" name="toDate" value="${toDateValue}" />
        <button type="submit" class="app-btn btn-neutral" data-print-action="true"><report:reportExport format="print" /></button>
        <button type="submit" class="app-btn btn-neutral"><report:reportExport format="pdf" /></button>
    </form>
<form method="get" action="/disbursement/reports" class="erp-filter-form erp-table-toolbar aws-filter-toolbar" data-aws-filter-toolbar data-table-filter-for="disbursement-reports-1">
    <div class="erp-table-toolbar__control">
        <label for="disbursement-reports-1-fromDate" class="mb-1 block text-sm font-medium text-slate-700"><spring:message code="common.fromDate" text="From Date" /></label>
        <input type="date"
               id="disbursement-reports-1-fromDate" name="fromDate"
               value="${fromDateValue}"
               class="w-full border border-slate-300 px-3 py-3 focus:border-sacco-blue focus:outline-none" />
    </div>
    <div class="erp-table-toolbar__control">
        <label for="disbursement-reports-1-toDate" class="mb-1 block text-sm font-medium text-slate-700"><spring:message code="common.toDate" text="To Date" /></label>
        <input type="date"
               id="disbursement-reports-1-toDate" name="toDate"
               value="${toDateValue}"
               class="w-full border border-slate-300 px-3 py-3 focus:border-sacco-blue focus:outline-none" />
    </div>
    <div class="resource-table-filter-actions">
        <button type="submit" class="app-btn btn-neutral"><spring:message code="common.applyFilters" /></button>
    </div>
</form>

    <div class="erp-table-scroll">
    <table class="erp-table" data-table-sort-mode="local">
        <thead>
        <tr>
            <th><spring:message code="loan.applicationId" text="Loan Application ID" /></th>
            <th><spring:message code="loan.loanId" text="Loan ID" /></th>
            <th><spring:message code="common.applicant" text="Applicant" /></th>
            <th><spring:message code="loan.type" text="Loan Type" /></th>
            <th><spring:message code="common.amount" text="Amount" /></th>
            <th><spring:message code="review.disbursedAt" text="Disbursed At" /></th>
            <th><spring:message code="review.currentStatus" text="Current Status" /></th>
            <th data-table-actions-header></th>
        </tr>
        </thead>
        <tbody>
        <c:forEach items="${reportRows}" var="row">
            <tr>
                <td><a class="resource-table-id-link" href="<c:url value='/disbursement/loan-applications/${row.id}' />">${row.shortId}</a></td>
                <td><c:choose><c:when test="${not empty row.loanId and row.loanId != '-'}"><a class="resource-table-id-link" href="<c:url value='/disbursement/loan-applications/${row.id}' />"><c:out value="${row.loanId}" /></a></c:when><c:otherwise><c:out value="${empty row.loanId ? '-' : row.loanId}" /></c:otherwise></c:choose></td>
                <td>${row.applicantName}</td>
                <td>${row.loanTypeLabel}</td>
                <td><fmt:formatNumber value="${row.amount}" minFractionDigits="0" maxFractionDigits="2" /></td>
                <td>${appTime:display(row.disbursedAt)}</td>
                <td><span data-resource-status='<c:out value="${row.currentStatusLabel}" />'>${row.currentStatusLabel}</span></td>
                <td><a href="/disbursement/loan-applications/${row.id}" class="app-btn btn-primary"><spring:message code="common.open" text="Open" /></a></td>
            </tr>
        </c:forEach>
        <c:if test="${empty reportRows}">
            <tr>
                <td colspan="8" class="px-3 py-8 text-center text-slate-500">
                    <div class="resource-table-empty-message"><spring:message code="disbursement.reports.empty" text="No disbursed loans matched the selected period." /></div>
                </td>
            </tr>
        </c:if>
        </tbody>
    </table>
</div>
</div>

<%@ include file="../fragments/footer.jspf" %>
