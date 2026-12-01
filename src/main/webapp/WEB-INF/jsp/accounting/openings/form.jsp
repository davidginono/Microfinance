<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="form" uri="http://www.springframework.org/tags/form" %>
<%@ include file="../../fragments/header.jspf" %>
<%@ include file="../../fragments/sidebar.jspf" %>
<link rel="stylesheet" href="<c:url value='/css/accounting-ledger.css' />" />
<spring:message code="${empty openingForm.replaces?'openings.new':'openings.correct'}" var="taskTitle" />
<spring:message code="openings.removeAccount" var="removeOpeningAccount" />
<spring:message code="voucher.loadError" var="openingAccountLoadError" />
<nav class="erp-page-path" aria-label="<spring:message code='common.breadcrumb' />">
    <a class="erp-page-path__link" href="<c:url value='/finance/opening-balances' />"><spring:message code="openings.title" /></a>
    <span aria-hidden="true">›</span><span aria-current="page"><c:out value="${taskTitle}" /></span>
</nav>
<header class="erp-page-header" data-aws-page-header><h1 class="erp-page-title"><c:out value="${taskTitle}" /></h1></header>
<c:url value="/finance/opening-balances" var="submitUrl" />
<div class="accounting-workspace accounting-create-workspace" data-resource-form-page>
    <form:form method="post" modelAttribute="openingForm" action="${submitUrl}" cssClass="accounting-create-form"
        data-workspace-submit="recover" data-opening-form="true" data-max-rows="${openingMaxRows}"
        data-account-url="${submitUrl}/accounts" data-account-error="${openingAccountLoadError}">
        <form:hidden path="requestKey" /><form:hidden path="replaces" /><form:hidden path="approvalRequired" />
        <section class="accounting-form accounting-create-card">
            <h2><spring:message code="openings.title" /></h2>
            <div class="loan-flow-panel-body accounting-grid">
                <label><spring:message code="openings.date" /><form:input path="date" type="date" max="${today}" cssClass="aws-control" required="required" /></label>
                <label><span><spring:message code="common.description" /> <small>(<spring:message code="common.optional" />)</small></span>
                    <form:input path="description" maxlength="160" cssClass="aws-control" htmlEscape="true" />
                </label>
                <c:if test="${not empty openingForm.replaces and not openingForm.approvalRequired}">
                    <label><spring:message code="openings.correctionReason" /><form:input path="correctionReason" maxlength="500" cssClass="aws-control" required="required" /></label>
                </c:if>
                <fieldset class="accounting-form-section">
                    <legend><spring:message code="openings.entries" /></legend>
                    <div data-opening-rows>
                        <c:forEach items="${openingForm.rows}" var="openingRow" varStatus="rowStatus">
                            <c:set var="openingAccountId" value="opening-account-${rowStatus.index}" />
                            <%@ include file="account-row.jspf" %>
                        </c:forEach>
                    </div>
                    <button class="app-btn btn-neutral" type="button" data-add-opening-row><spring:message code="coa.addAccount" /></button>
                    <c:set var="openingAccountId" value="opening-account-template" />
                    <template data-opening-row-template><%@ include file="account-row.jspf" %></template>
                </fieldset>
            </div>
        </section>
        <form:errors path="*" element="div" cssClass="console-message coa-error" role="alert" data-message-type="error" />
        <div class="accounting-actions accounting-form-actions">
            <a class="app-btn btn-neutral" href="${submitUrl}"><spring:message code="common.cancel" /></a>
            <button class="app-btn btn-launch" type="submit"><spring:message code="${openingForm.approvalRequired?'recording.submitReview':'openings.post'}" /></button>
        </div>
    </form:form>
</div>
<script src="<c:url value='/js/voucher-selects.js' />" defer></script>
<script src="<c:url value='/js/opening-balances.js' />" defer></script>
<%@ include file="../accounting-form-support.jspf" %>
<%@ include file="../../fragments/footer.jspf" %>
