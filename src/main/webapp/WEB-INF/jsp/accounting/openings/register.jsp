<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="appTime" uri="https://sacco.local/tags/time" %>
<%@ include file="../../fragments/header.jspf" %>
<%@ include file="../../fragments/sidebar.jspf" %>
<%@ include file="../../fragments/alerts.jspf" %>
<c:if test="${not empty baseline}">
    <p class="console-message" data-message-type="success" role="status">
        <spring:message code="openings.verifiedOn" arguments="${appTime:display(baseline.date)}" />
    </p>
</c:if>
<section class="erp-table-wrap" data-resource-table="opening-balances" data-table-workspace>
    <div class="app-table-titlebar">
        <h1 class="erp-panel-title"><spring:message code="openings.title" /></h1>
        <sec:authorize access="@access.has(principal,'ACCOUNTING_OPENING_BALANCES_CREATE')">
            <c:if test="${empty baseline or not baseline.archived}">
                <a class="app-btn btn-launch" href="<c:url value='/finance/opening-balances/new' />">
                    <spring:message code="${empty baseline?'openings.new':'openings.correct'}" />
                </a>
            </c:if>
        </sec:authorize>
    </div>
    <div class="erp-table-scroll"><table class="erp-table">
        <thead><tr>
            <th scope="col" data-table-order="date"><spring:message code="openings.date" /></th>
            <th scope="col" data-table-order="description"><spring:message code="common.description" /></th>
            <th scope="col" data-table-order="status"><spring:message code="common.status" /></th>
        </tr></thead>
        <tbody>
        <c:forEach items="${rows}" var="row">
            <tr><td><a class="resource-table-id-link" href="<c:url value='/finance/opening-balances/${row.id}' />"><c:out value="${appTime:display(row.date)}" /></a></td>
                <td><c:out value="${row.reference}" /></td>
                <td><spring:message code="openings.state.${row.state}" /></td></tr>
        </c:forEach>
        <c:if test="${empty rows}"><tr><td colspan="3"><div class="resource-table-empty-message"><spring:message code="openings.empty" /></div></td></tr></c:if>
        </tbody>
    </table></div>
    <div data-table-pagination data-page="${page}" data-table-for="opening-balances">
        <c:if test="${page>0}"><a data-page-direction="previous" href="<c:url value='/finance/opening-balances?page=${page-1}' />"><spring:message code="common.previous" /></a></c:if>
        <c:if test="${hasNext}"><a data-page-direction="next" href="<c:url value='/finance/opening-balances?page=${page+1}' />"><spring:message code="common.next" /></a></c:if>
    </div>
</section>
<sec:authorize access="@access.has(principal,'ACCOUNTING_OPENING_BALANCES_CONFIGURE')">
    <section class="erp-resource-section" aria-labelledby="opening-approval-heading">
        <h2 id="opening-approval-heading"><spring:message code="openings.approval" /></h2>
        <form method="post" action="<c:url value='/finance/opening-balances/approval' />">
            <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}" />
            <label for="opening-approval-mode"><spring:message code="openings.postingMode" /></label>
            <select id="opening-approval-mode" name="approvalRequired" class="aws-control">
                <option value="false" ${not approvalRequired ? 'selected' : ''}><spring:message code="openings.modeDirect" /></option>
                <option value="true" ${approvalRequired ? 'selected' : ''}><spring:message code="openings.modeReview" /></option>
            </select>
            <div class="accounting-actions accounting-form-actions">
                <button type="submit" class="app-btn btn-launch"><spring:message code="common.save" /></button>
            </div>
        </form>
    </section>
</sec:authorize>
<%@ include file="../../fragments/footer.jspf" %>
