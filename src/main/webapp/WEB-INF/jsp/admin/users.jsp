<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ taglib prefix="spring" uri="http://www.springframework.org/tags" %>
<%@ include file="../fragments/header.jspf" %>
<%@ include file="../fragments/sidebar.jspf" %>
<%@ include file="../fragments/alerts.jspf" %>
<%@ include file="../fragments/admin-workspace-support.jspf" %>


<div class="erp-page-header" data-aws-page-header>
    <p class="erp-breadcrumb"><spring:message code="admin.users.breadcrumb" text="Admin Tools / Users &amp; Roles" /></p>
</div>

<c:if test="${not empty createdStaffUserId}">
    <div class="admin-created-user-id mb-4" aria-live="polite">
        <p class="text-xs font-semibold uppercase tracking-wide">Created Staff User ID</p>
        <p class="mt-1 text-sm font-semibold"><c:out value="${createdStaffUserId}" /></p>
        <c:if test="${not empty createdStaffMemberNumber}">
            <p class="mt-1 text-xs">Staff Number <c:out value="${createdStaffMemberNumber}" /></p>
        </c:if>
    </div>
</c:if>

<c:set var="userTotal" value="${usersPage.totalElements}" />
<c:set var="userSliceStart" value="${userTotal == 0 ? 0 : (usersPage.number * usersPage.size) + 1}" />
<c:set var="userSliceEndRaw" value="${(usersPage.number * usersPage.size) + users.size()}" />
<c:set var="userSliceEnd" value="${userTotal == 0 ? 0 : userSliceEndRaw}" />
<section class="erp-table-wrap admin-register-shell admin-users-register" aria-label="<spring:message code='admin.users.title' />" data-resource-table="admin-users-1" data-table-workspace data-resource-split data-table-page-size="${selectedPageSize}" data-table-page-size-options="25 50 100">
    <div class="app-table-titlebar">
        <div class="app-table-heading">
            <h2 id="admin-users-title" data-workspace-title><spring:message code="admin.users.title" /> <span class="app-table-count">(${userTotal})</span></h2>
        </div>
        <div class="app-table-toolbar">

            <button type="button" class="app-btn btn-launch" data-user-modal-open="create-user"><spring:message code="admin.workspace.createStaff" /></button>
        </div>
    </div>

    <form method="get" action="/admin/users" class="admin-filter-form aws-filter-toolbar admin-users-filter-form" data-aws-filter-toolbar data-table-filter-for="admin-users-1">
        <label class="admin-users-filter-field admin-users-filter-field--type">
            <span><spring:message code="admin.workspace.searchBy" /></span>
            <select name="searchBy" class="fcms-control w-full" aria-label="<spring:message code='admin.workspace.searchBy' />">
                <option value="userId" ${selectedUserSearchBy eq 'userId' ? 'selected' : ''}><spring:message code="admin.workspace.userId" /></option>
                <option value="name" ${selectedUserSearchBy eq 'name' ? 'selected' : ''}><spring:message code="admin.workspace.name" /></option>
            </select>
        </label>

        <label class="admin-users-filter-field admin-users-filter-field--query">
            <span><spring:message code="common.search" /></span>
            <input type="search"
                   name="query"
                   value="${selectedUserQuery}"
                   class="fcms-control w-full"
                   placeholder="<spring:message code='admin.workspace.searchUsers' />"
                   title="<spring:message code='admin.workspace.searchUsers' />" />
        </label>

        <c:if test="${staffBranches.size() gt 1}">
            <label class="admin-users-filter-field admin-users-filter-field--branch">
                <span><spring:message code="branches.branch" /></span>
                <select class="fcms-control w-full" name="branch">
                    <c:forEach var="choice" items="${staffBranches}">
                        <option value="<c:out value='${choice}' />" ${selectedStaffBranch eq choice ? 'selected' : ''}><c:out value="${choice}" /></option>
                    </c:forEach>
                </select>
            </label>
        </c:if>

        <label class="admin-users-filter-field admin-users-filter-field--rows" data-table-page-size-control>
            <span class="sr-only"><spring:message code="admin.workspace.pageSize" /></span>
            <select name="size" class="fcms-control w-full" aria-label="<spring:message code='admin.workspace.pageSize' />">
                <option value="25" ${selectedPageSize == 25 ? 'selected' : ''}>25 rows</option>
                <option value="50" ${selectedPageSize == 50 ? 'selected' : ''}>50 rows</option>
                <option value="100" ${selectedPageSize == 100 ? 'selected' : ''}>100 rows</option>
            </select>
        </label>

        <div class="admin-users-filter-actions">
            <button type="submit" class="app-btn btn-neutral"><spring:message code="common.search" /></button>
            <a href="/admin/users" class="app-btn btn-neutral"><spring:message code="common.clear" /></a>
        </div>
    </form>
    <div class="erp-table-scroll" data-aws-table-region data-loading-label="Loading results...">
    <table class="erp-table min-w-[1100px]">
        <thead>
        <tr>
            <th class="px-3 py-2 text-left whitespace-nowrap" data-table-order="id"><spring:message code="admin.workspace.userId" /></th>
            <th class="px-3 py-2 text-left whitespace-nowrap" data-table-order="client"><spring:message code="voucher.print.clientNumber" /></th>
            <th class="px-3 py-2 text-left whitespace-nowrap" data-table-order="staff"><spring:message code="admin.workspace.staffNumber" /></th>
            <th class="px-3 py-2 text-left whitespace-nowrap" data-table-order="name"><spring:message code="admin.workspace.fullName" /></th>
            <th class="px-3 py-2 text-left whitespace-nowrap" data-table-order="email"><spring:message code="admin.workspace.email" /></th>
            <th class="px-3 py-2 text-left whitespace-nowrap" data-table-order="phone"><spring:message code="admin.workspace.phone" /></th>
            <th class="px-3 py-2 text-left whitespace-nowrap" data-table-order="roles" data-split-group="<spring:message code='admin.workspace.accessType' htmlEscape='true' />"><spring:message code="admin.workspace.roles" /></th>
            <th class="px-3 py-2 text-left whitespace-nowrap" data-table-order="membership" data-split-group="<spring:message code='admin.workspace.accessType' htmlEscape='true' />"><spring:message code="admin.workspace.accessType" /></th>
            <th class="px-3 py-2 text-left whitespace-nowrap" data-table-order="status" data-split-group="<spring:message code='admin.workspace.accessType' htmlEscape='true' />"><spring:message code="common.status" /></th>
            <th class="px-3 py-2 text-left whitespace-nowrap" data-table-actions-header><spring:message code="common.actions" /></th>
        </tr>
        </thead>
        <tbody>
        <c:choose>
            <c:when test="${empty users}">
                <tr>
                    <td colspan="10" class="px-4 py-5 text-sm text-slate-500">
                        <div class="resource-table-empty-message"><c:choose>
                            <c:when test="${not empty selectedUserQuery}">
                                No users matched the selected search for <span class="font-semibold text-slate-700"><c:out value="${selectedUserQuery}" /></span>. Adjust the search and try again.
                            </c:when>
                            <c:otherwise>
                                No users are available in the current slice.
                            </c:otherwise>
                        </c:choose></div>
                    </td>
                </tr>
            </c:when>
            <c:otherwise>
                <c:forEach items="${users}" var="user">
                    <tr>
                        <c:url value="/admin/users/${user.accountId}/edit" var="staffEditUrl"><c:if test="${not empty selectedStaffBranch}"><c:param name="branch" value="${selectedStaffBranch}" /></c:if></c:url>
                        <td class="px-3 py-2 align-top whitespace-nowrap font-medium text-slate-700"><c:choose><c:when test="${canEditUsers}"><a class="resource-table-id-link" href="<c:out value='${staffEditUrl}' />"><c:out value="${user.userIdLabel}" /></a></c:when><c:otherwise><c:out value="${user.userIdLabel}" /></c:otherwise></c:choose></td>
                        <td class="px-3 py-2 align-top whitespace-nowrap"><c:out value="${user.memberNumber}" /></td>
                        <td class="px-3 py-2 align-top whitespace-nowrap"><c:out value="${user.staffMemberNumber}" /></td>
                        <td class="px-3 py-2 align-top">
                            <div class="font-semibold text-slate-900"><c:out value="${user.fullName}" /></div>
                        </td>
                        <td class="px-3 py-2 align-top whitespace-nowrap"><c:out value="${user.email}" /></td>
                        <td class="px-3 py-2 align-top whitespace-nowrap"><c:out value="${user.phone}" /></td>
                        <td class="px-3 py-2 align-top whitespace-nowrap"><c:out value="${user.roleSummary}" /></td>
                        <td class="px-3 py-2 align-top whitespace-nowrap">
                            <span class="inline-flex rounded border px-2 py-1 text-xs font-semibold ${user.membershipLabel eq 'Staff' ? 'border-slate-200 bg-slate-50 text-slate-600' : 'border-cyan-200 bg-cyan-50 text-cyan-800'}">
                                <c:out value="${user.membershipLabel}" />
                            </span>
                        </td>
                        <td class="px-3 py-2 align-top whitespace-nowrap">
                            <span class="inline-flex rounded border px-2 py-1 text-xs font-semibold ${user.status eq 'INVITED' ? 'border-amber-200 bg-amber-50 text-amber-700' : user.status eq 'ACTIVE' ? 'border-emerald-200 bg-emerald-50 text-emerald-700' : 'border-slate-200 bg-slate-50 text-slate-600'}"><span data-resource-status="${user.status}"><c:out value="${user.displayStatus}" /></span>
                            </span>
                        </td>
                        <td class="px-3 py-2 align-top whitespace-nowrap">
                            <c:choose>
                                <c:when test="${canEditUsers}">
                                    <a href="<c:out value='${staffEditUrl}' />" class="app-btn btn-neutral"><spring:message code="common.edit" /></a>
                                    <c:if test="${user.canResendStaffInvitation}">
                                        <form action="<c:url value='/admin/users/${user.accountId}/resend-invite' />" method="post">
                                            <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}" />
                                            <input type="hidden" name="returnToList" value="true" />
                                            <button type="submit" class="app-btn btn-neutral"><spring:message code="admin.users.invite.resend" /></button>
                                        </form>
                                    </c:if>
                                </c:when>
                                <c:otherwise>
                                    <span class="app-btn btn-neutral pointer-events-none opacity-50">View Only</span>
                                </c:otherwise>
                            </c:choose>
                        </td>
                    </tr>
                </c:forEach>
            </c:otherwise>
        </c:choose>
        </tbody>
    </table>
    </div>
</section>

<div class="erp-toolbar" data-table-pagination-shell>
    <div class="text-sm text-slate-500">

    </div>
    <c:if test="${usersPage.totalPages > 1}">
        <div class="flex flex-wrap items-center justify-end gap-2" data-table-pagination data-table-for="admin-users-1" data-page="${usersPage.number}" data-page-size="${usersPage.size}" data-pages="${usersPage.totalPages}" data-total="${usersPage.totalElements}">
            <c:set var="userPrevPage" value="${usersPage.number - 1}" />
            <c:set var="userNextPage" value="${usersPage.number + 1}" />
            <c:choose>
                <c:when test="${usersPage.first}">
                    <span class="app-btn btn-neutral pointer-events-none opacity-50">Previous</span>
                </c:when>
                <c:otherwise>
                    <a href="/admin/users?page=${userPrevPage}${usersPaginationQuery}" class="app-btn btn-neutral" data-page-direction="previous">Previous</a>
                </c:otherwise>
            </c:choose>

            <span class="rounded border border-slate-200 bg-slate-50 px-3 py-2 text-sm font-medium text-slate-600">
                Page ${usersPage.number + 1} of ${usersPage.totalPages}
            </span>

            <c:choose>
                <c:when test="${usersPage.last}">
                    <span class="app-btn btn-neutral pointer-events-none opacity-50">Next</span>
                </c:when>
                <c:otherwise>
                    <a href="/admin/users?page=${userNextPage}${usersPaginationQuery}" class="app-btn btn-neutral" data-page-direction="next">Next</a>
                </c:otherwise>
            </c:choose>
        </div>
    </c:if>
</div>

<div class="app-modal-overlay hidden" data-user-modal="create-user">
    <div class="app-modal-panel" role="dialog" aria-modal="true" aria-labelledby="create-staff-title" tabindex="-1">
        <div class="app-modal-scroll">
            <div class="app-modal-header">
                <div>
                    <h2 id="create-staff-title" class="erp-panel-title"><spring:message code="admin.workspace.createStaff" /></h2>
                </div>
                <button type="button" class="app-modal-close" data-user-modal-close="create-user" aria-label="<spring:message code='common.closeModal'/>">
                    <svg xmlns="http://www.w3.org/2000/svg" class="h-5 w-5" viewBox="0 0 20 20" fill="currentColor" aria-hidden="true">
                        <path fill-rule="evenodd" d="M4.293 4.293a1 1 0 011.414 0L10 8.586l4.293-4.293a1 1 0 111.414 1.414L11.414 10l4.293 4.293a1 1 0 01-1.414 1.414L10 11.414l-4.293 4.293a1 1 0 01-1.414-1.414L8.586 10 4.293 5.707a1 1 0 010-1.414z" clip-rule="evenodd"/>
                    </svg>
                </button>
            </div>

            <form action="/admin/users" method="post" data-workspace-submit="recover" data-staff-registration
                  data-contact-check-url="<c:url value='/admin/users/contact-availability' />"
                  data-checking="<spring:message code='staffRegistration.checking' htmlEscape='true' />"
                  data-available="<spring:message code='staffRegistration.available' htmlEscape='true' />"
                  data-used="<spring:message code='staffRegistration.used' htmlEscape='true' />"
                  data-failed="<spring:message code='staffRegistration.failed' htmlEscape='true' />"
                  data-name-invalid="<spring:message code='staffRegistration.nameInvalid' htmlEscape='true' />"
                  data-email-invalid="<spring:message code='staffRegistration.emailInvalid' htmlEscape='true' />"
                  data-phone-invalid="<spring:message code='staffRegistration.phoneInvalid' htmlEscape='true' />"
                  class="app-modal-body admin-staff-create-form grid gap-4 md:grid-cols-2">
                <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}" data-staff-csrf />

                <label class="block text-xs font-semibold uppercase tracking-wide text-slate-500">
                    <spring:message code="staffRegistration.fullName" />
                    <input name="fullName" type="text" value="<c:out value='${staffRegistrationValues.fullName}' />" maxlength="120" required autocapitalize="characters" spellcheck="false" data-uppercase-input class="mt-1 w-full rounded border border-slate-300 px-3 py-2 text-sm uppercase text-slate-800" />
                </label>

                <label class="block text-xs font-semibold uppercase tracking-wide text-slate-500">
                    <spring:message code="admin.workspace.email" />
                    <input name="email" type="email" value="<c:out value='${staffRegistrationValues.email}' />" maxlength="160" required aria-describedby="staff-email-status" class="mt-1 w-full rounded border border-slate-300 px-3 py-2 text-sm text-slate-800" />
                    <span id="staff-email-status" role="status" aria-live="polite" aria-atomic="true" class="mt-1 block text-sm font-normal normal-case tracking-normal"></span>
                </label>

                <label class="block text-xs font-semibold uppercase tracking-wide text-slate-500">
                    <spring:message code="admin.workspace.phone" />
                    <input name="phone" type="tel" value="<c:out value='${staffRegistrationValues.phone}' />" inputmode="numeric" pattern="255[0-9]{9}" minlength="12" maxlength="12" required placeholder="255712345678" aria-describedby="staff-phone-status" class="mt-1 w-full rounded border border-slate-300 px-3 py-2 text-sm text-slate-800" />
                    <span id="staff-phone-status" role="status" aria-live="polite" aria-atomic="true" class="mt-1 block text-sm font-normal normal-case tracking-normal"></span>
                </label>
                <label class="block text-xs font-semibold uppercase tracking-wide text-slate-500">
                    <spring:message code="branches.branch" />
                    <select name="branch" class="fcms-control mt-1 w-full" required>
                        <c:forEach var="choice" items="${staffBranches}">
                            <option value="<c:out value='${choice}' />" ${(empty staffRegistrationValues.branch ? selectedStaffBranch : staffRegistrationValues.branch) eq choice ? 'selected' : ''}><c:out value="${choice}" /></option>
                        </c:forEach>
                    </select>
                </label>


                <fieldset class="md:col-span-2 m-0 min-w-0 border-0 p-0">
                    <legend class="text-sm font-semibold text-slate-700"><spring:message code="admin.workspace.staffRoles" /></legend>
                    <div class="mt-2 grid gap-2 sm:grid-cols-2">
                        <c:forEach items="${staffPositions}" var="position">
                            <label class="flex items-center gap-2 rounded border border-slate-200 bg-slate-50 px-3 py-2 text-sm font-medium text-slate-700">
                                <input type="checkbox"
                                       name="positions"
                                       value="${position}"
                                       <c:if test="${not empty staffRegistrationValues and staffRegistrationValues.positions.contains(position)}">checked</c:if>
                                       data-staff-role-checkbox="create-user"
                                       class="h-4 w-4 rounded border-slate-300 text-sacco-blue focus:ring-sacco-blue" />
                                <span>${position.displayName}</span>
                            </label>
                        </c:forEach>
                    </div>
                </fieldset>

                <div class="app-modal-actions md:col-span-2">
                    <button type="button" class="app-btn btn-neutral" data-user-modal-close="create-user"><spring:message code="common.cancel"/></button>
                    <button type="submit" class="app-btn btn-launch"><spring:message code="admin.workspace.createStaff" /></button>
                </div>
            </form>
        </div>
    </div>
</div>

<script>
    (() => {
        const body = document.body;

        document.querySelectorAll('[data-user-modal]').forEach((modal) => {
            modal.style.position = 'fixed';
            modal.style.inset = '0';
            modal.style.zIndex = '90';
            document.body.appendChild(modal);
        });

        function syncSuperAdminRoleGroup(groupKey) {
            const checkboxes = Array.from(document.querySelectorAll('[data-staff-role-checkbox="' + groupKey + '"]'));
            const superAdminCheckbox = checkboxes.find((checkbox) => checkbox.value === 'ADMIN');
            if (!superAdminCheckbox) {
                return;
            }
            checkboxes.forEach((checkbox) => {
                if (superAdminCheckbox.checked && checkbox !== superAdminCheckbox) {
                    checkbox.checked = false;
                }
                checkbox.disabled = Boolean(superAdminCheckbox.checked && checkbox !== superAdminCheckbox);
            });
        }

        const initializedRoleGroups = new Set();
        document.querySelectorAll('[data-staff-role-checkbox]').forEach((checkbox) => {
            const groupKey = checkbox.getAttribute('data-staff-role-checkbox');
            checkbox.addEventListener('change', () => syncSuperAdminRoleGroup(groupKey));
            if (!initializedRoleGroups.has(groupKey)) {
                initializedRoleGroups.add(groupKey);
                syncSuperAdminRoleGroup(groupKey);
            }
        });

        function closeAllUserModals() {
            const active = document.querySelector('[data-user-modal].is-open');
            const close = function () {
                document.querySelectorAll('[data-user-modal]').forEach((modal) => {
                    modal.classList.add('hidden');
                    modal.classList.remove('is-open');
                    modal.setAttribute('aria-hidden', 'true');
                });
                body.classList.remove('overflow-hidden');
            };
            if (active && !document.dispatchEvent(new CustomEvent('resource:before-close', {cancelable:true, detail:{modal:active, close}}))) return;
            close();
        }

        function openUserModal(key) {
            closeAllUserModals();
            const modal = document.querySelector('[data-user-modal="' + key + '"]');
            if (modal) {
                modal.classList.remove('hidden');
                modal.classList.add('is-open');
                modal.setAttribute('aria-hidden', 'false');
                body.classList.add('overflow-hidden');
            }
        }

        document.querySelectorAll('[data-user-modal-open]').forEach((button) => {
            button.addEventListener('click', () => openUserModal(button.getAttribute('data-user-modal-open')));
        });

        document.querySelectorAll('[data-user-modal-close]').forEach((button) => {
            button.addEventListener('click', closeAllUserModals);
        });
        <c:if test="${not empty staffRegistrationValues}">openUserModal('create-user');</c:if>
    })();
</script>

<%@ include file="../accounting/accounting-form-support.jspf" %>
<script src="<c:url value='/js/staff-registration.js' />" defer></script>
<%@ include file="../fragments/footer.jspf" %>
