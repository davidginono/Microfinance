<%@ page pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ taglib prefix="fmt" uri="jakarta.tags.fmt" %>
<%@ taglib prefix="form" uri="http://www.springframework.org/tags/form" %>
<%@ taglib prefix="spring" uri="http://www.springframework.org/tags" %>
<%@ include file="../../fragments/header.jspf" %>
<%@ include file="../../fragments/sidebar.jspf" %>
<c:url value="/finance/loan-records/direct" var="directUrl" />
<nav class="erp-page-path"><a href="<c:url value='/finance/loan-records' />"><spring:message code="recording.register.LOAN" /></a><span aria-hidden="true">›</span><span aria-current="page"><spring:message code="funding.direct.title" /></span></nav>
<div class="erp-page-header" data-aws-page-header><h1 class="erp-page-title"><spring:message code="funding.direct.title" /></h1></div>
<spring:message code="voucher.choose" var="chooseLabel" />
<form:form modelAttribute="recordForm" action="${directUrl}" method="post" cssClass="accounting-create-form" data-workspace-submit="recover">
    <form:hidden path="requestKey" /><form:hidden path="correctionOf" />
    <form:errors path="*" element="div" cssClass="loan-error-summary" />
    <div class="accounting-grid">
        <div data-loan-choice data-category="clients" data-choice-url="<c:url value='/finance/loan-recording/choices/clients' />">
            <label><spring:message code="recording.client" />
                <form:select path="clientId" required="required" cssClass="aws-control" data-choice-select="true">
                    <form:option value="" label="${chooseLabel}" />
                    <c:if test="${not empty selectedClientLabel}"><form:option value="${recordForm.clientId}" label="${selectedClientLabel}" /></c:if>
                </form:select>
            </label>
            <%@ include file="choice-search.jspf" %>
        </div>
        <div data-loan-choice data-category="direct-products" data-choice-url="<c:url value='/finance/loan-recording/choices/direct-products' />">
            <label><spring:message code="recording.product" />
                <form:select path="productId" required="required" cssClass="aws-control" data-choice-select="true">
                    <form:option value="" label="${chooseLabel}" />
                    <c:if test="${not empty selectedProduct}"><form:option value="${recordForm.productId}" label="${selectedProduct.label}" /></c:if>
                </form:select>
            </label>
            <%@ include file="choice-search.jspf" %>
        </div>
        <label><spring:message code="funding.applicationDate" /><form:input path="applicationDate" type="date" cssClass="aws-control" required="required" /></label>
        <label><spring:message code="funding.principal" /><form:input path="principal" type="number" min="0.01" step="0.01" cssClass="aws-control" required="required" /></label>
        <label><spring:message code="funding.tenure" /><form:input path="tenureValue" type="number" min="1" cssClass="aws-control" required="required" /></label>
        <label><spring:message code="recording.purpose" /><form:input path="purpose" maxlength="500" cssClass="aws-control" required="required" /></label>
    </div>
    <%@ include file="collection-methods.jspf" %>
    <c:if test="${not empty quote}">
        <dl class="accounting-grid">
            <div><dt><spring:message code="funding.interestRate" /></dt><dd><fmt:formatNumber value="${quote.rate * 100}" maxFractionDigits="4" />%</dd></div>
            <div><dt><spring:message code="funding.frequency" /></dt><dd><spring:message code="funding.frequency.${quote.frequency}" /></dd></div>
            <div><dt><spring:message code="funding.installment" /></dt><dd><fmt:formatNumber value="${quote.installment}" minFractionDigits="2" maxFractionDigits="2" /></dd></div>
        </dl>
    </c:if>
    <div class="accounting-form-actions">
        <a class="app-btn btn-neutral" href="<c:url value='/finance/loan-records' />"><spring:message code="common.cancel" /></a>
        <button type="submit" name="action" value="preview" class="app-btn btn-neutral"><spring:message code="voucher.preview" /></button>
        <button type="submit" name="action" value="send" class="app-btn btn-launch"><spring:message code="funding.direct.send" /></button>
    </div>
</form:form>
<%@ include file="../accounting-form-support.jspf" %>
<script src="<c:url value='/js/loan-recording.js' />" defer></script>
<%@ include file="../../fragments/footer.jspf" %>
