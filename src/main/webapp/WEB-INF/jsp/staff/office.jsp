<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ taglib prefix="fmt" uri="jakarta.tags.fmt" %>
<%@ taglib prefix="spring" uri="http://www.springframework.org/tags" %>
<%@ taglib prefix="appTime" uri="https://sacco.local/tags/time" %>
<%@ include file="../fragments/header.jspf" %>
<%@ include file="../fragments/sidebar.jspf" %>
<link rel="stylesheet" href="<c:url value='/css/staff-office.css' />" />
<%@ include file="../fragments/alerts.jspf" %>
<c:set var="office" value="${officeView.office}" />
<spring:message code="${office.labelKey}" var="officeName" />
<c:url value="${office.base}/queue" var="queueUrl" />
<nav class="erp-page-path" aria-label="<spring:message code='office.path' />">
    <a href="<c:url value='/staff/dashboard' />"><spring:message code="menu.dashboard" /></a><span aria-hidden="true">›</span>
    <span><c:out value="${officeName}" /></span><span aria-hidden="true">›</span><span aria-current="page"><spring:message code="office.section.queue" /></span>
</nav>
<section class="erp-table-wrap" data-resource-table="staff-office-queue" data-table-selection="single"
    data-aws-table-region data-table-sync-query="true" data-table-title-id="office-queue-title"
    data-resource-split data-split-remote data-review-queue data-queue-url="${queueUrl}"
    data-split-error="<spring:message code='office.reviewLoadError' htmlEscape='true' />"
    data-review-error="<spring:message code='office.reviewLoadError' htmlEscape='true' />"
    data-save-error="<spring:message code='office.reviewSaveError' htmlEscape='true' />"
    data-review-changed="<spring:message code='office.reviewChanged' htmlEscape='true' />">
    <div class="app-table-titlebar">
        <h2 id="office-queue-title" class="erp-panel-title"><spring:message code="office.queueTitle" arguments="${officeName}" /></h2>
        <div class="accounting-actions" data-table-toolbar-for="staff-office-queue">
            <c:if test="${officeView.canApprove}"><button type="button" class="app-btn btn-neutral" data-table-command data-review-decision="APPROVE" disabled><spring:message code="loanGroups.approve" /></button></c:if>
            <c:if test="${officeView.canReject}"><button type="button" class="app-btn btn-neutral" data-table-command data-review-decision="REJECT" disabled><spring:message code="loanGroups.reject" /></button></c:if>
            <c:if test="${officeView.canVerify}">
                <button type="button" class="app-btn btn-neutral" data-table-command data-review-decision="VERIFY" disabled><spring:message code="loanGroups.verify" /></button>
                <button type="button" class="app-btn btn-neutral" data-table-command data-review-decision="RETURN" disabled><spring:message code="loanGroups.return" /></button>
            </c:if>
        </div>
    </div>
    <c:if test="${officeView.canReview}">
        <form method="get" action="${queueUrl}" class="office-queue-filters" data-table-filter-for="staff-office-queue">
            <input type="hidden" name="sort" value="<c:out value='${sort}' />" />
            <label><spring:message code="common.search" />
                <input class="aws-control" type="search" name="search" maxlength="100" value="<c:out value='${search}' />" placeholder="<spring:message code='office.reviewSearch' htmlEscape='true' />" />
            </label>
            <label><spring:message code="recording.product" /><input class="aws-control" type="search" name="product" maxlength="160" value="<c:out value='${filter.product}' />" /></label>
            <label><spring:message code="voucher.from" /><input class="aws-control" type="date" name="from" value="<c:out value='${filter.from}' />" /></label>
            <label><spring:message code="office.reviewTo" /><input class="aws-control" type="date" name="to" value="<c:out value='${filter.to}' />" /></label>
            <label><spring:message code="recording.recordedBy" /><input class="aws-control" type="search" name="recorder" maxlength="100" value="<c:out value='${filter.recorder}' />" /></label>
            <div class="resource-table-filter-actions">
                <button class="app-btn btn-neutral"><spring:message code="voucher.filter" /></button>
                <a class="app-btn btn-neutral" href="${queueUrl}" data-table-query-for="staff-office-queue"><spring:message code="voucher.clear" /></a>
            </div>
        </form>
    </c:if>
    <div class="erp-table-scroll">
        <table class="erp-table">
            <thead><tr>
                <th scope="col"><span class="sr-only"><spring:message code="voucher.select" /></span></th>
                <th scope="col" data-table-sort-asc="number" data-table-sort-desc="number_desc"><spring:message code="office.reviewLoanId" /></th>
                <th scope="col" data-table-sort-asc="name_asc" data-table-sort-desc="name_desc"><spring:message code="office.reviewClientGroup" /></th>
                <th scope="col" data-table-sort-asc="product_asc" data-table-sort-desc="product_desc"><spring:message code="recording.product" /></th>
                <th scope="col" data-table-sort-asc="amount_asc" data-table-sort-desc="amount_desc"><spring:message code="recording.principal" /> (TZS)</th>
                <th scope="col"><spring:message code="recording.tenureUnit" /></th>
                <th scope="col"><spring:message code="recording.installment" /> (TZS)</th>
                <th scope="col" data-table-sort-asc="oldest" data-table-sort-desc="newest"><spring:message code="recording.applicationDate" /></th>
                <th scope="col" data-table-sort-asc="recorded_asc" data-table-sort-desc="recorded_desc"><spring:message code="office.reviewRecordedAt" /></th>
                <th scope="col" data-table-sort-asc="recorder_asc" data-table-sort-desc="recorder_desc"><spring:message code="recording.recordedBy" /></th>
                <th scope="col"><spring:message code="loanGroups.count" /></th>
            </tr></thead>
            <tbody>
            <c:forEach items="${officeView.work.rows}" var="task">
                <c:set var="item" value="${task.review}" />
                <tr data-review-loan="${item.loanId}" data-split-url="${queueUrl}/${item.loanId}/preview"
                    data-can-approve="${officeView.canApprove}" data-can-reject="${officeView.canReject}">
                    <td><input type="checkbox" aria-label="<spring:message code='voucher.select' /> <c:out value='${task.number}' />" /></td>
                    <td><a class="resource-table-id-link" href="<c:url value='${task.href}' />"><c:out value="${task.number}" /></a></td>
                    <td><c:out value="${task.name}" /><c:if test="${not empty item.groupName}"><small class="office-review-secondary"><c:out value="${item.groupName}" /></small></c:if></td>
                    <td><c:out value="${item.product}" default="—" /></td>
                    <td class="office-amount"><fmt:formatNumber value="${task.amount}" minFractionDigits="2" maxFractionDigits="2" />
                        <c:if test="${not empty item.requested and item.requested ne task.amount}"><small class="office-review-secondary"><spring:message code="recording.requestedPrincipal" /> <fmt:formatNumber value="${item.requested}" minFractionDigits="2" maxFractionDigits="2" /></small></c:if>
                    </td>
                    <td><c:choose><c:when test="${not empty item.tenure}">${item.tenure} <spring:message code="recording.tenure.${item.tenureUnit}" text="—" /></c:when><c:otherwise>—</c:otherwise></c:choose>
                        <c:if test="${not empty item.frequency}"><small class="office-review-secondary"><spring:message code="recording.frequency.${item.frequency}" text="—" /></small></c:if>
                    </td>
                    <td class="office-amount"><c:choose><c:when test="${not empty item.installment}"><fmt:formatNumber value="${item.installment}" minFractionDigits="2" maxFractionDigits="2" /></c:when><c:otherwise>—</c:otherwise></c:choose></td>
                    <td>${empty item.applied ? '—' : appTime:display(item.applied)}</td>
                    <td>${empty item.recorded ? '—' : appTime:display(item.recorded)}</td>
                    <td><c:out value="${item.recorder}" default="—" /></td>
                    <td><spring:message code="userGroup.${task.reviewGroup}" /><small class="office-review-secondary"><spring:message code="${item.verification ? 'loanGroups.action.VERIFICATION' : 'loanGroups.action.APPROVAL'}" /> · <spring:message code="office.reviewProgress"><spring:argument value="${item.approved}" /><spring:argument value="${item.required}" /></spring:message></small></td>
                </tr>
            </c:forEach>
            <c:if test="${empty officeView.work.rows}"><tr><td colspan="11"><div class="resource-table-empty-message"><spring:message code="${not officeView.canReview ? 'office.noWorkAssigned' : not empty search or not empty filter.product or not empty filter.recorder or not empty filter.from or not empty filter.to ? 'credit.noMatches' : 'office.noLoanReviews'}" /></div></td></tr></c:if>
            </tbody>
        </table>
    </div>
    <div data-table-pagination data-page="${officeView.work.page}" data-table-for="staff-office-queue">
        <c:forEach items="${[-1,1]}" var="step"><c:if test="${step eq -1 ? officeView.work.page gt 0 : officeView.work.hasNext}">
            <c:url value="${office.base}/queue" var="pageUrl">
                <c:param name="page" value="${officeView.work.page+step}" /><c:param name="search" value="${search}" /><c:param name="sort" value="${sort}" />
                <c:param name="product" value="${filter.product}" /><c:param name="from" value="${filter.from}" /><c:param name="to" value="${filter.to}" />
            </c:url>
            <a data-page-direction="${step eq -1 ? 'previous' : 'next'}" href="<c:out value='${pageUrl}' />"><spring:message code="${step eq -1 ? 'common.previous' : 'common.next'}" /></a>
        </c:if></c:forEach>
    </div>
</section>
<c:if test="${officeView.canReview}"><%@ include file="loan-review-dialog.jspf" %></c:if>
<script src="<c:url value='/js/loan-review-queue.js' />" defer></script>
<%@ include file="../fragments/footer.jspf" %>
