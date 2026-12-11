<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %><%@ taglib prefix="spring" uri="http://www.springframework.org/tags" %>
<%@ taglib prefix="sec" uri="http://www.springframework.org/security/tags" %>
<%@ include file="../../fragments/header.jspf" %><%@ include file="../../fragments/sidebar.jspf" %>
<template data-resource-details-page></template>
<link rel="stylesheet" href="<c:url value='/css/accounting-ledger.css' />" />
<link rel="stylesheet" href="<c:url value='/css/receipt-batches.css' />" />
<c:url var="batchUrl" value="/finance/batches/receipts/${batch.id}" />
<c:url var="spreadsheetUrl" value="/finance/batches/receipts/${batch.id}/spreadsheet" />
<nav class="erp-page-path" aria-label="<spring:message code='common.breadcrumb' />">
    <a class="erp-page-path__item erp-page-path__link" href="${batchUrl}"><c:out value="${batch.title}" /></a>
    <span class="erp-page-path__item" aria-hidden="true">›</span>
    <span class="erp-page-path__item" aria-current="page"><spring:message code="batch.sheet.import" /></span>
</nav>
<div class="erp-page-header" data-aws-page-header><h1 class="erp-page-title"><spring:message code="batch.sheet.import" /></h1></div>
<c:set var="uploadError" value="${pageContext.request.method eq 'POST'}" />
<c:if test="${not empty spreadsheetError}">
    <c:set var="spreadsheetErrorMarkup">
        <div class="console-message" data-message-type="error" data-detail-error data-download-error-message role="alert">
            <c:if test="${not empty spreadsheetErrorLine}"><spring:message code="batch.sheet.line" arguments="${spreadsheetErrorLine}" htmlEscape="true" /> </c:if>
            <spring:message code="${spreadsheetError}" arguments="${errorArgument}" htmlEscape="true" />
        </div>
    </c:set>
</c:if>
<div class="accounting-workspace accounting-create-workspace">
    <section id="repayment-template" class="erp-resource-section" data-detail-panel>
        <h2 class="batch-import-panel-title"><spring:message code="batch.sheet.template" /></h2>
        <sec:authorize access="@access.has(principal,'FINANCIAL_REPORTS_VIEW') and @access.has(principal,'LOAN_REPORTS_VIEW') and @access.has(principal,'FINANCIAL_REPORTS_EXPORT')">
            <nav class="batch-template-types" aria-label="<spring:message code='batch.sheet.template' />">
                <a class="console-resource-link" data-template-mode="standard" data-native-navigation data-no-page-preloader="true" href="${spreadsheetUrl}?detailTab=repayment-template" aria-current="${expectedMode eq true?'false':'page'}"><spring:message code="batch.sheet.standard" /></a>
                <a class="console-resource-link" data-template-mode="expected" data-native-navigation data-no-page-preloader="true" href="${spreadsheetUrl}/expected?detailTab=repayment-template" aria-current="${expectedMode eq true?'page':'false'}"><spring:message code="batch.sheet.expected" /></a>
            </nav>
        </sec:authorize>
        <div data-batch-template-content data-ui-loading-region data-load-error="<spring:message code='batch.sheet.templateLoadFailed' htmlEscape='true' />">
        <div data-batch-template-fields="${expectedMode eq true?'expected':'standard'}">
        <c:if test="${not uploadError}">${spreadsheetErrorMarkup}</c:if>
        <c:choose><c:when test="${expectedMode eq true}">
        <form method="get" action="${spreadsheetUrl}/expected.xlsx" class="batch-expected-form" data-expected-period>
            <label><spring:message code="batch.sheet.period" /><select name="period" class="aws-control">
                <c:forEach items="${['DAY','WEEK','MONTH','YEAR']}" var="unit"><option value="${unit}" ${period eq unit?'selected':''}><spring:message code="batch.sheet.period.${unit}" /></option></c:forEach>
            </select></label>
            <label><spring:message code="batch.sheet.day" /><input class="aws-control" type="date" name="day" required value="${empty day?today:day}" /></label>
            <div><span><spring:message code="batch.sheet.range" /></span><output data-period-range aria-live="polite"><c:out value="${empty day?today:day}" /></output></div>
            <c:forEach items="${empty defaultOfficer ? ['clients','products','staff'] : ['clients','products']}" var="category">
                <c:set var="field" value="${category=='clients'?'clientId':category=='products'?'productId':'officerId'}" />
                <label data-loan-choice data-lazy-choice data-choice-url="<c:url value='/reports/financial/operations/expected-repayments/choices/${category}' />">
                    <spring:message code="management.${category=='clients'?'client':category=='products'?'productSearch':'officer'}" />
                    <select class="aws-control" name="${field}" data-choice-select data-searchable="true">
                        <option value="" data-empty-option="true"><spring:message code="management.${category=='clients'?'allClients':category=='products'?'allLoans':'allOfficers'}" /></option>
                    </select>
                    <%@ include file="../loans/choice-search.jspf" %>
                </label>
            </c:forEach>
            <c:if test="${not empty defaultOfficer}">
                <label><spring:message code="management.officer" />
                    <input class="aws-control" readonly value="<c:out value='${defaultOfficer.label}' />" />
                </label>
            </c:if>
            <div><button type="submit" class="app-btn btn-neutral" data-download-error-response><spring:message code="batch.sheet.download" /></button></div>
        </form>
        </c:when><c:otherwise>
        <form class="batch-template-form" method="get" action="${spreadsheetUrl}/template.xlsx">
            <label class="grid gap-2"><spring:message code="batch.sheet.search" />
                <input class="aws-control" name="search" maxlength="100" value="<c:out value='${search}' />" />
            </label>
            <button type="submit" class="app-btn btn-neutral" data-download-error-response><spring:message code="batch.sheet.download" /></button>
        </form>
        </c:otherwise></c:choose>
        </div>
        </div>
    </section>
    <form id="upload-repayments" method="post" enctype="multipart/form-data" class="accounting-create-form grid gap-4" action="${spreadsheetUrl}" data-detail-panel>
        <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}" />
        <section class="erp-resource-section">
            <h2 class="batch-import-panel-title"><spring:message code="batch.sheet.upload" /></h2>
            <div class="grid gap-3">
                <div data-batch-upload-fields="${expectedMode eq true?'expected':'standard'}">
                <div class="grid gap-3">
                <p><strong><spring:message code="${expectedMode eq true?'batch.sheet.expected':'batch.sheet.standard'}" /></strong></p>
                <p><spring:message code="${expectedMode eq true?'batch.sheet.expectedInstructions':'batch.sheet.instructions'}" /></p>
                <c:if test="${expectedMode eq true}">
                    <input type="hidden" name="expectedMode" value="true" />
                    <label class="grid gap-2"><spring:message code="batch.date" />
                        <input class="aws-control" type="date" name="paymentDate" value="${empty paymentDate?today:paymentDate}" max="${today}" required />
                    </label>
                </c:if>
                </div>
                </div>
                <label class="grid gap-2"><spring:message code="batch.receivingAccount" />
                    <select name="moneyAccountId" class="aws-control" data-batch-choice="money" data-searchable="true" required>
                        <option value=""><spring:message code="batch.choose" /></option>
                        <c:if test="${not empty selectedAccount}">
                            <option value="${selectedAccount.id}" selected><c:out value="${selectedAccount.label}" /></option>
                        </c:if>
                    </select>
                </label>
                <label class="grid gap-2"><spring:message code="batch.sheet.file" />
                    <input class="aws-control" type="file" name="file" accept=".xlsx" required />
                </label>
            </div>
        </section>
        <c:if test="${uploadError}">${spreadsheetErrorMarkup}</c:if>
        <div class="console-message" data-message-type="error" data-batch-error role="alert" hidden></div>
        <div class="accounting-actions accounting-form-actions">
            <a class="app-btn btn-neutral" href="${batchUrl}"><spring:message code="common.cancel" /></a>
            <button type="submit" class="app-btn btn-launch"><spring:message code="batch.sheet.addDrafts" /></button>
        </div>
    </form>
    <%@ include file="messages.jspf" %>
</div>
<script src="<c:url value='/js/loan-recording.js' />" defer></script>
<script src="<c:url value='/js/receipt-batches.js' />" defer></script>
<%@ include file="../../fragments/footer.jspf" %>
