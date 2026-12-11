<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="fmt" uri="jakarta.tags.fmt" %>
<%@ include file="../../fragments/header.jspf" %>
<%@ include file="../../fragments/sidebar.jspf" %>
<link rel="stylesheet" href="<c:url value='/css/accounting-ledger.css' />" />
<c:set var="assetPageTitle" value="asset.details" />
<%@ include file="breadcrumb.jspf" %>
<c:url value="/finance/fixed-assets/${asset.id}" var="assetDetailUrl" />
<sec:authorize access="@access.has(principal,'ACCOUNTING_JOURNALS_VIEW')" var="canViewJournal" />
<sec:authorize access="@access.has(principal,'ACCOUNTING_BUSINESS_VIEW')" var="canViewPayment" />
<header class="erp-page-header">
    <h1 class="erp-page-title"><spring:message code="asset.details" /></h1>
    <sec:authorize access="@access.has(principal,'FIXED_ASSETS_POST') and @access.has(principal,'ACCOUNTING_JOURNALS_VIEW') and @access.has(principal,'ACCOUNTING_JOURNALS_CREATE')">
        <c:if test="${asset.state eq 'ACTIVE' or asset.state eq 'NOT_READY'}"><a class="app-btn btn-neutral" href="${assetDetailUrl}/dispose"><spring:message code="asset.dispose" /></a></c:if>
    </sec:authorize>
</header>
<section class="erp-resource-section" aria-labelledby="asset-heading">
    <h2 id="asset-heading"><c:out value="${asset.name}" /></h2>
    <dl class="erp-detail-facts">
        <div><dt><spring:message code="asset.tag" /></dt><dd><c:out value="${asset.tag}" /></dd></div>
        <div><dt><spring:message code="asset.category" /></dt><dd><c:out value="${asset.category}" /></dd></div>
        <div><dt><spring:message code="common.status" /></dt><dd><spring:message code="asset.state.${asset.state}" /></dd></div>
        <div><dt><spring:message code="asset.acquired" /></dt><dd><c:out value="${asset.acquiredOn}" /></dd></div>
        <div><dt><spring:message code="asset.ready" /></dt><dd><c:out value="${asset.readyOn}" /></dd></div>
        <div><dt><spring:message code="${empty asset.openingOn?'asset.life':'asset.remainingLife'}" /></dt><dd><c:out value="${asset.lifeMonths}" /></dd></div>
        <div><dt><spring:message code="asset.cost" /> (TZS)</dt><dd><fmt:formatNumber value="${asset.cost}" minFractionDigits="2" maxFractionDigits="2" /></dd></div>
        <div><dt><spring:message code="asset.residual" /> (TZS)</dt><dd><fmt:formatNumber value="${asset.residual}" minFractionDigits="2" maxFractionDigits="2" /></dd></div>
        <c:if test="${asset.state ne 'PENDING'}">
            <div><dt><spring:message code="asset.accumulated" /> (TZS)</dt><dd><fmt:formatNumber value="${asset.accumulated}" minFractionDigits="2" maxFractionDigits="2" /></dd></div>
            <div><dt><spring:message code="asset.bookValue" /> (TZS)</dt><dd><fmt:formatNumber value="${asset.bookValue}" minFractionDigits="2" maxFractionDigits="2" /></dd></div>
        </c:if>
        <div><dt><spring:message code="asset.evidence" /></dt><dd><c:out value="${asset.evidence}" /></dd></div>
        <c:if test="${not empty asset.acquisitionVoucher}">
            <div><dt><spring:message code="asset.source" /></dt><dd>
                <c:set var="isPayment" value="${fn:startsWith(asset.acquisitionNumber,'PV')}" />
                <c:choose>
                    <c:when test="${(isPayment and canViewPayment) or (not isPayment and canViewJournal)}">
                        <a class="resource-table-id-link" href="<c:url value='/finance/vouchers/${isPayment?"payments":"journals"}/${asset.acquisitionVoucher}' />"><c:out value="${asset.acquisitionNumber}" /></a>
                    </c:when>
                    <c:otherwise><c:out value="${asset.acquisitionNumber}" /></c:otherwise>
                </c:choose>
            </dd></div>
        </c:if>
        <c:if test="${not empty asset.openingOn}"><div><dt><spring:message code="asset.basis.OPENING" /></dt><dd><c:out value="${asset.openingOn}" /></dd></div></c:if>
    </dl>
</section>
<section class="erp-resource-section" data-resource-table="fixed-asset-history" aria-labelledby="asset-history">
    <div class="app-table-titlebar"><h2 id="asset-history" class="erp-panel-title"><spring:message code="asset.history" /></h2></div>
    <div class="erp-table-scroll"><table class="erp-table" data-table-sort-mode="none" data-table-sort-reason="evidence-history">
        <thead><tr><th scope="col"><spring:message code="asset.date" /></th><th scope="col"><spring:message code="asset.event" /></th>
            <th scope="col"><spring:message code="asset.charge" /> (TZS)</th><th scope="col"><spring:message code="asset.voucherNumber" /></th>
            <th scope="col"><spring:message code="common.status" /></th></tr></thead>
        <tbody>
        <c:forEach items="${result.rows}" var="row">
            <tr><td><c:out value="${row.date}" /></td><td><spring:message code="asset.event.${row.kind}" /></td>
                <td><fmt:formatNumber value="${row.depreciation}" minFractionDigits="2" maxFractionDigits="2" /></td>
                <td><c:choose>
                    <c:when test="${canViewJournal}">
                        <a class="resource-table-id-link" href="<c:url value='/finance/vouchers/journals/${row.voucher}' />"><c:out value="${row.number}" /></a>
                    </c:when>
                    <c:otherwise><c:out value="${row.number}" /></c:otherwise>
                </c:choose></td>
                <td><spring:message code="${empty row.reversedOn?'asset.state.POSTED':'asset.state.REVERSED'}" /></td>
            </tr>
        </c:forEach>
        <c:if test="${empty result.rows}"><tr><td colspan="5"><div class="resource-table-empty-message"><spring:message code="asset.noHistory" /></div></td></tr></c:if>
        </tbody>
    </table></div>
    <c:set var="tableId" value="fixed-asset-history" /><c:set var="pagePath" value="/finance/fixed-assets/${asset.id}" />
    <%@ include file="pagination.jspf" %>
</section>
<%@ include file="../../fragments/footer.jspf" %>
