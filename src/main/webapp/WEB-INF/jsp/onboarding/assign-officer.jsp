<%@ include file="head.jspf" %>
<c:url value="/finance/clients/onboarding/assign-officer" var="assignUrl"/>
<c:url value="/finance/clients/onboarding" var="clientsUrl"/>
<form method="post" action="${assignUrl}" class="accounting-form" data-workspace-submit="recover" data-assign-officer data-officers-url="${assignUrl}/officers/">
    <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}"/>
    <input type="hidden" name="requestKey" value="${requestKey}"/>
    <h1><spring:message code="officer.batch.assign"/></h1>
    <c:if test="${not empty assignmentError}"><p class="coa-error" role="alert"><spring:message code="${assignmentError}"/></p></c:if>
    <section class="erp-table-wrap" data-resource-table="officer-assignment-clients" data-table-selection="none">
        <h2><spring:message code="officer.batch.clients"/> (${clients.size()})</h2>
        <div class="erp-table-scroll"><table data-table-sort-mode="none" data-table-sort-reason="recorded-roster" class="erp-table">
            <thead><tr><th scope="col"><spring:message code="kyc.field.number"/></th><th scope="col"><spring:message code="kyc.field.name"/></th>
                <th scope="col"><spring:message code="officer.primary"/></th><th scope="col"><spring:message code="officer.batch.activeLoans"/></th></tr></thead>
            <tbody><c:forEach items="${clients}" var="client"><tr>
                <td><input type="hidden" name="clientId" value="${client.id}"/><input type="hidden" name="revision" value="${client.revision}"/>
                    <a class="resource-table-id-link" href="${clientsUrl}/${client.id}"><c:out value="${client.number}"/></a></td>
                <td><c:out value="${client.name}"/></td><td><c:choose><c:when test="${empty client.officerName}"><spring:message code="officer.unassigned"/></c:when>
                    <c:otherwise><c:out value="${client.officerName}"/></c:otherwise></c:choose></td><td>${client.activeLoans}</td>
            </tr></c:forEach></tbody>
        </table></div>
    </section>
    <div class="loan-form-grid">
        <label><spring:message code="profile.role"/>
            <select class="aws-control" name="role" required><option value=""><spring:message code="recording.choose"/></option>
                <c:forEach items="${officerRoles}" var="role"><option value="${role}" ${selectedRole==role.name()?'selected':''}><spring:message code="userGroup.${role}"/></option></c:forEach>
            </select>
        </label>
        <label data-loan-choice data-lazy-choice data-choice-url="${assignUrl}/officers/<c:out value='${selectedRole}'/>">
            <spring:message code="kyc.field.officer"/>
            <select class="aws-control" name="officerId" required data-choice-select data-searchable="true" ${empty selectedRole?'disabled':''}>
                <option value=""><spring:message code="credit.chooseOfficer"/></option>
                <c:if test="${not empty selectedOfficer}"><option value="${selectedOfficer.id}" selected><c:out value="${selectedOfficer.label}"/></option></c:if>
            </select>
            <%@ include file="../accounting/loans/choice-search.jspf" %>
        </label>
    </div>
    <p><spring:message code="officer.batch.effect"/></p>
    <div class="accounting-actions accounting-form-actions">
        <a class="app-btn btn-neutral" href="${clientsUrl}"><spring:message code="common.cancel"/></a>
        <button class="app-btn btn-launch" type="submit"><spring:message code="officer.batch.assign"/></button>
    </div>
</form>
<script src="<c:url value='/js/loan-recording.js'/>" defer></script>
<script src="<c:url value='/js/client-officer-assignment.js'/>" defer></script>
<%@ include file="../fragments/footer.jspf" %>
