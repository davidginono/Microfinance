<%@ taglib prefix="form" uri="http://www.springframework.org/tags/form" %>
<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ taglib prefix="spring" uri="http://www.springframework.org/tags" %>
<%@ taglib prefix="fmt" uri="jakarta.tags.fmt" %>
<%@ taglib prefix="sec" uri="http://www.springframework.org/security/tags" %>
<%@ taglib prefix="report" tagdir="/WEB-INF/tags" %>
<spring:htmlEscape defaultHtmlEscape="true" />
<%@ include file="../../fragments/header.jspf" %>
<%@ include file="../../fragments/sidebar.jspf" %>
<c:url var="bankBase" value="/reports/financial/bank-disbursements" />
<link rel="stylesheet" href="<c:url value='/css/accounting-ledger.css' />" />
<div class="accounting-workspace">
<div class="erp-page-header" data-aws-page-header><h1 class="erp-page-title"><spring:message code="${form.revision==0?'bankRecon.record':'bankRecon.edit'}" /></h1></div>
<form:form method="post" modelAttribute="form" action="${bankBase}/save" id="bank-transfer-form" data-bank-base="${bankBase}">
<form:hidden path="id" /><form:hidden path="revision" />
<spring:hasBindErrors name="form"><div class="coa-error" role="alert"><c:forEach items="${errors.allErrors}" var="issue"><p><c:choose><c:when test="${issue.code=='typeMismatch'}"><spring:message code="bankRecon.formError" /></c:when><c:otherwise><spring:message message="${issue}" /></c:otherwise></c:choose></p></c:forEach></div></spring:hasBindErrors>
<section class="accounting-form"><div class="accounting-grid">
<label data-loan-choice data-choice-url="${bankBase}/accounts" data-lazy-choice>
<spring:message code="bankRecon.account" /><form:select path="accountId" cssClass="aws-control" data-choice-select="" data-searchable="true" required="required"><form:option value="">—</form:option><c:if test="${not empty selected}"><form:option value="${selected.id}" label="${selected.label}" /></c:if><c:forEach items="${accounts}" var="acc"><c:if test="${acc.id!=selected.id}"><form:option value="${acc.id}" label="${acc.label}" /></c:if></c:forEach></form:select><span data-choice-error data-error="<spring:message code='recording.lookupError' />" data-search-label="<spring:message code="bankRecon.account" />" role="status"></span></label>
<label><spring:message code="bankRecon.reference" /><form:input path="reference" cssClass="aws-control" maxlength="100" required="required" /></label>
<label><spring:message code="bankRecon.date" /><form:input path="date" type="date" cssClass="aws-control" required="required" /></label>
<label><spring:message code="bankRecon.debitTzs" /><form:input path="debit" type="number" step="0.01" min="0.01" cssClass="aws-control" aria-describedby="debit-help" /><span id="debit-help"><spring:message code="bankRecon.debitHelp" /></span></label>
<label><spring:message code="bankRecon.evidence" /><form:input path="evidence" cssClass="aws-control" maxlength="240" required="required" /></label>
</div></section>
<section class="accounting-form"><h2><spring:message code="bankRecon.vouchers" /></h2>
<div class="accounting-grid" data-bank-picker hidden><label><spring:message code="bankRecon.find" /><input id="bank-pv-search" class="aws-control" type="search" maxlength="100" /></label>
<label><spring:message code="bankRecon.voucher" /><select class="aws-control" id="bank-pv-choice" data-native-select="true"><option value="">—</option></select></label></div>
<div class="accounting-actions" data-bank-picker hidden><button id="bank-pv-add" type="button" class="app-btn btn-neutral" disabled><spring:message code="bankRecon.add" /></button><button id="bank-pv-more" type="button" class="app-btn btn-neutral" hidden><spring:message code="bankRecon.more" /></button><span role="status" id="bank-pv-status" data-failed="<spring:message code='recording.lookupError' />" data-empty="<spring:message code="bankRecon.noCandidates" />" data-reversed="<spring:message code="bankRecon.reversed" />"></span></div>
<label><spring:message code="bankRecon.numbers" /><form:textarea path="numbers" rows="6" maxlength="21000" cssClass="aws-control" aria-describedby="numbers-help" /><span id="numbers-help"><spring:message code="bankRecon.numbersHelp" /></span></label>
</section></form:form>
<div class="accounting-actions accounting-form-actions"><a class="app-btn btn-neutral" href="<c:out value='${bankBase}${form.revision>0?"/":""}${form.revision>0?form.id:""}' />"><spring:message code="common.cancel" /></a><button class="app-btn btn-launch" type="submit" form="bank-transfer-form"><spring:message code="bankRecon.save" /></button></div>
<script defer src="<c:url value='/js/loan-recording.js' />"></script><script defer src="<c:url value='/js/bank-disbursement-picker.js' />"></script>
</div>
<%@ include file="../../fragments/footer.jspf" %>
