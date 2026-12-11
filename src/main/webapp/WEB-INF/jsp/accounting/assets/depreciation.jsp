<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="fmt" uri="jakarta.tags.fmt" %>
<%@ include file="../../fragments/header.jspf" %>
<%@ include file="../../fragments/sidebar.jspf" %>
<link rel="stylesheet" href="<c:url value='/css/accounting-ledger.css' />" />
<c:set var="assetPageTitle" value="asset.depreciation" />
<%@ include file="breadcrumb.jspf" %>
<c:url value="/finance/fixed-assets/depreciation" var="submitUrl" />
<c:if test="${not empty assetVoucher}">
    <p><a class="resource-table-id-link" href="<c:url value='/finance/vouchers/journals/${assetVoucher}' />"><spring:message code="asset.viewVoucher" /></a></p>
</c:if>
<c:if test="${not empty assetError or run.blocked}">
    <div class="console-message" data-message-type="error" role="alert">
        <spring:message code="${not empty assetError?assetError:'asset.error.monthOrder'}" />
    </div>
</c:if>
<section class="erp-table-wrap" data-resource-table="fixed-asset-depreciation" data-table-workspace data-table-tools="none" data-aws-no-refresh="true">
    <div class="app-table-titlebar"><h1 class="erp-panel-title"><spring:message code="asset.depreciation" /></h1></div>
    <div>
        <form method="get" action="${submitUrl}" class="erp-table-toolbar">
            <label class="erp-table-toolbar__control"><spring:message code="asset.month" />
                <input class="aws-control" name="month" type="month" required value="<c:out value='${month}' />" />
            </label>
            <button class="app-btn btn-neutral" type="submit"><spring:message code="asset.preview" /></button>
        </form>
    </div>
    <c:if test="${not empty run}">
        <div class="erp-table-scroll"><table class="erp-table" data-table-sort-mode="local">
            <thead><tr>
                <th scope="col"><spring:message code="asset.tag" /></th>
                <th scope="col"><spring:message code="asset.name" /></th>
                <th scope="col"><spring:message code="asset.earlier" /> (TZS)</th>
                <th scope="col"><spring:message code="asset.charge" /> (TZS)</th>
                <th scope="col"><spring:message code="asset.bookValue" /> (TZS)</th>
            </tr></thead>
            <tbody>
            <c:forEach items="${run.rows}" var="row">
                <tr>
                    <td><a class="resource-table-id-link" href="<c:url value='/finance/fixed-assets/${row.asset.id}' />"><c:out value="${row.asset.tag}" /></a></td>
                    <td><c:out value="${row.asset.name}" /></td>
                    <td><fmt:formatNumber value="${row.earlierCharge.max(0)}" minFractionDigits="2" maxFractionDigits="2" /></td>
                    <td><fmt:formatNumber value="${row.charge.subtract(row.earlierCharge.max(0))}" minFractionDigits="2" maxFractionDigits="2" /></td>
                    <td><fmt:formatNumber value="${row.closingValue()}" minFractionDigits="2" maxFractionDigits="2" /></td>
                </tr>
            </c:forEach>
            <c:if test="${empty run.rows}"><tr><td colspan="5"><div class="resource-table-empty-message"><spring:message code="asset.noDepreciation" /></div></td></tr></c:if>
            </tbody>
            <c:if test="${not empty run.rows and not run.blocked}"><tfoot>
                <tr><th scope="row" colspan="3"><spring:message code="asset.runTotal" /></th>
                    <td><fmt:formatNumber value="${run.total}" minFractionDigits="2" maxFractionDigits="2" /></td><td></td></tr>
            </tfoot></c:if>
        </table></div>
    </c:if>
</section>
<c:if test="${run.more and not run.blocked}"><p><spring:message code="asset.moreDepreciation" /></p></c:if>
<sec:authorize access="@access.has(principal,'FIXED_ASSETS_POST') and @access.has(principal,'ACCOUNTING_JOURNALS_VIEW') and @access.has(principal,'ACCOUNTING_JOURNALS_CREATE')">
    <c:if test="${not empty run.rows and not run.blocked}">
        <form method="post" action="${submitUrl}" class="accounting-actions accounting-form-actions" data-workspace-submit="recover">
            <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}" />
            <input type="hidden" name="month" value="<c:out value='${month}' />" />
            <input type="hidden" name="requestKey" value="${requestKey}" />
            <input type="hidden" name="preview" value="${run.fingerprint}" />
            <button class="app-btn btn-launch" type="submit"><spring:message code="asset.postDepreciation" /></button>
        </form>
    </c:if>
</sec:authorize>
<%@ include file="../../fragments/footer.jspf" %>
