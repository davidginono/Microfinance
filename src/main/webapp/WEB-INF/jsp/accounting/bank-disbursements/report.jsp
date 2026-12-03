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
<link rel="stylesheet" href="<c:url value='/css/financial-statements.css' />" />
<div class="accounting-workspace">
<div class="erp-page-header erp-detail-header" data-aws-page-header><h1 class="erp-page-title"><spring:message code="bankRecon.title" /></h1>
<div class="accounting-actions" data-aws-action-pin="true"><sec:authorize access="@access.has(principal,'FINANCIAL_REPORTS_EXPORT')"><c:forEach items="${['print','pdf']}" var="format"><a class="app-btn btn-neutral" data-print-action="${format=='print'}" href="<c:out value='${bankBase}/${format}${query}' />"><report:reportExport format="${format}" /></a></c:forEach></sec:authorize><sec:authorize access="@access.has(principal,'BANK_DISBURSEMENT_LINKS_UPDATE')"><a class="app-btn btn-launch" href="${bankBase}/new"><spring:message code="bankRecon.record" /></a></sec:authorize></div></div>
<form class="resource-table-filters" method="get" action="${bankBase}" data-table-filter-for="bank-transfers" data-aws-filter-toolbar>
<label><spring:message code="report.startDate" /><input class="aws-control" type="date" name="from" value="${filter.from}" required /></label>
<label><spring:message code="report.endDate" /><input class="aws-control" type="date" name="through" value="${filter.through}" required /></label>
<label><spring:message code="bankRecon.reference" /><input class="aws-control" name="search" maxlength="100" value="<c:out value="${filter.search}" />" /></label>
<button class="app-btn btn-neutral" type="submit"><spring:message code="management.run" /></button></form>
<section class="erp-table-wrap" data-resource-table="bank-transfers"><div class="app-table-titlebar"><h2><spring:message code="bankRecon.transfers" /></h2></div>
<div class="erp-table-scroll"><table class="erp-table" data-table-sort-mode="none" data-table-sort-reason="financial-statement">
<thead><tr><th scope="col"><spring:message code="bankRecon.date" /></th><th scope="col"><spring:message code="bankRecon.account" /></th><th scope="col"><spring:message code="bankRecon.reference" /></th><th scope="col"><spring:message code="bankRecon.debitTzs" /></th><th scope="col"><spring:message code="bankRecon.count" /></th><th scope="col"><spring:message code="bankRecon.totalTzs" /></th><th scope="col"><spring:message code="bankRecon.differenceTzs" /></th><th scope="col"><spring:message code="bankRecon.status" /></th><th scope="col"><spring:message code="bankRecon.details" /></th></tr></thead><tbody>
<c:forEach items="${results.rows}" var="t"><tr><td><c:out value="${t.date}" /></td><td><c:out value="${t.account}" /></td><td><c:out value="${t.reference}" /></td>
<td><c:choose><c:when test="${t.debit != null}"><fmt:formatNumber value="${t.debit}" minFractionDigits="2" maxFractionDigits="2" /></c:when><c:otherwise>—</c:otherwise></c:choose></td><td><c:out value="${t.count}" /></td><td><c:choose><c:when test="${t.total != null}"><fmt:formatNumber value="${t.total}" minFractionDigits="2" maxFractionDigits="2" /></c:when><c:otherwise>—</c:otherwise></c:choose></td><td><c:choose><c:when test="${t.difference() != null}"><fmt:formatNumber value="${t.difference()}" minFractionDigits="2" maxFractionDigits="2" /></c:when><c:otherwise>—</c:otherwise></c:choose></td><td><spring:message code="bankRecon.${t.status()}" /></td>
<td><a class="fs-details-button" href="<c:out value='${bankBase}/${t.id}${query}' />"><spring:message code="fs.details" /><span class="sr-only"> <c:out value="${t.reference}" /></span></a></td></tr></c:forEach>
<c:if test="${empty results.rows}"><tr><td colspan="9"><spring:message code="bankRecon.empty" /></td></tr></c:if></tbody></table></div>
<div data-table-pagination data-page="${filter.page}" data-table-for="bank-transfers"><c:if test="${filter.page>0}"><a data-page-direction="previous" href="<c:out value='${bankBase}${previous}' />"><spring:message code="common.previous" /></a></c:if>
<c:if test="${results.hasNext}"><a data-page-direction="next" href="<c:out value='${bankBase}${next}' />"><spring:message code="common.next" /></a></c:if></div></section>
<p class="reconciliation-cutoff"><spring:message code="bankRecon.cutoff" /> <c:out value="${appTime:display(filter.cutoff)}" /></p>
</div>
<%@ include file="../../fragments/footer.jspf" %>
