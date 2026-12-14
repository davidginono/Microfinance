<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ taglib prefix="spring" uri="http://www.springframework.org/tags" %>
<%@ taglib prefix="sec" uri="http://www.springframework.org/security/tags" %>
<%@ taglib prefix="appTime" uri="https://sacco.local/tags/time" %>
<%@ include file="../fragments/header.jspf" %>
<%@ include file="../fragments/sidebar.jspf" %>
<link rel="stylesheet" href="<c:url value='/css/accounting-ledger.css'/>"/>
<spring:htmlEscape defaultHtmlEscape="true"/>
<c:url var="recoveryUrl" value="/admin/institution-recovery"/>
<div class="accounting-workspace">
    <nav class="erp-page-path" aria-label="<spring:message code='common.breadcrumb'/>"><span aria-current="page"><spring:message code="institutionRecovery.title"/></span></nav>
    <%@ include file="../fragments/alerts.jspf" %>
    <c:if test="${not empty recoveryError}"><p class="console-message" data-message-type="error" role="alert"><spring:message code="${recoveryError}"/></p></c:if>
    <section class="erp-table-wrap" data-resource-table="institution-recovery" data-table-workspace>
        <h2 data-workspace-title><spring:message code="institutionRecovery.title"/></h2>
        <form method="get" action="${recoveryUrl}" data-table-filter-for="institution-recovery">
            <label><spring:message code="common.search"/> <input class="aws-control" type="search" name="search" maxlength="100" value="<c:out value='${search}'/>"/></label>
            <label><spring:message code="institutionRecovery.institution"/>
                <select class="aws-control" name="institution">
                    <option value=""><spring:message code="institutionRecovery.choose"/></option>
                    <c:if test="${not empty history.institution}"><option value="<c:out value='${history.institution.id}'/>" selected><c:out value="${history.institution.name}"/></option></c:if>
                    <c:forEach items="${history.institutions}" var="item"><c:if test="${item.id!=history.institution.id}"><option value="<c:out value='${item.id}'/>"><c:out value="${item.name}"/></option></c:if></c:forEach>
                </select>
            </label>
            <button class="app-btn btn-neutral" type="submit"><spring:message code="institutionRecovery.show"/></button>
        </form>
        <c:if test="${recoveryEnabled and not empty history.institution}">
            <sec:authorize access="@access.has(principal,'INSTITUTION_RECOVERY_BACKUP')">
                <form method="post" action="${recoveryUrl}" data-table-toolbar-for="institution-recovery">
                    <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}"/>
                    <input type="hidden" name="requestKey" value="${requestKey}"/>
                    <input type="hidden" name="institution" value="<c:out value='${history.institution.id}'/>"/>
                    <button type="submit" class="app-btn btn-launch" name="kind" value="BACKUP"><spring:message code="institutionRecovery.backup"/></button>
                </form>
            </sec:authorize>
        </c:if>
        <div class="erp-table-scroll">
            <table data-table-sort-mode="none" data-table-sort-reason="evidence-history" class="erp-table">
                <thead><tr>
                    <th scope="col"><spring:message code="institutionRecovery.operation"/></th>
                    <th scope="col"><spring:message code="kyc.field.state"/></th>
                    <th scope="col"><spring:message code="institutionRecovery.requester"/></th>
                    <th scope="col"><spring:message code="institutionRecovery.requested"/></th>
                    <th scope="col"><spring:message code="institutionRecovery.started"/></th>
                    <th scope="col"><spring:message code="institutionRecovery.finished"/></th>
                    <th scope="col"><spring:message code="institutionRecovery.source"/></th>
                    <th scope="col"><spring:message code="institutionRecovery.result"/></th>
                </tr></thead>
                <tbody>
                <c:forEach items="${history.rows}" var="operation">
                    <tr><td><spring:message code="institutionRecovery.kind.${operation.kind}"/> · <c:out value="${operation.id}"/></td>
                        <td><spring:message code="institutionRecovery.state.${operation.stage}"/></td>
                        <td><c:out value="${operation.actor}"/></td>
                        <td><c:out value="${appTime:display(operation.requested)}"/></td>
                        <td><c:out value="${appTime:display(operation.started)}"/></td>
                        <td><c:out value="${appTime:display(operation.finished)}"/></td>
                        <td><c:out value="${operation.source}"/></td>
                        <td><c:if test="${not empty operation.result}"><spring:message code="institutionRecovery.result.${operation.result}"/></c:if>
                            <c:if test="${not empty operation.recoveryReference}"><br/><c:out value="${operation.recoveryReference}"/></c:if></td>
                    </tr>
                </c:forEach>
                <c:if test="${empty history.rows}"><tr><td colspan="8"><spring:message code="institutionRecovery.empty"/></td></tr></c:if>
                </tbody>
            </table>
        </div>
        <div class="erp-table-footer">
            <c:if test="${page>0}"><c:url var="previous" value="${recoveryUrl}"><c:param name="institution" value="${history.institution.id}"/><c:param name="search" value="${search}"/><c:param name="page" value="${page-1}"/></c:url><a href="${previous}"><spring:message code="common.previous"/></a></c:if>
            <c:if test="${history.next}"><c:url var="next" value="${recoveryUrl}"><c:param name="institution" value="${history.institution.id}"/><c:param name="search" value="${search}"/><c:param name="page" value="${page+1}"/></c:url><a href="${next}"><spring:message code="common.next"/></a></c:if>
        </div>
    </section>
    <c:if test="${not recoveryEnabled}"><p role="status"><spring:message code="institutionRecovery.error.disabled"/></p></c:if>
    <c:if test="${recoveryEnabled and not empty history.institution}">
        <sec:authorize access="@access.has(principal,'INSTITUTION_RECOVERY_RESTORE')">
            <details class="erp-resource-section" ${not empty source?'open':''}>
                <summary><spring:message code="institutionRecovery.restore"/></summary>
                <form method="post" action="${recoveryUrl}">
                    <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}"/>
                    <input type="hidden" name="requestKey" value="${requestKey}"/>
                    <input type="hidden" name="institution" value="<c:out value='${history.institution.id}'/>"/>
                    <div class="erp-form-field"><label for="recovery-source"><spring:message code="institutionRecovery.source"/></label>
                        <select class="aws-control" id="recovery-source" name="source" required>
                        <option value=""><spring:message code="institutionRecovery.chooseBackup"/></option>
                        <c:forEach items="${history.rows}" var="operation"><c:if test="${operation.kind=='BACKUP' and operation.state=='SUCCEEDED'}"><option value="${operation.id}" ${source==operation.id?'selected':''}><c:out value="${operation.id}"/> · <c:out value="${appTime:display(operation.finished)}"/></option></c:if></c:forEach>
                        </select>
                    </div>
                    <div class="erp-form-field"><label for="recovery-reason"><spring:message code="clientExit.reason"/></label><input class="aws-control" id="recovery-reason" name="reason" maxlength="500" value="<c:out value='${reason}'/>" required/></div>
                    <button type="submit" class="app-btn btn-neutral" name="kind" value="RESTORE"><spring:message code="institutionRecovery.restore"/></button>
                </form>
            </details>
        </sec:authorize>
    </c:if>
</div>
<%@ include file="../fragments/footer.jspf" %>
