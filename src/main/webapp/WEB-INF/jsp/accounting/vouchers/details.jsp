<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ taglib prefix="spring" uri="http://www.springframework.org/tags" %>
<%@ taglib prefix="sec" uri="http://www.springframework.org/security/tags" %>
<%@ taglib prefix="fmt" uri="jakarta.tags.fmt" %>
<%@ include file="../../fragments/header.jspf" %>
<template data-resource-details-page></template>
<%@ include file="../../fragments/sidebar.jspf" %>
<link rel="stylesheet" href="<c:url value='/css/accounting-ledger.css' />" />
<link rel="stylesheet" href="<c:url value='/css/accounting-vouchers.css' />" />

<sec:authorize access="@access.has(principal, 'FINANCIAL_REPORTS_EXPORT')" var="canExportVoucher" />
<%@ include file="export-header.jspf" %>
<div class="accounting-workspace">
<c:if test="${canExportVoucher}"><details class="voucher-record-details" data-detail-persistent><summary><spring:message code="approval.voucherHeader" /></summary></c:if>
<%@ include file="document.jspf" %>
<c:if test="${canExportVoucher}"></details></c:if>
<c:if test="${not voucher.systemIssued and empty voucher.reversesId and empty voucher.reversedBy}"><sec:authorize access="@access.has(principal, '${reverseClaim}')"><section class="accounting-form"><details><summary><spring:message code="voucher.reverse" /></summary><p class="voucher-help"><spring:message code="voucher.reverseHelp" /></p><c:if test="${not empty reverseError}"><p class="coa-error" role="alert"><spring:message code="${reverseError}" /></p></c:if><form method="post" action="<c:url value='${base}/${voucher.id}/reverse' />"><input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}" /><input type="hidden" name="requestKey" value="${reverseKey}" /><div class="accounting-grid"><label><spring:message code="voucher.date" /><input type="date" class="aws-control" name="effectiveDate" value="<c:out value='${today}' />" min="${voucher.effectiveDate}" required /></label><label><spring:message code="voucher.reason" /><input class="aws-control" name="reason" maxlength="500" value="<c:out value='${reason}' />" required /></label></div><div class="accounting-actions"><button class="app-btn btn-primary"><spring:message code="voucher.reverse" /></button></div></form></details></section></sec:authorize></c:if>
</div><%@ include file="../../fragments/footer.jspf" %>
