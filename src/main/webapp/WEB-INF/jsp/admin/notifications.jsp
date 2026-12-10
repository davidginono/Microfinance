<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ taglib prefix="spring" uri="http://www.springframework.org/tags" %>
<%@ include file="../fragments/header.jspf" %>
<%@ include file="../fragments/sidebar.jspf" %>
<%@ include file="../fragments/alerts.jspf" %>

<div class="erp-page-header" data-aws-page-header>
    <p class="erp-breadcrumb"><spring:message code="admin.notifications.breadcrumb" text="Admin Tools / Notifications" /></p>
</div>
<div class="mb-3 flex items-center justify-end">
    <form action="/admin/notifications/mark-all-read" method="post" class="m-0" data-table-toolbar-for="admin-notifications-1">
        <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}" />
        <button type="submit" class="app-btn btn-primary"><spring:message code="notifications.markAllReadLong" text="Mark all as read" /></button>
    </form>
</div>
<div class="erp-table-wrap" data-aws-table-region data-loading-label="Loading results..." data-resource-table="admin-notifications-1" data-table-workspace data-table-title-id="admin-notifications-title">
<div class="app-table-titlebar"><h2 class="erp-panel-title" data-workspace-title id="admin-notifications-title"><spring:message code="notifications.title" text="Notifications" /></h2></div>
    <div class="erp-table-scroll">
    <table class="erp-table">
        <thead>
        <tr>
            <th class="px-3 py-2 text-left" data-table-order="subject"><spring:message code="common.subject" text="Subject" /></th>
            <th class="px-3 py-2 text-left" data-table-order="message"><spring:message code="common.message" text="Message" /></th>
            <th class="px-3 py-2 text-left" data-table-order="source"><spring:message code="notifications.source" text="Source" /></th>
            <th class="px-3 py-2 text-left" data-table-order="type"><spring:message code="notifications.type" text="Type" /></th>
            <th class="min-w-[11rem] whitespace-nowrap px-3 py-2 text-left" data-table-order="date"><spring:message code="loan.date" text="Date" /></th>
        </tr>
        </thead>
        <tbody>
        <c:forEach items="${notifications}" var="n">
            <tr id="notification-${n.id}" data-notification-href="/admin/notifications/${n.id}/open" class="cursor-pointer ${highlightNotificationId eq n.id ? 'bg-amber-50' : (n.unread ? 'bg-sacco-blue/5' : 'bg-white')}">
                <td class="px-3 py-3 align-top font-semibold text-slate-800">
                    <a href="/admin/notifications/${n.id}/open" class="flex items-start gap-3 hover:text-sacco-blue">
                        <c:if test="${n.unread}">
                            <span class="inline-flex w-16 shrink-0 justify-center rounded-full bg-red-500 px-2 py-0.5 text-[11px] font-bold uppercase text-white"><spring:message code="notifications.unread" text="Unread" /></span>
                        </c:if>
                        <c:if test="${not n.unread}">
                            <span class="w-16 shrink-0" aria-hidden="true"></span>
                        </c:if>
                        <span class="min-w-0"><c:out value="${n.subject}" /></span>
                    </a>
                </td>
                <td class="px-3 py-3 align-top">
                    <div class="notification-message"><c:out value="${n.message}" /></div>
                    <c:if test="${not empty n.detailItems}">
                        <ul tabindex="0" aria-label="<c:out value='${n.subject}'/>" class="notification-details mt-2 space-y-1 text-sm text-slate-500">
                            <c:forEach items="${n.detailItems}" var="detail">
                                <li><c:out value="${detail}" /></li>
                            </c:forEach>
                        </ul>
                    </c:if>
                </td>
                <td class="px-3 py-3 align-top"><c:out value="${n.source}" /></td>
                <td class="px-3 py-3 align-top"><c:out value="${n.typeLabel}" /></td>
                <td class="min-w-[11rem] whitespace-nowrap px-3 py-3 align-top"><c:out value="${n.createdAtLabel}" /></td>
            </tr>
        </c:forEach>
        <c:if test="${empty notifications}">
            <tr><td colspan="5" class="px-3 py-3 text-slate-500"><div class="resource-table-empty-message"><spring:message code="notifications.empty" text="No notifications yet." /></div></td></tr>
        </c:if>
        </tbody>
    </table>
</div>
</div>

<script>
    (() => {
        document.addEventListener("click", (event) => {
                const row=event.target.closest("[data-notification-href]");
                if (!row) return;
                if (event.target.closest("a, button, input, select, textarea")) {
                    return;
                }
                window.WorkspaceNavigation.navigate(row.dataset.notificationHref);
        });
    })();
</script>

<%@ include file="../fragments/footer.jspf" %>
