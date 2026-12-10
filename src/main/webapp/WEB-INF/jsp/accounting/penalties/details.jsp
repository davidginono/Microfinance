<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="appTime" uri="https://sacco.local/tags/time" %>
<%@ include file="../loans/support.jspf" %>
<c:set var="base" value="/finance/overdue-penalties" />
<c:set var="loan" value="${item.loan}" /><c:set var="review" value="${item.request}" />
<c:set var="base" value="${base}/${loan.id}" />
<div class="accounting-workspace" data-resource-details-page="hub">
    <c:if test="${not empty notice}"><div role="status" class="console-message"><spring:message code="${notice}" /></div></c:if>
    <c:if test="${not empty problem}"><div role="alert" class="erp-field-error"><spring:message code="${problem}" /></div></c:if>
    <section class="erp-panel"><div class="erp-panel-body">
        <h1 class="erp-panel-title"><c:out value="${loan.number}" /> · <c:out value="${loan.client}" /></h1>
        <dl class="erp-detail-facts">
            <div><dt><spring:message code="penalty.posted" /> (TZS)</dt><dd><fmt:formatNumber value="${loan.posted}" minFractionDigits="2" /></dd></div>
            <div><dt><spring:message code="penalty.paid" /> (TZS)</dt><dd><fmt:formatNumber value="${loan.paid}" minFractionDigits="2" /></dd></div>
            <div><dt><spring:message code="penalty.due" /> (TZS)</dt><dd><fmt:formatNumber value="${loan.outstanding()}" minFractionDigits="2" /></dd></div>
            <c:if test="${not empty loan.stopped}"><div><dt><spring:message code="penalty.stoppedOn" /></dt><dd>${appTime:display(loan.stopped)}</dd></div></c:if>
        </dl>
<sec:authorize access="@access.has(principal,'LOAN_DOCUMENTS_VIEW') and @access.has(principal,'LOAN_RECORDING_VIEW')"><c:set var="penaltyLoanId" value="${loan.id}" /></sec:authorize>
        <%@ include file="../../fragments/penalty-terms.jspf" %>
    </div></section>
    <c:if test="${not empty review}">
        <section class="erp-panel"><div class="erp-panel-body">
            <h2 class="erp-panel-title"><spring:message code="penalty.event.${review.operation}" /><c:if test="${review.state ne review.operation.name()}"> · <spring:message code="penalty.event.${review.state}" /></c:if></h2>
            <p><c:out value="${review.name}" /> · ${appTime:display(review.created)}</p><p class="break-words"><c:out value="${review.reason}" /></p>
            <ol><c:forEach items="${review.steps}" var="step" varStatus="i"><li>${i.count}. <spring:message code="userGroup.${step.group}" /> (${step.count})</li></c:forEach></ol>
            <c:if test="${loan.pending eq review.id}"><p><spring:message code="penalty.nextGroup" /> <strong><spring:message code="userGroup.${review.current().group}" /></strong></p></c:if>
        </div></section>
    </c:if>
    <c:choose><c:when test="${not empty item.preview.lines}">
        <section class="erp-table-wrap" data-resource-table="penalty-preview" data-aws-table-region>
            <div class="app-table-titlebar"><h2 class="erp-panel-title"><spring:message code="penalty.calculation" /> · ${appTime:display(item.preview.through)} · TZS <fmt:formatNumber value="${item.preview.total()}" minFractionDigits="2" /></h2></div>
            <div class="erp-table-scroll"><table class="erp-table" data-table-sort-mode="none" data-table-sort-reason="repayment-order"><thead><tr><th><spring:message code="penalty.date" /></th><th><spring:message code="penalty.instalment" /></th><th><spring:message code="penalty.base" /> (TZS)</th><th><spring:message code="penalty.amount" /> (TZS)</th></tr></thead>
                <tbody><c:forEach items="${item.preview.lines}" var="line"><tr><td>${appTime:display(line.date)}</td><td>${line.number eq 0 ? '—' : line.number}</td>
                    <td class="voucher-numeric"><fmt:formatNumber value="${line.base}" minFractionDigits="2" /></td>
                    <td class="voucher-numeric"><fmt:formatNumber value="${line.amount}" minFractionDigits="2" /></td></tr></c:forEach></tbody>
            </table></div>
        </section>
    </c:when><c:when test="${empty review and empty loan.stopped}"><p role="status"><spring:message code="penalty.nothing" /></p></c:when></c:choose>
    <c:if test="${loan.active()}">
        <c:forEach items="${['POST','STOP','RESUME','VERIFY','REJECT','REVERSE']}" var="action">
            <c:set var="allowed" value="${(action eq 'POST' and empty review and empty loan.stopped and not empty item.preview.lines) or
                (action eq 'STOP' and empty loan.stopped) or (action eq 'RESUME' and not empty loan.stopped and empty review) or
                ((action eq 'VERIFY' or action eq 'REJECT') and item.reviewer) or (action eq 'REVERSE' and item.reversible)}" />
            <c:if test="${allowed}">
                <c:set var="claim" value="${action eq 'POST' ? 'CREATE' : (action eq 'VERIFY' or action eq 'REJECT') ? (review.operation eq 'POST' ? 'VERIFY' : 'RESUME_VERIFY') : action}" />
                <sec:authorize access="@access.has(principal,'LOAN_PENALTIES_${claim}')">
                    <details class="erp-panel" ${attempt eq action ? 'open' : ''}>
                        <summary class="erp-panel-title erp-panel-body"><spring:message code="penalty.action.${action}" /></summary>
                        <form class="erp-panel-body" action="<c:url value='${base}/${action}' />" method="post" data-workspace-submit="recover">
                            <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}" />
                            <input type="hidden" name="key" value="${token}" />
                            <input type="hidden" name="fingerprint" value="${item.fingerprint}" />
                            <c:if test="${action eq 'VERIFY' or action eq 'REJECT' or action eq 'REVERSE'}"><input type="hidden" name="requestId" value="${review.id}" /></c:if>
                            <div class="loan-form-grid">
                                <label><spring:message code="${action eq 'VERIFY' ? 'penalty.comment' : 'penalty.reason'}" /><input class="aws-control" name="reason" value="<c:out value='${attempt eq action ? entry.reason : ""}' />" maxlength="500" ${action eq 'VERIFY' ? '' : 'required'} /></label>
                                <c:if test="${action eq 'STOP'}"><label><spring:message code="penalty.evidence" /><input class="aws-control" name="evidence" maxlength="500" value="<c:out value='${attempt eq action ? entry.evidence : ""}' />" /></label></c:if>
                            </div>
                            <c:if test="${action eq 'POST' or (action eq 'VERIFY' and review.operation eq 'POST')}">
                                <label class="flex gap-2 items-center mt-3"><input class="admin-cloud-checkbox" type="checkbox" name="checked" value="true" required /><spring:message code="penalty.cause" /></label>
                            </c:if>
                            <p class="mt-2"><spring:message code="penalty.effect.${action eq 'VERIFY' and review.last() ? review.operation eq 'POST' ? 'POSTED' : 'RESUMED' : action}" /></p>
                            <div class="accounting-actions mt-3"><button class="app-btn btn-launch" type="submit"><spring:message code="penalty.action.${action}" /></button></div>
                        </form>
                    </details>
                </sec:authorize>
            </c:if>
        </c:forEach>
    </c:if>
    <section class="erp-table-wrap" data-resource-table="penalty-events" data-aws-table-region>
        <div class="app-table-titlebar"><h2 class="erp-panel-title"><spring:message code="penalty.history" /></h2></div>
        <div class="erp-table-scroll"><table class="erp-table" data-table-sort-mode="none" data-table-sort-reason="evidence-history"><thead><tr><th><spring:message code="penalty.recorded" /></th><th><spring:message code="penalty.state" /></th><th><spring:message code="penalty.staff" /></th><th><spring:message code="penalty.reason" /></th><th><spring:message code="penalty.evidence" /></th><th><spring:message code="penalty.amount" /> (TZS)</th></tr></thead>
            <tbody><c:forEach items="${item.history.rows}" var="event"><tr><td>${appTime:display(event.at)}</td>
                <td><c:choose><c:when test="${empty event.request}"><spring:message code="penalty.event.${event.kind}" /></c:when>
                <c:otherwise><a class="resource-table-id-link" href="<c:url value='${base}?requestId=${event.request}' />"><spring:message code="penalty.event.${event.kind}" /></a></c:otherwise></c:choose></td>
                <td><c:out value="${event.actor}" /></td><td><c:out value="${event.reason}" /></td><td><c:out value="${event.evidence}" /></td>
                <td class="voucher-numeric"><fmt:formatNumber value="${event.amount}" minFractionDigits="2" /></td>
            </tr></c:forEach><c:if test="${empty item.history.rows}"><tr><td colspan="6"><spring:message code="voucher.noMatches" /></td></tr></c:if></tbody>
        </table></div>
        <c:set var="records" value="${item.history}" /><%@ include file="pagination.jspf" %>
    </section>
</div>
<%@ include file="../../fragments/footer.jspf" %>
