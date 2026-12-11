<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ taglib prefix="spring" uri="http://www.springframework.org/tags" %>
<%@ taglib prefix="fmt" uri="jakarta.tags.fmt" %>
<%@ taglib prefix="appTime" uri="https://sacco.local/tags/time" %>
<spring:htmlEscape defaultHtmlEscape="true" />
<c:set var="base" value="/finance/overdue-penalties" />
<section class="erp-table-wrap" data-resource-table="penalty-register" data-table-workspace data-penalty-register="${tab}" data-aws-table-region>
    <div class="app-table-titlebar voucher-toolbar">
        <h2 class="erp-panel-title" data-workspace-title><spring:message code="penalty.title" /></h2>
        <button class="app-btn btn-neutral" data-table-command data-penalty-details disabled><spring:message code="penalty.view" /></button>
    </div>
    <form class="voucher-filters">
        <input type="hidden" name="tab" value="${tab}" />
        <label><spring:message code="penalty.search" /><input class="aws-control" name="search" maxlength="100" value="<c:out value='${search}' />" /></label>
        <button class="app-btn btn-neutral"><spring:message code="common.search" /></button>
    </form>
    <spring:message code="voucher.selectHelp" var="selectHelp" />
    <p class="sr-only" role="status" aria-live="polite" data-selection-status data-empty="${selectHelp}" data-selected="<spring:message code='voucher.selected' />">${selectHelp}</p>
    <div class="erp-table-scroll">
        <table class="erp-table"><thead><tr>
            <th data-table-order="loan"><spring:message code="penalty.loan" /></th><th data-table-order="client"><spring:message code="penalty.client" /></th><th data-table-order="product"><spring:message code="penalty.product" /></th>
            <th data-table-order="date"><spring:message code="penalty.date.${tab}" /></th>
            <c:if test="${tab eq 'REVIEW' or tab eq 'POSTED'}"><th data-table-order="amount"><spring:message code="penalty.amount" /> (TZS)</th><th data-table-order="state"><spring:message code="penalty.state" /></th></c:if>
        </tr></thead><tbody>
        <c:forEach items="${records.rows}" var="row">
            <c:url value="${base}/${row.loan}" var="recordUrl"><c:if test="${not empty row.request}"><c:param name="requestId" value="${row.request}"/></c:if></c:url>
            <tr data-table-item-id="${empty row.request ? row.loan : row.request}">
                <td><a class="resource-table-id-link" href="<c:out value='${recordUrl}' />"><c:out value="${row.number}" /></a></td>
                <td><c:out value="${row.client}" /></td><td><c:out value="${row.product}" /></td><td>${appTime:display(row.date)}</td>
                <c:if test="${tab eq 'REVIEW' or tab eq 'POSTED'}"><td class="voucher-numeric"><fmt:formatNumber value="${row.amount}" minFractionDigits="2" maxFractionDigits="2" /></td><td><spring:message code="penalty.event.${row.status}" /></td></c:if>
            </tr>
        </c:forEach>
        <c:if test="${empty records.rows}"><tr><td colspan="${tab eq 'REVIEW' or tab eq 'POSTED' ? 6 : 4}"><div class="erp-empty"><spring:message code="voucher.noMatches" /></div></td></tr></c:if>
        </tbody></table>
    </div>
    <%@ include file="pagination.jspf" %>
</section>
