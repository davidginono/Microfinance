<%@ include file="head.jspf" %>
<c:url value="/finance/clients/onboarding" var="registerUrl"/>
<sec:authorize access="@access.has(principal,'CLIENT_ONBOARDING_ASSIGN')" var="canAssignOfficer"/>
<section class="erp-table-wrap" data-resource-table="client-onboarding" data-table-workspace data-group-register data-group-open-on-row data-table-selection="${canAssignOfficer?'multi':'single'}">
    <h2><spring:message code="kyc.title"/></h2>
    <div class="accounting-actions" data-table-toolbar-for="client-onboarding">
        <button type="button" class="app-btn btn-neutral" data-table-command data-group-command="view" disabled><spring:message code="group.open"/></button>
        <c:if test="${canAssignOfficer}"><button type="button" class="app-btn btn-neutral" data-table-command data-group-command="assign" data-target="${registerUrl}/assign-officer" disabled><spring:message code="officer.batch.assign"/></button></c:if>
        <span class="sr-only" data-group-selection-status aria-live="polite"></span>
        <sec:authorize access="@access.has(principal,'CLIENT_ONBOARDING_CREATE')"><a class="app-btn btn-launch" href="${registerUrl}/new"><spring:message code="kyc.create"/></a></sec:authorize>
    </div>
    <form method="get" action="${registerUrl}" data-table-filter-for="client-onboarding">
        <label>
            <span><spring:message code="common.search"/></span>
            <input class="aws-control" type="search" id="kycSearch" name="search" placeholder="<spring:message code='common.search' htmlEscape='true'/>" value="<c:out value='${search}'/>" maxlength="100"/>
        </label>
        <label>
            <span><spring:message code="kyc.field.state"/></span>
            <select class="aws-control" name="status"><option value=""><spring:message code="kyc.allStates"/></option><c:forEach items="${['ACTIVE','INACTIVE','EXIT_REQUESTED','CLOSED']}" var="s"><option value="${s}" ${status==s?'selected':''}><spring:message code="kyc.clientStatus.${s}"/></option></c:forEach></select>
        </label>
        <label data-loan-choice data-lazy-choice data-choice-url="${registerUrl}/group-filter-choices">
            <span><spring:message code="simpleGroup.group"/></span>
            <select class="aws-control" name="groupId" data-choice-select data-searchable="true">
                <option value=""><spring:message code="kyc.allGroups"/></option>
                <c:if test="${not empty selectedGroup}">
                    <option value="${selectedGroup.id}" selected><c:out value="${selectedGroup.label}"/></option>
                </c:if>
            </select>
            <%@ include file="../accounting/loans/choice-search.jspf" %>
        </label>
        <input type="hidden" name="sort" value="<c:out value='${sort}'/>"/>
        <button class="app-btn btn-neutral" type="submit"><spring:message code="common.search"/></button>
    </form>
    <div class="erp-table-scroll"><table class="erp-table"><thead><tr>
        <th scope="col" data-table-selection-header><span class="sr-only"><spring:message code="voucher.select"/></span></th>
        <c:forEach items="${['number','name','officer','state','group']}" var="field"><th scope="col" data-table-sort-asc="${field}_asc" data-table-sort-desc="${field}_desc"><spring:message code="kyc.field.${field}"/></th></c:forEach>
    </tr></thead><tbody>
        <c:forEach items="${records.rows}" var="row"><tr data-group-row="${row.id}" data-target="${registerUrl}/${row.id}" data-assignable="${row.status=='ACTIVE'}">
            <td><input type="checkbox" aria-label="<spring:message code='voucher.select'/> <c:out value='${row.number}'/>"/></td>
            <td data-group-identity><a class="resource-table-id-link" href="${registerUrl}/${row.id}"><c:out value="${row.number}"/></a></td><td><c:out value="${row.name}"/></td>
            <td><c:choose><c:when test="${empty row.officer}"><spring:message code="officer.unassigned"/></c:when><c:otherwise><c:out value="${row.officer}"/></c:otherwise></c:choose></td>
            <td><span data-resource-status="${row.status}"><spring:message code="kyc.clientStatus.${row.status}"/></span></td>
            <td><c:choose><c:when test="${empty row.groupNames}"><spring:message code="kyc.group.none"/></c:when><c:otherwise><c:out value="${row.groupNames}"/></c:otherwise></c:choose></td>
        </tr></c:forEach>
        <c:if test="${empty records.rows}"><tr><td colspan="6"><div class="resource-table-empty-message"><spring:message code="${empty search and empty status and empty selectedGroup?'kyc.empty':'credit.noMatches'}"/></div></td></tr></c:if>
    </tbody></table></div>
    <div data-table-pagination data-page="${records.page}" data-table-for="client-onboarding">
        <c:if test="${records.page>0}"><c:url value="/finance/clients/onboarding" var="previous"><c:param name="page" value="${records.page-1}"/><c:param name="search" value="${search}"/><c:param name="status" value="${status}"/><c:param name="sort" value="${sort}"/><c:if test="${not empty selectedGroup}"><c:param name="groupId" value="${selectedGroup.id}"/></c:if></c:url><a data-page-direction="previous" href="${previous}"><spring:message code="common.previous"/></a></c:if>
        <c:if test="${records.hasNext}"><c:url value="/finance/clients/onboarding" var="next"><c:param name="page" value="${records.page+1}"/><c:param name="search" value="${search}"/><c:param name="status" value="${status}"/><c:param name="sort" value="${sort}"/><c:if test="${not empty selectedGroup}"><c:param name="groupId" value="${selectedGroup.id}"/></c:if></c:url><a data-page-direction="next" href="${next}"><spring:message code="common.next"/></a></c:if>
    </div>
</section>
<script src="<c:url value='/js/loan-recording.js'/>" defer></script>
<script src="<c:url value='/js/group-lending.js'/>" defer></script>
<%@ include file="../fragments/footer.jspf" %>
