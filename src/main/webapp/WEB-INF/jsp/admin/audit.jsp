<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ include file="../fragments/header.jspf" %>
<%@ include file="../fragments/sidebar.jspf" %>
<%@ include file="../fragments/alerts.jspf" %>

<div class="erp-page-header" data-aws-page-header>
    <p class="erp-breadcrumb">Admin Tools / Audit Log</p>
    <h1 class="erp-page-title" id="admin-audit-title">Audit Log</h1>
</div>
<div class="erp-table-wrap" data-aws-table-region data-loading-label="Loading results..." data-resource-table="admin-audit-1" data-resource-split data-table-title-id="admin-audit-title">
    <div class="erp-table-scroll">
    <table class="erp-table">
        <thead>
        <tr><th data-table-order="action">Action</th><th data-table-order="entity">Entity</th><th data-table-order="reference">Entity ID</th><th data-table-order="actor">Actor</th><th data-table-order="date">Date</th></tr>
        </thead>
        <tbody>
        <c:forEach items="${entries}" var="entry">
            <tr>
                <td class="px-3 py-2"><c:out value="${entry.displayAction}" /></td>
                <td class="px-3 py-2"><c:out value="${entry.displayEntityType}" /></td>
                <td class="px-3 py-2"><c:out value="${entry.shortEntityReference}" /></td>
                <td class="px-3 py-2"><c:out value="${entry.actorReferenceLabel}" /></td>
                <td class="px-3 py-2 whitespace-nowrap"><c:out value="${entry.createdAtLabel}" /></td>
            </tr>
        </c:forEach>
        <c:if test="${empty entries}">
            <tr><td colspan="5" class="px-3 py-3 text-slate-500"><div class="resource-table-empty-message">No audit entries yet.</div></td></tr>
        </c:if>
        </tbody>
    </table>
</div>
</div>

<%@ include file="../fragments/footer.jspf" %>
