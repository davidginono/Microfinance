<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="form" uri="http://www.springframework.org/tags/form" %>
<%@ include file="../../fragments/header.jspf" %>
<%@ include file="../../fragments/sidebar.jspf" %>
<link rel="stylesheet" href="<c:url value='/css/accounting-ledger.css' />" />
<c:set var="assetPageTitle" value="asset.add" />
<%@ include file="breadcrumb.jspf" %>
<header class="erp-page-header"><h1 class="erp-page-title"><spring:message code="asset.add" /></h1></header>
<c:url value="/finance/fixed-assets" var="assetUrl" />
<c:url value="/finance/fixed-assets/accounts" var="assetAccountsUrl" />
<spring:message code="voucher.loadError" var="accountLoadError" />
<div class="accounting-workspace accounting-create-workspace" data-resource-form-page>
<form:form method="post" action="${assetUrl}" modelAttribute="assetForm" cssClass="accounting-create-form" data-workspace-submit="recover" data-asset-form="true">
    <form:hidden path="requestKey" />
    <section class="accounting-form accounting-create-card">
        <h2><spring:message code="asset.details" /></h2>
        <div class="loan-flow-panel-body accounting-grid">
            <label><spring:message code="asset.tag" /><form:input path="tag" cssClass="aws-control" required="required" maxlength="40" htmlEscape="true" />
                <form:errors path="tag" cssClass="field-error" /></label>
            <label><spring:message code="asset.name" /><form:input path="name" cssClass="aws-control" required="required" maxlength="160" htmlEscape="true" />
                <form:errors path="name" cssClass="field-error" /></label>
            <label><spring:message code="asset.category" /><form:input path="category" cssClass="aws-control" required="required" maxlength="80" htmlEscape="true" />
                <form:errors path="category" cssClass="field-error" /></label>
            <label><spring:message code="asset.acquired" /><form:input path="acquiredOn" type="date" max="${today}" cssClass="aws-control" required="required" />
                <form:errors path="acquiredOn" cssClass="field-error" /></label>
            <label><spring:message code="asset.ready" /><form:input path="readyOn" type="date" cssClass="aws-control" required="required" />
                <form:errors path="readyOn" cssClass="field-error" /></label>
            <label><spring:message code="asset.cost" /> (TZS)<form:input path="cost" type="number" min="0.01" step="0.01" cssClass="aws-control" required="required" />
                <form:errors path="cost" cssClass="field-error" /></label>
            <label><spring:message code="asset.residual" /> (TZS)<form:input path="residual" type="number" min="0" step="0.01" cssClass="aws-control" required="required" />
                <form:errors path="residual" cssClass="field-error" /></label>
            <spring:message code="asset.life" var="lifeLabel" /><spring:message code="asset.remainingLife" var="remainingLifeLabel" />
            <label><span data-asset-life data-full="${lifeLabel}" data-remaining="${remainingLifeLabel}"><c:out value="${assetForm.basis eq 'OPENING'?remainingLifeLabel:lifeLabel}" /></span>
                <form:input path="lifeMonths" type="number" min="1" max="600" cssClass="aws-control" required="required" />
                <form:errors path="lifeMonths" cssClass="field-error" /></label>
            <label><spring:message code="asset.source" /><form:select path="basis" cssClass="aws-control" data-asset-basis="true">
                <sec:authorize access="@access.has(principal,'FIXED_ASSETS_POST') and @access.has(principal,'ACCOUNTING_JOURNALS_CREATE') and @access.has(principal,'ACCOUNTING_JOURNALS_VIEW')">
                    <form:option value="PURCHASE"><spring:message code="asset.basis.PURCHASE" /></form:option>
                </sec:authorize>
                <form:option value="VOUCHER"><spring:message code="asset.basis.VOUCHER" /></form:option>
                <form:option value="OPENING"><spring:message code="asset.basis.OPENING" /></form:option>
            </form:select><form:errors path="basis" cssClass="field-error" /></label>
            <label data-asset-source="VOUCHER"><spring:message code="asset.voucherNumber" />
                <form:input path="voucherNumber" cssClass="aws-control" maxlength="40" htmlEscape="true" />
                <form:errors path="voucherNumber" cssClass="field-error" /></label>
            <label data-asset-source="OPENING"><spring:message code="asset.openingDepreciation" /> (TZS)
                <form:input path="openingDepreciation" cssClass="aws-control" type="number" min="0" step="0.01" />
                <form:errors path="openingDepreciation" cssClass="field-error" /></label>
            <label><spring:message code="asset.evidence" /><form:input path="evidence" cssClass="aws-control" maxlength="500" required="required" htmlEscape="true" />
                <form:errors path="evidence" cssClass="field-error" /></label>
        </div>
    </section>
    <section class="accounting-form accounting-create-card">
        <h2><spring:message code="asset.accounts" /></h2>
        <div class="loan-flow-panel-body accounting-grid">
            <c:set var="accountPath" value="costAccount" /><c:set var="accountRole" value="COST" /><c:set var="accountTitle" value="asset.costAccount" /><c:set var="accountChoice" value="${costChoice}" />
            <%@ include file="account-field.jspf" %>
            <c:set var="accountPath" value="accumulatedAccount" /><c:set var="accountRole" value="ACCUMULATED" /><c:set var="accountTitle" value="asset.accumulatedAccount" /><c:set var="accountChoice" value="${accumulatedChoice}" />
            <%@ include file="account-field.jspf" %>
            <c:set var="accountPath" value="expenseAccount" /><c:set var="accountRole" value="EXPENSE" /><c:set var="accountTitle" value="asset.expenseAccount" /><c:set var="accountChoice" value="${expenseChoice}" />
            <%@ include file="account-field.jspf" %>
            <div data-asset-source="PURCHASE">
                <c:set var="accountPath" value="paymentAccount" /><c:set var="accountRole" value="PAYMENT" /><c:set var="accountTitle" value="asset.paymentAccount" /><c:set var="accountChoice" value="${paymentChoice}" />
                <%@ include file="account-field.jspf" %>
            </div>
        </div>
        <div class="loan-flow-panel-body">
            <label><form:checkbox path="confirmed" required="required" /> <spring:message code="asset.confirmTerms" /></label>
        </div>
    </section>
    <div role="alert"><form:errors path="*" cssClass="field-error" element="div" /></div>
    <div class="accounting-actions accounting-form-actions">
        <a class="app-btn btn-neutral" href="${assetUrl}"><spring:message code="common.cancel" /></a>
        <button type="submit" class="app-btn btn-launch"><spring:message code="asset.save" /></button>
    </div>
</form:form>
</div>
<script src="<c:url value='/js/voucher-selects.js' />" defer></script>
<script src="<c:url value='/js/fixed-assets.js' />" defer></script>
<%@ include file="../../fragments/footer.jspf" %>
