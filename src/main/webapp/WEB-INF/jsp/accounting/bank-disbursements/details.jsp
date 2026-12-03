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
<nav class="erp-page-path"><a href="<c:out value='${bankBase}${query}' />"><spring:message code="bankRecon.title" /></a><span aria-hidden="true">›</span><span aria-current="page"><c:out value="${transfer.batchReference()}" /></span></nav>
<div class="erp-page-header erp-detail-header" data-aws-page-header><h1 class="erp-page-title"><c:out value="${transfer.batchReference()}" /></h1>
<div class="accounting-actions" data-aws-action-pin="true"><sec:authorize access="@access.has(principal,'FINANCIAL_REPORTS_EXPORT')"><c:forEach items="${['print','pdf']}" var="format"><a class="app-btn btn-neutral" data-print-action="${format=='print'}" href="<c:out value='${bankBase}/${transfer.id}/${format}${query}' />"><report:reportExport format="${format}" /></a></c:forEach></sec:authorize></div></div>
<section class="erp-panel"><div class="erp-panel-body"><dl class="accounting-grid">
<div><dt><spring:message code="bankRecon.date" /></dt><dd><c:out value="${transfer.date}" /></dd></div>
<div><dt><spring:message code="bankRecon.account" /></dt><dd><c:out value="${transfer.account}" /></dd></div>
<c:if test="${not transfer.historical()}"><div><dt><spring:message code="bankRecon.reference" /></dt><dd><c:out value="${empty transfer.reference ? '—' : transfer.reference}" /></dd></div></c:if>
<div><dt><spring:message code="bankRecon.count" /></dt><dd><c:out value="${transfer.count}" /></dd></div>
<div><dt><spring:message code="bankRecon.totalTzs" /></dt><dd><fmt:formatNumber value="${transfer.total}" minFractionDigits="2" maxFractionDigits="2" /></dd></div>
<c:if test="${transfer.historical()}"><div><dt><spring:message code="bankRecon.evidence" /></dt><dd><c:out value="${transfer.evidence}" /></dd></div>
<c:if test="${transfer.debit != null}"><div><dt><spring:message code="bankRecon.debitTzs" /></dt><dd><fmt:formatNumber value="${transfer.debit}" minFractionDigits="2" maxFractionDigits="2" /></dd></div></c:if></c:if>
<div><dt><spring:message code="bankRecon.status" /></dt><dd><spring:message code="bankRecon.${transfer.status()}" /></dd></div></dl></div></section>
<section class="erp-table-wrap" data-resource-table="transfer-vouchers"><div class="app-table-titlebar"><h2><spring:message code="bankRecon.vouchers" /></h2></div>
<div class="erp-table-scroll"><table class="erp-table" data-table-sort-mode="none" data-table-sort-reason="financial-statement"><thead><tr><th scope="col"><spring:message code="bankRecon.voucher" /></th><th scope="col"><spring:message code="bankRecon.date" /></th><th scope="col"><spring:message code="bankRecon.loan" /></th><th scope="col"><spring:message code="bankRecon.client" /></th><th scope="col"><spring:message code="bankRecon.amountTzs" /></th><th scope="col"><spring:message code="bankRecon.reversal" /></th></tr></thead>
<tbody><sec:authorize access="@access.has(principal,'ACCOUNTING_BUSINESS_VIEW') and @access.has(principal,'LOAN_RECORDING_VIEW')" var="canReadPv" />
<c:forEach items="${results.rows}" var="v"><tr><td><c:choose><c:when test="${canReadPv}"><a class="resource-table-id-link" href="<c:url value='/finance/vouchers/payments/${v.journalId}' />"><c:out value="${v.number}" /></a></c:when><c:otherwise><c:out value="${v.number}" /></c:otherwise></c:choose></td>
<td><c:out value="${v.date}" /></td><td><c:out value="${v.loan}" /></td><td><c:out value="${v.client}" default="—" /></td><td><c:choose><c:when test="${v.amount != null}"><fmt:formatNumber value="${v.amount}" minFractionDigits="2" maxFractionDigits="2" /></c:when><c:otherwise>—</c:otherwise></c:choose></td><td><c:choose><c:when test="${v.reversed}"><spring:message code="bankRecon.reversed" /></c:when><c:otherwise>—</c:otherwise></c:choose></td></tr></c:forEach>
<c:if test="${empty results.rows}"><tr><td colspan="6"><spring:message code="bankRecon.noVouchers" /></td></tr></c:if></tbody></table></div>
<div data-table-pagination data-page="${detailPage}" data-table-for="transfer-vouchers"><c:forEach items="${['previous','next']}" var="direction"><c:if test="${direction=='previous'?detailPage>0:results.hasNext}"><a data-page-direction="${direction}" href="<c:out value='${bankBase}/${transfer.id}${query}&detailPage=${detailPage+(direction=="previous"?-1:1)}' />"><spring:message code="common.${direction}" /></a></c:if></c:forEach></div></section>
<p class="reconciliation-cutoff"><spring:message code="bankRecon.cutoff" /> <c:out value="${appTime:display(filter.cutoff)}" /></p>
</div>
<%@ include file="../../fragments/footer.jspf" %>
