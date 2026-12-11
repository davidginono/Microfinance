<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="fmt" uri="jakarta.tags.fmt" %>
<%@ include file="../../fragments/header.jspf" %>
<%@ include file="../../fragments/sidebar.jspf" %>
<link rel="stylesheet" href="<c:url value='/css/accounting-ledger.css' />" />
<c:set var="assetPageTitle" value="asset.reconciliation" />
<%@ include file="breadcrumb.jspf" %>
<c:url value="/finance/fixed-assets/reconciliation" var="submitUrl" />
<section class="erp-table-wrap" data-resource-table="fixed-asset-reconciliation" data-table-workspace>
    <div class="app-table-titlebar"><h1 class="erp-panel-title"><spring:message code="asset.reconciliation" /></h1></div>
    <form method="get" action="${submitUrl}" class="erp-table-toolbar">
        <label class="erp-table-toolbar__control"><spring:message code="asset.asOf" /><input class="aws-control" name="through" type="date" required max="${today}" value="${through}" /></label>
        <button class="app-btn btn-neutral" type="submit"><spring:message code="asset.apply" /></button>
    </form>
    <div class="erp-table-scroll"><table class="erp-table">
        <thead><tr>
            <th scope="col" data-table-order="account"><spring:message code="asset.account" /></th>
            <th scope="col" data-table-order="register"><spring:message code="asset.registerBalance" /> (TZS)</th>
            <th scope="col" data-table-order="ledger"><spring:message code="asset.ledgerBalance" /> (TZS)</th>
            <th scope="col" data-table-order="difference"><spring:message code="asset.difference" /> (TZS)</th>
            <th scope="col" data-table-order="state" aria-sort="descending"><spring:message code="common.status" /></th>
        </tr></thead>
        <tbody>
        <c:forEach items="${result.rows}" var="row">
            <tr><td><c:out value="${row.code}" /> <c:out value="${row.name}" /></td>
                <td><fmt:formatNumber value="${row.register}" minFractionDigits="2" maxFractionDigits="2" /></td>
                <td><fmt:formatNumber value="${row.ledger}" minFractionDigits="2" maxFractionDigits="2" /></td>
                <td><fmt:formatNumber value="${row.difference()}" minFractionDigits="2" maxFractionDigits="2" /></td>
                <td><spring:message code="${row.difference().signum() eq 0?'asset.matched':'asset.checkBalance'}" /></td>
            </tr>
        </c:forEach>
        <c:if test="${empty result.rows}"><tr><td colspan="5"><div class="resource-table-empty-message"><spring:message code="asset.reconciliationEmpty" /></div></td></tr></c:if>
        </tbody>
    </table></div>
    <c:set var="tableId" value="fixed-asset-reconciliation" /><c:set var="pagePath" value="/finance/fixed-assets/reconciliation" />
    <%@ include file="pagination.jspf" %>
</section>
<%@ include file="../../fragments/footer.jspf" %>
