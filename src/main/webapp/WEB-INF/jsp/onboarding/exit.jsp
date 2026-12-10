<%@ include file="head.jspf" %>
<div class="accounting-workspace" data-resource-details-page>
    <c:url var="clientUrl" value="/finance/clients/onboarding/${client.id}"/>
    <c:url var="exitUrl" value="/finance/clients/onboarding/${client.id}/exit"/>
    <nav class="erp-page-path" aria-label="<spring:message code='common.breadcrumb'/>">
        <a href="${clientUrl}"><spring:message code="kyc.details"/></a><span aria-hidden="true">&#8250;</span>
        <span aria-current="page"><spring:message code="clientExit.title"/></span>
    </nav>
    <%@ include file="../fragments/alerts.jspf" %>
    <h1 class="erp-page-title"><spring:message code="clientExit.title"/></h1>
    <section class="erp-resource-section">
        <dl class="erp-detail-facts">
            <div><dt><spring:message code="kyc.field.state"/></dt><dd><spring:message code="clientExit.state.${exit.state}"/></dd></div>
            <div><dt><spring:message code="clientExit.client"/></dt><dd><c:out value="${client.number}"/> · <c:out value="${client.name}"/></dd></div>
        </dl>
        <h2><spring:message code="clientExit.blockers"/></h2>
        <c:choose>
            <c:when test="${empty exit.blockers}"><p><spring:message code="clientExit.clear"/></p></c:when>
            <c:otherwise><ul><c:forEach items="${exit.blockers}" var="blocker">
                <li><spring:message code="clientExit.blocker.${blocker.kind}"/>
                    <c:choose><c:when test="${not empty blocker.loan}">
                        <sec:authorize access="@access.has(principal,'LOAN_RECORDING_VIEW')">
                            <a class="resource-table-id-link" href="<c:url value='/finance/loan-records/${blocker.loan}'/>"><spring:message code="clientExit.openLoan"/></a>
                        </sec:authorize>
                    </c:when><c:otherwise> · <c:out value="${blocker.count}"/></c:otherwise></c:choose>
                </li>
            </c:forEach></ul></c:otherwise>
        </c:choose>
    </section>
    <c:if test="${exit.state!='CLOSED'}">
        <sec:authorize access="@access.hasAny(principal,'CLIENT_EXIT_REQUEST','CLIENT_EXIT_CONFIRM')">
            <form method="post" action="${exitUrl}" class="erp-resource-section">
                <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}"/>
                <input type="hidden" name="requestKey" value="${requestKey}"/>
                <input type="hidden" name="expected" value="${exit.eventId}"/>
                <c:if test="${not empty exitError}"><p class="console-message" data-message-type="error" role="alert"><spring:message code="${exitError}"/></p></c:if>
                <div class="erp-form-field"><label for="exit-reason"><spring:message code="clientExit.reason"/></label><textarea class="aws-control" id="exit-reason" name="reason" maxlength="500" required><c:out value="${reason}"/></textarea></div>
                <div class="erp-form-field"><label for="exit-evidence"><spring:message code="clientExit.evidence"/></label><input class="aws-control" id="exit-evidence" name="evidence" maxlength="500" value="<c:out value='${evidence}'/>"/></div>
                <div class="erp-form-actions">
                    <sec:authorize access="@access.has(principal,'CLIENT_EXIT_REQUEST')">
                        <c:choose><c:when test="${exit.state=='EXIT_REQUESTED'}"><button class="app-btn btn-neutral" name="action" value="CANCEL"><spring:message code="clientExit.action.CANCEL"/></button></c:when>
                            <c:otherwise><button class="app-btn btn-primary" name="action" value="REQUEST"><spring:message code="clientExit.action.REQUEST"/></button></c:otherwise></c:choose>
                    </sec:authorize>
                    <sec:authorize access="@access.has(principal,'CLIENT_EXIT_CONFIRM')">
                        <c:if test="${exit.state=='EXIT_REQUESTED'}"><button class="app-btn btn-primary" name="action" value="CONFIRM" ${empty exit.blockers ? '' : 'disabled'}><spring:message code="clientExit.action.CONFIRM"/></button></c:if>
                    </sec:authorize>
                </div>
            </form>
        </sec:authorize>
    </c:if>
    <section class="erp-resource-section">
        <h2><spring:message code="kyc.history"/></h2>
        <c:forEach items="${exit.history}" var="event">
            <p><spring:message code="clientExit.action.${event.action}"/> · <c:out value="${appTime:display(event.date)}"/>
                <c:if test="${not empty event.actor}"> · <c:out value="${event.actor}"/></c:if>
                · <c:choose><c:when test="${event.action=='RETURN_TO_EXIT'}"><spring:message code="clientExit.restored"/></c:when><c:otherwise><c:out value="${event.reason}"/></c:otherwise></c:choose>
                <c:if test="${event.action!='RETURN_TO_EXIT' and not empty event.evidence}"> · <c:out value="${event.evidence}"/></c:if></p>
        </c:forEach>
        <c:if test="${page>0}"><a href="?page=${page-1}"><spring:message code="common.previous"/></a></c:if>
        <c:if test="${exit.hasNext}"><a href="?page=${page+1}"><spring:message code="common.next"/></a></c:if>
    </section>
</div>
<%@ include file="../fragments/footer.jspf" %>
