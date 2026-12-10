<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ include file="../fragments/header.jspf" %>
<template data-resource-details-page></template>
<%@ include file="../fragments/sidebar.jspf" %>
<%@ include file="../fragments/alerts.jspf" %>

<div class="erp-page-header" data-aws-page-header>
    <p class="erp-breadcrumb">Admin Tools / Incidents / Detail</p>
    <h1 class="erp-page-title">Incident Detail</h1>
</div>

<section class="grid gap-4 overflow-hidden xl:grid-cols-[minmax(0,1.3fr)_minmax(300px,0.9fr)]">
    <div class="min-w-0 erp-resource-section">
        <div class="flex flex-wrap items-start justify-between gap-3">
            <div>
                <p class="text-sm text-slate-500"><c:out value="${incident.category}" /></p>
                <h2 class="erp-panel-title"><c:out value="${incident.subject}" /></h2>
                <p class="mt-2 text-sm text-slate-600"><c:out value="${incident.message}" /></p>
            </div>
            <div class="flex flex-wrap gap-2 text-xs font-semibold">
                <span class="rounded-full bg-slate-100 px-3 py-1 text-slate-700"><span data-resource-status="<c:out value='${incident.status}' />"><c:out value="${incident.status}" /></span></span>
            </div>
        </div>
        <dl class="erp-detail-facts erp-detail-facts--two-columns">
            <div class="min-w-0"><dt>Source</dt><dd><c:out value="${incident.source}" /></dd></div>
            <div class="min-w-0"><dt>Created</dt><dd><c:out value="${appTime:format(incident.createdAt)}" /></dd></div>
            <div class="min-w-0"><dt>Updated</dt><dd><c:out value="${appTime:format(incident.updatedAt)}" /></dd></div>
            <div class="min-w-0"><dt>Resolved</dt><dd><c:out value="${empty incident.resolvedAt ? '-' : appTime:format(incident.resolvedAt)}" /></dd></div>
            <div class="min-w-0"><dt>Reporter</dt><dd>${empty incident.reportedByMemberId ? '-' : incident.reportedByMemberId}</dd></div>
            <div class="min-w-0"><dt>Related Notification</dt><dd>${empty incident.relatedNotificationId ? '-' : incident.relatedNotificationId}</dd></div>
        </dl>

        <div class="mt-5">
            <p class="text-sm text-slate-500">Raw Details</p>
            <pre class="mt-2 max-h-64 overflow-auto whitespace-pre-wrap break-all text-sm text-slate-700"><c:out value="${incident.detailsJson}" /></pre>
        </div>
    </div>

    <div class="min-w-0 erp-form-wrap">
        <h2 class="erp-panel-title">Update Incident</h2>
        <form action="/admin/incidents/${incident.id}" method="post" class="mt-4 space-y-4">
            <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}" />
            <div>
                <label for="incident-detail-status" class="mb-1 block text-sm font-semibold text-slate-700">Resolution Status</label>
                <select id="incident-detail-status" name="status" class="w-full border border-slate-300 px-3 py-3 focus:border-sacco-blue focus:outline-none">
                    <c:forEach items="${incidentStatuses}" var="item">
                        <option value="${item}" ${incident.status eq item ? 'selected' : ''}>${item}</option>
                    </c:forEach>
                </select>
            </div>
            <div>
                <label for="incident-detail-resolutionNote" class="mb-1 block text-sm font-semibold text-slate-700">Resolution Note</label>
                <textarea id="incident-detail-resolutionNote" name="resolutionNote" rows="7" class="w-full border border-slate-300 px-3 py-3 focus:border-sacco-blue focus:outline-none"><c:out value="${incident.resolutionNote}" /></textarea>
            </div>
            <button type="submit" class="app-btn btn-launch">Save Incident</button>
        </form>
    </div>
</section>

<c:if test="${isPlatformAdminIdentity or incident.source eq 'Member Support'}">
    <section class="grid gap-4 xl:grid-cols-2">
        <div class="erp-form-wrap">
            <h2 class="erp-panel-title">${isPlatformAdminIdentity ? 'Reply To Institution Admin' : 'Reply To Client'}</h2>
            <form action="/admin/incidents/${incident.id}/reply" method="post" class="mt-4 space-y-4">
                <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}" />
                <div>
                    <label for="incident-detail-subject" class="mb-1 block text-sm font-semibold text-slate-700">Subject</label>
                    <input id="incident-detail-subject" name="subject" value="Re: <c:out value='${incident.subject}' />" class="w-full border border-slate-300 px-3 py-3 focus:border-sacco-blue focus:outline-none" required />
                </div>
                <div>
                    <label for="incident-detail-message" class="mb-1 block text-sm font-semibold text-slate-700">Message</label>
                    <textarea id="incident-detail-message" name="message" rows="6" class="w-full border border-slate-300 px-3 py-3 focus:border-sacco-blue focus:outline-none" required></textarea>
                </div>
                <button type="submit" class="app-btn btn-launch">Send Reply</button>
            </form>
        </div>

        <c:if test="${isPlatformAdminIdentity}">
        <div class="erp-form-wrap">
            <h2 class="erp-panel-title">Broadcast To Institution Admins</h2>
            <form action="/admin/incidents/broadcast-minor-admins" method="post" class="mt-4 space-y-4">
                <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}" />
                <div>
                    <label for="incident-detail-subject-broadcast" class="mb-1 block text-sm font-semibold text-slate-700">Subject</label>
                    <input id="incident-detail-subject-broadcast" name="subject" class="w-full border border-slate-300 px-3 py-3 focus:border-sacco-blue focus:outline-none" required />
                </div>
                <div>
                    <label for="incident-detail-message-broadcast" class="mb-1 block text-sm font-semibold text-slate-700">Message</label>
                    <textarea id="incident-detail-message-broadcast" name="message" rows="6" class="w-full border border-slate-300 px-3 py-3 focus:border-sacco-blue focus:outline-none" required></textarea>
                </div>
                <button type="submit" class="app-btn btn-launch">Send Broadcast</button>
            </form>
        </div>
        </c:if>
    </section>
</c:if>

<%@ include file="../fragments/footer.jspf" %>
