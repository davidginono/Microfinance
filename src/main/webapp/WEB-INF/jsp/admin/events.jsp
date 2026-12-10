<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ taglib prefix="spring" uri="http://www.springframework.org/tags" %>
<%@ include file="../fragments/header.jspf" %>
<%@ include file="../fragments/sidebar.jspf" %>
<%@ include file="../fragments/alerts.jspf" %>


<div class="erp-page-header" data-aws-page-header>
    <p class="erp-breadcrumb"><spring:message code="admin.events.breadcrumb" text="Admin Tools / Event Log" /></p>
</div>
<section class="erp-table-wrap admin-register-shell" aria-label="Event log results" data-resource-table="admin-events-1" data-table-workspace data-resource-split data-table-page-size="${selectedPageSize}" data-table-page-size-options="25 50 100">
    <div class="app-table-titlebar">
        <div class="app-table-heading"><h1 id="admin-events-title" data-workspace-title><spring:message code="admin.events.title" /></h1></div>
        <div class="app-table-toolbar">
            <a href="/admin/events" class="app-icon-button" aria-label="Refresh event log" title="Refresh event log">&#8635;</a>
        </div>
    </div>
    <form action="/admin/events" method="get" class="admin-filter-form admin-filter-bar aws-filter-toolbar" data-aws-filter-toolbar data-table-filter-for="admin-events-1">
        <c:if test="${superAdminScopeFilters}">
            <label class="admin-filter-field block min-w-0 text-sm font-semibold text-slate-700">
                Institution
                <select id="eventSaccoFilter" name="saccoId" class="mt-1 w-full border border-slate-300 bg-white px-3 py-2.5 text-slate-800 focus:border-sacco-blue focus:outline-none">
                    <option value="">All Institutions</option>
                    <c:forEach items="${registeredSaccos}" var="Sacco">
                        <option value="${Sacco.saccoId}" ${selectedSaccoId eq Sacco.saccoId ? 'selected' : ''}>${Sacco.saccoName}</option>
                    </c:forEach>
                </select>
            </label>
            <label class="admin-filter-field block min-w-0 text-sm font-semibold text-slate-700">
                Branch
                <select id="eventStationFilter" name="stationId" data-selected-station="${selectedStationId}" class="mt-1 w-full border border-slate-300 bg-white px-3 py-2.5 text-slate-800 focus:border-sacco-blue focus:outline-none">
                    <option value="">All Branches</option>
                    <c:forEach items="${selectedStationOptions}" var="Station">
                        <option value="${Station}" ${selectedStationId eq Station ? 'selected' : ''}>${Station}</option>
                    </c:forEach>
                </select>
                <div id="eventStationTemplate" hidden>
                    <c:forEach items="${registeredSaccos}" var="Sacco">
                        <c:forEach items="${Sacco.stationIds}" var="Station">
                            <span data-station-option data-sacco="${Sacco.saccoId}" data-station="${Station}"></span>
                        </c:forEach>
                    </c:forEach>
                </div>
            </label>
        </c:if>
        <label class="admin-filter-field admin-filter-field--date block min-w-0 text-sm font-semibold text-slate-700">
            Filter From
            <input type="date" name="dateFrom" value="${selectedDateFrom}" class="mt-1 w-full border px-3 py-2.5 text-slate-800 focus:border-sacco-blue focus:outline-none ${not empty dateFromError ? 'border-rose-300 bg-rose-50' : 'border-slate-300 bg-white'}" />
            <c:if test="${not empty dateFromError}">
                <span class="mt-1 block text-[0.78rem] font-normal normal-case tracking-normal text-rose-600">${dateFromError}</span>
            </c:if>
        </label>
        <label class="admin-filter-field admin-filter-field--date block min-w-0 text-sm font-semibold text-slate-700">
            Filter To
            <input type="date" name="dateTo" value="${selectedDateTo}" class="mt-1 w-full border px-3 py-2.5 text-slate-800 focus:border-sacco-blue focus:outline-none ${not empty dateToError ? 'border-rose-300 bg-rose-50' : 'border-slate-300 bg-white'}" />
            <c:if test="${not empty dateToError}">
                <span class="mt-1 block text-[0.78rem] font-normal normal-case tracking-normal text-rose-600">${dateToError}</span>
            </c:if>
        </label>
        <label class="admin-filter-field admin-filter-field--actor block min-w-0 text-sm font-semibold text-slate-700">
            Actor / User ID
            <input type="text" name="actorId" value="${selectedActorId}" placeholder="Search actor UUID or prefix" class="mt-1 w-full border border-slate-300 bg-white px-3 py-2.5 text-slate-800 focus:border-sacco-blue focus:outline-none" />
        </label>
        <label class="admin-filter-field admin-filter-field--rows block min-w-0 text-sm font-semibold text-slate-700" data-table-page-size-control>
            <span class="admin-filter-field--rows-label">Rows Per Page</span>
            <select name="size" class="mt-1 w-full border border-slate-300 bg-white px-3 py-2.5 text-slate-800 focus:border-sacco-blue focus:outline-none">
                <option value="25" ${selectedPageSize eq 25 ? 'selected' : ''}>25 rows</option>
                <option value="50" ${selectedPageSize eq 50 ? 'selected' : ''}>50 rows</option>
                <option value="100" ${selectedPageSize eq 100 ? 'selected' : ''}>100 rows</option>
            </select>
        </label>
        <div class="admin-filter-actions flex flex-wrap items-end gap-2">
            <button type="submit" class="app-btn btn-primary">Apply Filters</button>
            <a href="/admin/events" class="app-btn btn-neutral">Reset</a>
        </div>
    </form>
    <div class="erp-table-scroll" data-aws-table-region data-loading-label="Loading results...">
    <table class="erp-table">
        <thead>
        <tr>
            <th data-table-order="action">Action</th>
            <c:if test="${superAdminScopeFilters}">
                <th data-table-order="institution">Institution</th>
            </c:if>
            <th data-table-order="status">Status</th>
            <th data-table-order="entity">Entity</th>
            <th data-table-order="reference">Reference</th>
            <th data-table-order="actor">Actor ID</th>
            <th data-table-order="name">Name</th>
            <th data-table-order="date">Date</th>
        </tr>
        </thead>
        <tbody>
        <c:forEach items="${entries}" var="entry">
            <tr>
                <td class="px-3 py-2 font-semibold text-slate-900">${entry.displayAction}</td>
                <c:if test="${superAdminScopeFilters}">
                    <c:set var="entrySaccoName" value="${registeredSaccoNamesById[entry.saccoId]}" />
                    <td class="px-3 py-2">
                        <c:choose>
                            <c:when test="${not empty entrySaccoName}"><c:out value="${entrySaccoName}" /></c:when>
                            <c:otherwise>${entry.saccoReferenceLabel}</c:otherwise>
                        </c:choose>
                    </td>
                </c:if>
                <td class="px-3 py-2">
                    <span class="inline-flex rounded-full border px-2.5 py-1 text-xs font-semibold ${entry.statusBadgeClass}"><span data-resource-status="${empty entry.eventStatus ? 'SUCCESS' : entry.eventStatus}">${entry.displayStatus}</span></span>
                </td>
                <td class="px-3 py-2">${entry.displayEntityType}</td>
                <td class="px-3 py-2">${entry.shortEntityReference}</td>
                <td class="px-3 py-2">${entry.actorReferenceLabel}</td>
                <c:set var="actorName" value="${actorNamesById[entry.actorMemberIdText]}" />
                <td class="px-3 py-2">
                    <c:choose>
                        <c:when test="${empty entry.actorMemberId}">System</c:when>
                        <c:when test="${not empty actorName}"><c:out value="${actorName}" /></c:when>
                        <c:otherwise>Unknown actor</c:otherwise>
                    </c:choose>
                </td>
                <td class="px-3 py-2 whitespace-nowrap">${entry.createdAtLabel}</td>
            </tr>
        </c:forEach>
        <c:if test="${empty entries}">
            <tr><td colspan="${superAdminScopeFilters ? 8 : 7}" class="px-3 py-3 text-slate-500"><div class="resource-table-empty-message">No events recorded yet.</div></td></tr>
        </c:if>
        </tbody>
    </table>
    </div>
</section>
<c:if test="${entriesPage.totalPages gt 1}">
    <div class="mt-4 flex flex-col gap-3 rounded border border-slate-200 bg-white px-4 py-3 sm:flex-row sm:items-center sm:justify-between" data-table-pagination-shell>
        <p class="text-sm text-slate-600">Page <span class="font-semibold text-slate-800">${entriesPage.number + 1}</span> of <span class="font-semibold text-slate-800">${entriesPage.totalPages}</span></p>
        <div class="flex flex-wrap items-center gap-2" data-table-pagination data-table-for="admin-events-1" data-page="${entriesPage.number}" data-page-size="${entriesPage.size}" data-pages="${entriesPage.totalPages}" data-total="${entriesPage.totalElements}">
            <c:choose>
                <c:when test="${entriesPage.first}">
                    <span class="app-btn btn-neutral opacity-50">Previous</span>
                </c:when>
                <c:otherwise>
                    <a href="/admin/events?page=${entriesPage.number - 1}${eventsPaginationQuery}" class="app-btn btn-neutral" data-page-direction="previous">Previous</a>
                </c:otherwise>
            </c:choose>
            <c:choose>
                <c:when test="${entriesPage.last}">
                    <span class="app-btn btn-neutral opacity-50">Next</span>
                </c:when>
                <c:otherwise>
                    <a href="/admin/events?page=${entriesPage.number + 1}${eventsPaginationQuery}" class="app-btn btn-primary" data-page-direction="next">Next</a>
                </c:otherwise>
            </c:choose>
        </div>
    </div>
</c:if>

<c:if test="${superAdminScopeFilters}">
    <script>
        (function () {
            const SaccoFilter = document.getElementById('eventSaccoFilter');
            const StationFilter = document.getElementById('eventStationFilter');
            const StationTemplate = document.getElementById('eventStationTemplate');
            if (!SaccoFilter || !StationFilter || !StationTemplate) {
                return;
            }

            function refreshStations() {
                const selectedSacco = SaccoFilter.value;
                const selectedStation = StationFilter.dataset.selectedStation || '';
                StationFilter.innerHTML = '';

                const allOption = document.createElement('option');
                allOption.value = '';
                allOption.textContent = selectedSacco ? 'All Branches' : 'Select an institution first';
                StationFilter.appendChild(allOption);

                StationTemplate.querySelectorAll('[data-station-option]')
                    .forEach(option => {
                        if (option.dataset.sacco !== selectedSacco) {
                            return;
                        }
                        const next = document.createElement('option');
                        next.value = option.dataset.station;
                        next.textContent = option.dataset.station;
                        next.selected = option.dataset.station === selectedStation;
                        StationFilter.appendChild(next);
                    });
                StationFilter.disabled = !selectedSacco;
                StationFilter.dispatchEvent(new Event('change', { bubbles: true }));
            }

            SaccoFilter.addEventListener('change', function () {
                StationFilter.dataset.selectedStation = '';
                refreshStations();
            });
            refreshStations();
        })();
    </script>
</c:if>

<%@ include file="../fragments/footer.jspf" %>
