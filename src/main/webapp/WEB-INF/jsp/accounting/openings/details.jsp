<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="appTime" uri="https://sacco.local/tags/time" %>
<%@ taglib prefix="fmt" uri="jakarta.tags.fmt" %>
<%@ include file="../../fragments/header.jspf" %>
<%@ include file="../../fragments/sidebar.jspf" %>
<link rel="stylesheet" href="<c:url value='/css/accounting-ledger.css' />" />
<nav class="erp-page-path" aria-label="<spring:message code='common.breadcrumb' />">
    <a class="erp-page-path__link" href="<c:url value='/finance/opening-balances' />"><spring:message code="openings.title" /></a>
    <span aria-hidden="true">›</span><span aria-current="page"><spring:message code="openings.details" /></span>
</nav>
<%@ include file="../../fragments/alerts.jspf" %>
<header class="erp-page-header" data-aws-page-header><h1 class="erp-page-title"><spring:message code="openings.details" /></h1></header>
<section class="erp-resource-section">
    <h2><spring:message code="openings.title" /></h2>
    <c:if test="${migrationOpening}"><a class="resource-table-id-link" href="<c:url value='/finance/opening-balances/migration/${proposal.id}'/>"><spring:message code="migration.preview"/></a></c:if>
    <dl class="erp-detail-facts">
        <div><dt><spring:message code="openings.date" /></dt><dd><c:out value="${appTime:display(proposal.date)}" /></dd></div>
        <c:if test="${not empty proposal.reference}">
            <div><dt><spring:message code="${proposal.hasEvidence?'voucher.reference':'common.description'}" /></dt><dd><c:out value="${proposal.reference}" /></dd></div>
        </c:if>
        <div><dt><spring:message code="common.status" /></dt><dd><spring:message code="openings.state.${proposal.state}" /></dd></div>
        <div><dt><spring:message code="openings.postingMode" /></dt><dd><spring:message code="${proposal.approvalRequired?'openings.modeReview':'openings.modeDirect'}" /></dd></div>
        <c:if test="${proposal.hasEvidence}">
            <div><dt><spring:message code="voucher.evidence" /></dt><dd><a class="resource-table-id-link" href="<c:url value='/finance/opening-balances/${proposal.id}/evidence' />"><spring:message code="openings.evidence" /></a></dd></div>
        </c:if>
        <c:if test="${proposal.approvalRequired}"><div><dt><spring:message code="workflows.approver"/></dt><dd>
            <c:choose><c:when test="${not empty assigned.staff}"><c:out value="${assigned.staffName}"/></c:when>
                <c:when test="${not empty assigned.group}"><spring:message code="userGroup.${assigned.group}"/></c:when>
                <c:otherwise><spring:message code="workflows.permissionHolders"/></c:otherwise></c:choose></dd></div></c:if>
        <c:if test="${not empty proposal.reason}"><div><dt><spring:message code="loanGroups.reason" /></dt><dd><c:out value="${proposal.reason}" /></dd></div></c:if>
    </dl>
</section>
<section class="erp-table-wrap" data-resource-table="opening-balance-lines">
    <div class="app-table-titlebar"><h2 class="erp-panel-title"><spring:message code="openings.entries" /></h2></div>
    <div class="erp-table-scroll"><table class="erp-table" data-table-sort-mode="local">
        <thead><tr><th><spring:message code="fs.account" /></th><th><spring:message code="fs.debit" /> (TZS)</th><th><spring:message code="fs.credit" /> (TZS)</th></tr></thead>
        <tbody><c:forEach items="${entries}" var="entry">
            <tr><td><c:out value="${entry.code}" /> · <c:out value="${entry.name}" /></td>
                <td><fmt:formatNumber value="${entry.debit}" minFractionDigits="2" maxFractionDigits="2" /></td>
                <td><fmt:formatNumber value="${entry.credit}" minFractionDigits="2" maxFractionDigits="2" /></td></tr>
        </c:forEach></tbody>
    </table></div>
</section>
<sec:authorize access="@access.has(principal,'ACCOUNTING_OPENING_BALANCES_APPROVE')">
    <c:if test="${independent and proposal.approvalRequired and proposal.state=='SUBMITTED'}">
        <form method="post" class="accounting-create-form" action="<c:url value='/finance/opening-balances/${proposal.id}/decision' />">
            <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}" />
            <section class="accounting-form accounting-create-card">
                <h2><spring:message code="loanGroups.review" /></h2>
                <div class="loan-flow-panel-body"><label><spring:message code="loanGroups.reason" />
                    <input class="aws-control" name="reason" maxlength="500" value="<c:out value='${reviewReason}' />" required />
                </label></div>
            </section>
            <c:if test="${not empty reviewError}"><div class="console-message" data-message-type="error" role="alert"><spring:message code="${reviewError}" /></div></c:if>
            <div class="accounting-actions accounting-form-actions">
                <button class="app-btn btn-neutral" type="submit" name="approved" value="false"><spring:message code="openings.return" /></button>
                <button class="app-btn btn-launch" type="submit" name="approved" value="true"><spring:message code="openings.approve" /></button>
            </div>
        </form>
    </c:if>
</sec:authorize>
<%@ include file="../../fragments/footer.jspf" %>
