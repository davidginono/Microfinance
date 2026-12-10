<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ taglib prefix="fmt" uri="jakarta.tags.fmt" %>
<%@ taglib prefix="fn" uri="jakarta.tags.functions" %>
<%@ taglib prefix="spring" uri="http://www.springframework.org/tags" %>
<%@ include file="../fragments/header.jspf" %>
<%@ include file="../fragments/sidebar.jspf" %>
<%@ include file="../fragments/alerts.jspf" %>

<div class="erp-page-header" data-aws-page-header>
    <p class="erp-breadcrumb"><spring:message code="disbursement.archive.breadcrumb" text="Disbursement Panel / Archive" /></p>
</div>

<section class="erp-table-wrap" data-aws-table-region data-loading-label="Loading results..." aria-label="Disbursement Archive results" data-table-sync-query="true" data-resource-table="disbursement-archive-1" data-table-workspace data-resource-split data-table-title-id="disbursement-archive-title">
<div class="app-table-titlebar"><h2 class="erp-panel-title" data-workspace-title id="disbursement-archive-title"><spring:message code="disbursement.archive.title" text="Disbursement Archive" /></h2></div>
<form action="/disbursement/archive" method="get" class="erp-filter-form disbursement-archive-search-form aws-filter-toolbar" data-aws-filter-toolbar data-table-filter-for="disbursement-archive-1">
            <label class="block text-xs font-semibold uppercase tracking-wide text-slate-500">
                <spring:message code="common.status" />
                <select name="filter" class="aws-control">
                    <option value="ALL" ${currentFilterKey eq 'ALL' ? 'selected' : ''}><spring:message code="archive.allDisbursedLoans" text="All Disbursed Loans" /></option>
                    <option value="DISBURSED" ${currentFilterKey eq 'DISBURSED' ? 'selected' : ''}><spring:message code="archive.activeDisbursedLoans" text="Active Disbursed Loans" /></option>
                    <option value="PAID" ${currentFilterKey eq 'PAID' ? 'selected' : ''}><spring:message code="archive.paidLoans" text="Paid Loans" /></option>
                    <option value="DEFAULTED" ${currentFilterKey eq 'DEFAULTED' ? 'selected' : ''}><spring:message code="archive.defaultedLoans" text="Defaulted Loans" /></option>
                </select>
            </label>
            <label class="block text-xs font-semibold uppercase tracking-wide text-slate-500">
                <spring:message code="loan.loanId" text="Loan ID" />
                <input type="search"
                       name="searchId"
                       value="${fn:escapeXml(queueSearchValue)}"
                       placeholder='<spring:message code="common.searchLoanId" text="Search loan ID" />'
                       class="mt-1 w-full rounded border border-slate-300 bg-white px-3 py-2.5 text-sm text-slate-800" />
            </label>
            <label class="block text-xs font-semibold uppercase tracking-wide text-slate-500">
                <spring:message code="common.fromDate" text="From Date" />
                <input type="date" name="fromDate" value="${fromDate}" class="mt-1 w-full border border-slate-300 bg-white px-3 py-2.5 text-sm text-slate-800" />
            </label>
            <label class="block text-xs font-semibold uppercase tracking-wide text-slate-500">
                <spring:message code="common.toDate" text="To Date" />
                <input type="date" name="toDate" value="${toDate}" class="mt-1 w-full border border-slate-300 bg-white px-3 py-2.5 text-sm text-slate-800" />
            </label>
            <div class="disbursement-archive-search-actions">
                <c:if test="${not empty queueSearchValue or not empty fromDate or not empty toDate}">
                    <a href="/disbursement/archive?filter=${currentFilterKey}" class="app-btn btn-neutral"><spring:message code="common.reset" text="Reset" /></a>
                </c:if>
                <button type="submit" class="app-btn btn-primary"><spring:message code="common.applyFilters" text="Apply Filters" /></button>
            </div>
        </form>

    <div class="erp-table-scroll" data-view-position-key="disbursement-archive-table">
        <table class="erp-table">
        <thead>
        <tr>
            <th data-table-order="loan"><spring:message code="loan.loanId" text="Loan ID" /></th>
            <th data-table-order="number"><spring:message code="loan.applicationId" text="Loan Application ID" /></th>
            <th data-table-order="loanFor"><spring:message code="simpleGroup.loanFor" /></th>
            <th data-table-order="product"><spring:message code="reports.loanProduct" text="Loan Product" /></th>
            <th data-table-order="applicant"><spring:message code="common.applicant" text="Applicant" /></th>
            <th data-table-order="amount"><spring:message code="common.amount" text="Amount" /></th>
            <th data-table-order="disbursed"><spring:message code="review.disbursedAt" text="Disbursed At" /></th>
            <th data-table-order="status"><spring:message code="review.currentStatus" text="Current Status" /></th>
            <th data-table-actions-header><spring:message code="common.action" text="Action" /></th>
        </tr>
        </thead>
        <tbody>
        <c:forEach items="${archiveRows}" var="row">
            <tr>
                <td><c:choose><c:when test="${not empty row.loanId and row.loanId != '-'}"><a class="resource-table-id-link" href="<c:url value='/disbursement/loan-applications/${row.id}' />"><c:out value="${row.loanId}" /></a></c:when><c:otherwise><c:out value="${row.loanId}" /></c:otherwise></c:choose></td>
                <td><a class="resource-table-id-link" href="<c:url value='/disbursement/loan-applications/${row.id}' />">${row.applicationNumber}</a></td>
                <td><spring:message code="recording.loanFor.${row.loanFor}" /></td>
                <td><c:out value="${row.loanProductName}" /></td>
                <td>${row.applicantName}</td>
                <td><fmt:formatNumber value="${row.amount}" minFractionDigits="0" maxFractionDigits="2" /></td>
                <td>${appTime:display(row.disbursedAt)}</td>
                <td><span data-resource-status='<c:out value="${row.currentStatusLabel}" />'>${row.currentStatusLabel}</span></td>
                <td>
                    <div class="flex flex-row items-center gap-2 flex-nowrap">
                    <a href="/disbursement/loan-applications/${row.id}" class="app-btn btn-primary shrink-0"><spring:message code="common.open" text="Open" /></a>
                    <c:if test="${canDeleteArchivedLoans and row.disbursed eq 'true'}">
                        <form method="post" action="/disbursement/archive/${row.id}/delete" class="shrink-0"
                              data-archive-delete data-check-url="/disbursement/archive/${row.id}/delete-eligibility"
                              data-confirm-title="Delete loan ${fn:escapeXml(row.loanId)}?"
                              data-confirm-message="Permanently delete Loan ID ${fn:escapeXml(row.loanId)} and its reviews, guarantor requests, notifications and attachments from all archives? The audit record will remain."
                              data-confirm-proceed="Delete loan">
                            <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}" />
                            <button type="button" class="app-btn btn-danger" data-check-delete>Delete loan</button>
                        </form>
                    </c:if>
                    </div>
                </td>
            </tr>
        </c:forEach>
        <c:if test="${empty archiveRows}">
            <tr>
                <td colspan="9" class="px-3 py-8 text-center text-slate-500">
                    <div class="resource-table-empty-message"><spring:message code="disbursement.archive.empty" text="No disbursed loans matched the current filter." /></div>
                </td>
            </tr>
        </c:if>
        </tbody>
        </table>
    </div>
</section>

<c:if test="${archivePage.totalPages gt 1}">
    <div class="mt-4 flex items-center justify-between gap-3" data-table-pagination-shell>
        <span class="text-sm text-slate-500">Page ${archivePage.number + 1} of ${archivePage.totalPages}</span>
        <div class="flex gap-2" data-table-pagination data-table-for="disbursement-archive-1" data-page="${archivePage.number}" data-page-size="${archivePage.size}" data-pages="${archivePage.totalPages}" data-total="${archivePage.totalElements}">
            <c:if test="${not archivePage.first}">
                <c:url var="archivePreviousUrl" value="/disbursement/archive">
                    <c:param name="filter" value="${currentFilterKey}" />
                    <c:param name="searchId" value="${queueSearchValue}" />
                    <c:param name="fromDate" value="${fromDate}" />
                    <c:param name="toDate" value="${toDate}" />
                    <c:param name="page" value="${archivePage.number - 1}" />
                </c:url>
                <a class="app-btn btn-neutral" href="${archivePreviousUrl}" data-page-direction="previous"><spring:message code="common.previous" text="Previous" /></a>
            </c:if>
            <c:if test="${not archivePage.last}">
                <c:url var="archiveNextUrl" value="/disbursement/archive">
                    <c:param name="filter" value="${currentFilterKey}" />
                    <c:param name="searchId" value="${queueSearchValue}" />
                    <c:param name="fromDate" value="${fromDate}" />
                    <c:param name="toDate" value="${toDate}" />
                    <c:param name="page" value="${archivePage.number + 1}" />
                </c:url>
                <a class="app-btn btn-primary" href="${archiveNextUrl}" data-page-direction="next"><spring:message code="common.next" text="Next" /></a>
            </c:if>
        </div>
    </div>
</c:if>

<script src="${pageContext.request.contextPath}/js/archived-loan-delete.js" defer></script>
<%@ include file="../fragments/confirm-modal.jspf" %>
<%@ include file="../fragments/footer.jspf" %>
