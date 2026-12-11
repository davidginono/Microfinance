<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="fmt" uri="jakarta.tags.fmt" %>
<%@ include file="../../fragments/header.jspf" %>
<%@ include file="../../fragments/sidebar.jspf" %>
<link rel="stylesheet" href="<c:url value='/css/accounting-ledger.css' />" />
<nav class="erp-page-path" aria-label="<spring:message code='common.breadcrumb' />">
    <span aria-current="page"><spring:message code="asset.title" /></span>
</nav>
<%@ include file="../../fragments/alerts.jspf" %>
<c:url value="/finance/fixed-assets" var="assetUrl" />
<section class="erp-table-wrap" data-resource-table="fixed-assets" data-table-workspace>
    <header class="app-table-titlebar">
        <h1 class="erp-panel-title"><spring:message code="asset.title" /></h1>
        <sec:authorize access="@access.has(principal,'FIXED_ASSETS_CREATE')">
            <a class="app-btn btn-launch" href="${assetUrl}/new"><spring:message code="asset.add" /></a>
        </sec:authorize>
    </header>
    <form method="get" action="${assetUrl}" class="erp-table-toolbar">
        <label class="erp-table-toolbar__search"><spring:message code="asset.search" />
            <input class="aws-control" name="search" type="search" maxlength="100" value="<c:out value='${search}' />" />
        </label>
        <label class="erp-table-toolbar__control"><spring:message code="asset.asOf" />
            <input class="aws-control" name="through" type="date" required max="${today}" value="${through}" />
        </label>
        <button type="submit" class="app-btn btn-neutral"><spring:message code="asset.apply" /></button>
    </form>
    <div class="erp-table-scroll"><table class="erp-table">
        <thead><tr>
            <th scope="col" data-table-order="tag" aria-sort="ascending"><spring:message code="asset.tag" /></th>
            <th scope="col" data-table-order="name"><spring:message code="asset.name" /></th>
            <th scope="col" data-table-order="category"><spring:message code="asset.category" /></th>
            <th scope="col" data-table-order="cost"><spring:message code="asset.cost" /> (TZS)</th>
            <th scope="col" data-table-order="accumulated"><spring:message code="asset.accumulated" /> (TZS)</th>
            <th scope="col" data-table-order="bookValue"><spring:message code="asset.bookValue" /> (TZS)</th>
            <th scope="col" data-table-order="state"><spring:message code="common.status" /></th>
        </tr></thead>
        <tbody>
        <c:forEach items="${result.rows}" var="row">
            <tr>
                <td><a class="resource-table-id-link" href="${assetUrl}/${row.id}"><c:out value="${row.tag}" /></a></td>
                <td><c:out value="${row.name}" /></td><td><c:out value="${row.category}" /></td>
                <td><fmt:formatNumber value="${row.cost}" minFractionDigits="2" maxFractionDigits="2" /></td>
                <td><c:if test="${row.state ne 'PENDING'}"><fmt:formatNumber value="${row.accumulated}" minFractionDigits="2" maxFractionDigits="2" /></c:if></td>
                <td><fmt:formatNumber value="${row.bookValue}" minFractionDigits="2" maxFractionDigits="2" /></td>
                <td><spring:message code="asset.state.${row.state}" /></td>
            </tr>
        </c:forEach>
        <c:if test="${empty result.rows}"><tr><td colspan="7"><div class="resource-table-empty-message"><spring:message code="asset.empty" /></div></td></tr></c:if>
        </tbody>
    </table></div>
    <c:set var="tableId" value="fixed-assets" /><c:set var="pagePath" value="/finance/fixed-assets" />
    <%@ include file="pagination.jspf" %>
</section>
<%@ include file="../../fragments/footer.jspf" %>
