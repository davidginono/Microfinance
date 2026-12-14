<%@ include file="head.jspf" %>
<c:url value="/finance/clients/onboarding" var="registerUrl"/>
<sec:authorize access="@access.has(principal,'CLIENT_ONBOARDING_ASSIGN')" var="canAssignOfficer"/>
<section class="erp-table-wrap" data-resource-table="client-onboarding" data-table-workspace data-table-fragment ${pending ? 'data-table-await-load' : ''} data-group-register data-group-open-on-row data-table-selection="${canAssignOfficer?'multi':'single'}">
    <h2><spring:message code="kyc.title"/></h2>
    <div class="accounting-actions" data-table-toolbar-for="client-onboarding">
        <button type="button" class="app-btn btn-neutral" data-table-command data-group-command="view" disabled><spring:message code="group.open"/></button>
        <c:if test="${canAssignOfficer}"><button type="button" class="app-btn btn-neutral" data-table-command data-group-command="assign" data-target="${registerUrl}/assign-officer" disabled><spring:message code="officer.batch.assign"/></button></c:if>
        <span class="sr-only" data-group-selection-status aria-live="polite"></span>
        <sec:authorize access="@access.has(principal,'CLIENT_ONBOARDING_VIEW') and @access.has(principal,'CLIENT_ONBOARDING_CREATE') and @access.has(principal,'CLIENT_ONBOARDING_IMPORT')"><a class="app-btn btn-neutral" href="${registerUrl}/import"><spring:message code="clientImport.title"/></a></sec:authorize>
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
    <%@ include file="register-table.jspf" %>
</section>
<script src="<c:url value='/js/loan-recording.js'/>" defer></script>
<script src="<c:url value='/js/group-lending.js'/>" defer></script>
<%@ include file="../fragments/footer.jspf" %>
