<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="form" uri="http://www.springframework.org/tags/form" %>
<%@ taglib prefix="fmt" uri="jakarta.tags.fmt" %>
<%@ include file="../../fragments/header.jspf" %>
<%@ include file="../../fragments/sidebar.jspf" %>
<link rel="stylesheet" href="<c:url value='/css/accounting-ledger.css' />" />
<c:set var="assetPageTitle" value="asset.dispose" />
<%@ include file="breadcrumb.jspf" %>
<header class="erp-page-header"><h1 class="erp-page-title"><spring:message code="asset.dispose" /></h1></header>
<c:url value="/finance/fixed-assets/${asset.id}" var="detailUrl" />
<c:url value="/finance/fixed-assets/accounts" var="assetAccountsUrl" />
<spring:message code="voucher.loadError" var="accountLoadError" />
<div class="accounting-workspace accounting-create-workspace" data-resource-form-page>
    <form:form method="post" action="${detailUrl}/dispose" modelAttribute="disposalForm" cssClass="accounting-create-form" data-workspace-submit="recover">
        <form:hidden path="requestKey" /><form:hidden path="preview" />
        <section class="accounting-create-card accounting-form">
            <h2><c:out value="${asset.tag}" /> · <c:out value="${asset.name}" /></h2>
            <div class="loan-flow-panel-body accounting-grid">
                <label><spring:message code="asset.date" /><form:input path="date" cssClass="aws-control" type="date" max="${today}" required="required" />
                    <form:errors path="date" cssClass="field-error" /></label>
                <label><spring:message code="asset.proceeds" /> (TZS)<form:input path="proceeds" cssClass="aws-control" type="number" min="0" step="0.01" required="required" />
                    <form:errors path="proceeds" cssClass="field-error" /></label>
                <label><spring:message code="asset.evidence" /><form:input path="evidence" cssClass="aws-control" maxlength="500" required="required" htmlEscape="true" />
                    <form:errors path="evidence" cssClass="field-error" /></label>
            </div>
        </section>
        <c:if test="${not empty disposal}">
            <section class="accounting-create-card accounting-form">
                <h2><spring:message code="asset.preview" /></h2>
                <div class="loan-flow-panel-body">
                    <dl class="erp-detail-facts">
                        <div><dt><spring:message code="asset.finalDepreciation" /> (TZS)</dt>
                            <dd><fmt:formatNumber value="${disposal.due.charge}" minFractionDigits="2" maxFractionDigits="2" /></dd></div>
                        <div><dt><spring:message code="asset.bookValue" /> (TZS)</dt>
                            <dd><fmt:formatNumber value="${disposal.due.closingValue()}" minFractionDigits="2" maxFractionDigits="2" /></dd></div>
                        <div><dt><spring:message code="asset.gainLoss" /> (TZS)</dt>
                            <dd><fmt:formatNumber value="${disposal.result}" minFractionDigits="2" maxFractionDigits="2" /></dd></div>
                    </dl>
                    <div class="accounting-grid">
                        <c:if test="${disposal.proceeds.signum() gt 0}">
                            <c:set var="accountPath" value="proceedsAccount" /><c:set var="accountRole" value="PROCEEDS" /><c:set var="accountTitle" value="asset.proceedsAccount" /><c:set var="accountChoice" value="${proceedsChoice}" />
                            <%@ include file="account-field.jspf" %>
                        </c:if>
                        <c:if test="${disposal.result.signum() gt 0}">
                            <c:set var="accountPath" value="gainAccount" /><c:set var="accountRole" value="GAIN" /><c:set var="accountTitle" value="asset.gainAccount" /><c:set var="accountChoice" value="${gainChoice}" />
                            <%@ include file="account-field.jspf" %>
                        </c:if>
                        <c:if test="${disposal.result.signum() lt 0}">
                            <c:set var="accountPath" value="lossAccount" /><c:set var="accountRole" value="LOSS" /><c:set var="accountTitle" value="asset.lossAccount" /><c:set var="accountChoice" value="${lossChoice}" />
                            <%@ include file="account-field.jspf" %>
                        </c:if>
                    </div>
                </div>
            </section>
        </c:if>
        <div role="alert"><form:errors path="*" cssClass="field-error" element="div" /></div>
        <div class="accounting-actions accounting-form-actions">
            <a class="app-btn btn-neutral" href="${detailUrl}"><spring:message code="common.cancel" /></a>
            <button type="submit" name="action" value="preview" class="app-btn ${empty disposal?'btn-launch':'btn-neutral'}"><spring:message code="asset.preview" /></button>
            <c:if test="${not empty disposal}"><button type="submit" name="action" value="post" class="app-btn btn-launch"><spring:message code="asset.postDisposal" /></button></c:if>
        </div>
    </form:form>
</div>
<script src="<c:url value='/js/voucher-selects.js' />" defer></script>
<script src="<c:url value='/js/fixed-assets.js' />" defer></script>
<%@ include file="../../fragments/footer.jspf" %>
