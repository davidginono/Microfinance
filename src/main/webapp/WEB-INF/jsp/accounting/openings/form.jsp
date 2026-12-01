<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="form" uri="http://www.springframework.org/tags/form" %>
<%@ include file="../../fragments/header.jspf" %>
<%@ include file="../../fragments/sidebar.jspf" %>
<link rel="stylesheet" href="<c:url value='/css/accounting-ledger.css' />" />
<spring:message code="${empty openingForm.replaces?'openings.new':'openings.correct'}" var="taskTitle" />
<nav class="erp-page-path" aria-label="<spring:message code='common.breadcrumb' />">
    <a class="erp-page-path__link" href="<c:url value='/finance/opening-balances' />"><spring:message code="openings.title" /></a>
    <span aria-hidden="true">›</span><span aria-current="page"><c:out value="${taskTitle}" /></span>
</nav>
<header class="erp-page-header" data-aws-page-header><h1 class="erp-page-title"><c:out value="${taskTitle}" /></h1></header>
<c:url value="/finance/opening-balances" var="submitUrl" />
<div class="accounting-workspace accounting-create-workspace" data-resource-form-page>
    <form:form method="post" modelAttribute="openingForm" action="${submitUrl}" enctype="multipart/form-data" cssClass="accounting-create-form" data-workspace-submit="recover">
        <form:hidden path="requestKey" /><form:hidden path="replaces" /><form:hidden path="approvalRequired" />
        <section class="accounting-form accounting-create-card">
            <h2><spring:message code="openings.title" /></h2>
            <div class="loan-flow-panel-body accounting-grid">
                <label><spring:message code="openings.date" /><form:input path="date" type="date" max="${today}" cssClass="aws-control" required="required" /></label>
                <label><spring:message code="voucher.reference" /><form:input path="reference" maxlength="160" cssClass="aws-control" required="required" /></label>
                <c:if test="${not empty openingForm.replaces and not openingForm.approvalRequired}">
                    <label><spring:message code="openings.correctionReason" /><form:input path="correctionReason" maxlength="500" cssClass="aws-control" required="required" /></label>
                </c:if>
                <label><spring:message code="openings.evidence" /><input type="file" name="evidence" accept="application/pdf,.pdf" required /></label>
                <label><spring:message code="openings.entries" /><form:textarea path="entries" rows="8" maxlength="200000" cssClass="aws-control" aria-describedby="opening-line-help" required="required" />
                    <small id="opening-line-help"><spring:message code="openings.lineHelp" /></small></label>
            </div>
        </section>
        <form:errors path="*" element="div" cssClass="console-message coa-error" />
        <div class="accounting-actions accounting-form-actions">
            <a class="app-btn btn-neutral" href="${submitUrl}"><spring:message code="common.cancel" /></a>
            <button class="app-btn btn-launch" type="submit"><spring:message code="${openingForm.approvalRequired?'recording.submitReview':'openings.post'}" /></button>
        </div>
    </form:form>
</div>
<%@ include file="../../fragments/footer.jspf" %>
