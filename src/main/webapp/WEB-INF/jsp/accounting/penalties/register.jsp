<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="appTime" uri="https://sacco.local/tags/time" %>
<%@ include file="../loans/support.jspf" %>
<c:set var="base" value="/finance/overdue-penalties" />
<div class="accounting-workspace" data-voucher-register data-base="<c:url value='${base}' />">
    <div class="accounting-actions flex-wrap" role="navigation" aria-label="<spring:message code='penalty.title' />">
        <c:forEach items="${['ELIGIBLE','REVIEW','POSTED','STOPPED']}" var="key">
            <c:url value="${base}" var="tabUrl"><c:param name="tab" value="${key}" /></c:url>
            <a class="app-btn ${tab eq key ? 'btn-launch' : 'btn-neutral'}" href="${tabUrl}" ${tab eq key ? 'aria-current="page"' : ''}><spring:message code="penalty.tab.${key}" /></a>
        </c:forEach>
    </div>
    <section class="erp-table-wrap" data-resource-table="penalty-register" data-table-workspace data-table-selection="single" data-aws-table-region>
        <div class="app-table-titlebar voucher-toolbar">
            <h2 class="erp-panel-title" data-workspace-title><spring:message code="penalty.title" /></h2>
            <button class="app-btn btn-neutral" data-table-command data-selection-action="details" disabled><spring:message code="penalty.view" /></button>
        </div>
        <form class="voucher-filters">
            <input type="hidden" name="tab" value="${tab}" />
            <label><spring:message code="penalty.search" /><input class="aws-control" name="search" maxlength="100" value="<c:out value='${search}' />" /></label>
            <button class="app-btn btn-neutral"><spring:message code="common.search" /></button>
        </form>
        <p class="sr-only" role="status" aria-live="polite" data-selection-status data-empty="<spring:message code='voucher.selectHelp' />" data-selected="<spring:message code='voucher.selected' />"></p>
        <div class="erp-table-scroll">
            <table class="erp-table"><thead><tr>
                <th><spring:message code="voucher.select" /></th><th data-table-order="loan"><spring:message code="penalty.loan" /></th><th data-table-order="client"><spring:message code="penalty.client" /></th><th data-table-order="product"><spring:message code="penalty.product" /></th>
                <th data-table-order="date"><spring:message code="penalty.date.${tab}" /></th>
                <c:if test="${tab eq 'REVIEW' or tab eq 'POSTED'}"><th data-table-order="amount"><spring:message code="penalty.amount" /> (TZS)</th><th data-table-order="state"><spring:message code="penalty.state" /></th></c:if>
            </tr></thead><tbody>
            <c:forEach items="${records.rows}" var="row">
                <c:url value="${base}/${row.loan}" var="recordUrl"><c:if test="${not empty row.request}"><c:param name="requestId" value="${row.request}"/></c:if></c:url>
                <tr data-voucher-id="${empty row.request ? row.loan : row.request}" data-record-url="${recordUrl}">
                    <td><input type="checkbox" class="voucher-select" aria-label="<spring:message code='voucher.select' /> <c:out value='${row.number}' />" /></td>
                    <td><a class="resource-table-id-link" href="${recordUrl}"><c:out value="${row.number}" /></a></td>
                    <td><c:out value="${row.client}" /></td><td><c:out value="${row.product}" /></td><td>${appTime:display(row.date)}</td>
                    <c:if test="${tab eq 'REVIEW' or tab eq 'POSTED'}"><td class="voucher-numeric"><fmt:formatNumber value="${row.amount}" minFractionDigits="2" maxFractionDigits="2" /></td><td><spring:message code="penalty.event.${row.status}" /></td></c:if>
                </tr>
            </c:forEach>
            <c:if test="${empty records.rows}"><tr><td colspan="${tab eq 'REVIEW' or tab eq 'POSTED' ? 7 : 5}"><div class="erp-empty"><spring:message code="voucher.noMatches" /></div></td></tr></c:if>
            </tbody></table>
        </div>
        <%@ include file="pagination.jspf" %>
    </section>
    <script src="<c:url value='/js/accounting-vouchers.js' />" defer></script>
</div>
<%@ include file="../../fragments/footer.jspf" %>
