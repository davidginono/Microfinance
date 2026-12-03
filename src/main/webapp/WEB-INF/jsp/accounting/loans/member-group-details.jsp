<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="loanui" tagdir="/WEB-INF/tags" %>
<%@ include file="support.jspf" %>
<c:url var="groupUrl" value="/finance/member-group-loans/${memberGroup.id}" />
<nav class="erp-page-path"><a href="<c:url value='/finance/loan-records'/>"><spring:message code="recording.loanDetails"/></a><span>›</span><span aria-current="page"><c:out value="${memberGroup.groupName}"/></span></nav>
<div class="erp-page-header"><h1 class="erp-page-title"><spring:message code="memberGroup.separate"/></h1></div>
<c:if test="${not empty groupError}"><div class="console-message" data-message-type="error" role="alert"><spring:message code="${groupError}"/></div></c:if>
<section class="erp-resource-section">
    <h2><spring:message code="resource.details.summary"/></h2>
    <dl class="erp-detail-facts">
        <div><dt><spring:message code="simpleGroup.group"/></dt><dd><c:out value="${memberGroup.groupName}"/></dd></div>
        <div><dt><spring:message code="memberGroup.reference"/></dt><dd data-copyable>GL-<c:out value="${memberGroup.id}"/></dd></div>
        <div><dt><spring:message code="memberGroup.total"/></dt><dd><c:out value="${memberGroup.principal}"/> TZS</dd></div>
        <div><dt><spring:message code="voucher.status"/></dt><dd><loanui:loanStatus status="${memberStatus}" /></dd></div>
        <c:if test="${not empty memberGroup.batchId}">
            <div><dt><spring:message code="memberGroup.fundingReference"/></dt><dd data-copyable>BD-<c:out value="${memberGroup.batchId}"/></dd></div>
            <div><dt><spring:message code="memberGroup.arrears"/></dt><dd><c:out value="${groupArrears}"/> TZS</dd></div>
            <div><dt><spring:message code="memberGroup.overdue"/></dt><dd><c:out value="${overdueMembers}"/> / <c:out value="${memberLoans.size()}"/></dd></div>
        </c:if>
    </dl>
</section>
<section class="erp-table-wrap" data-resource-table="group-member-loans">
    <h2><spring:message code="memberGroup.memberLoans"/></h2>
    <div class="erp-table-scroll"><table class="erp-table" data-table-sort-mode="local">
        <thead><tr>
            <th scope="col"><spring:message code="simpleGroup.loanId"/></th>
            <th scope="col"><spring:message code="recording.client"/></th>
            <th scope="col"><spring:message code="memberGroup.amount"/></th>
            <th scope="col"><spring:message code="repayment.scheduledPayment"/> (TZS)</th>
            <th scope="col"><spring:message code="memberGroup.outstanding"/> (TZS)</th>
            <th scope="col"><spring:message code="memberGroup.arrears"/> (TZS)</th>
            <th scope="col"><spring:message code="voucher.status"/></th>
        </tr></thead>
        <tbody><c:forEach items="${memberLoans}" var="member"><tr>
            <td><a class="resource-table-id-link" href="<c:url value='/finance/loan-records/${member.loanId}'/>"><c:out value="${member.number}"/></a></td>
            <td><c:out value="${member.client}"/> · <c:out value="${member.clientNumber}"/></td>
            <td><c:out value="${member.principal}"/></td><td><c:out value="${member.installment}"/></td>
            <td><c:out value="${member.outstanding}" default="—"/></td><td><c:out value="${member.arrears}" default="—"/></td>
            <td><loanui:loanStatus status="${member.status}" /></td>
        </tr></c:forEach></tbody>
    </table></div>
</section>
<c:if test="${not empty review.request}">
    <section class="erp-resource-section"><h2><spring:message code="memberGroup.review"/></h2>
        <div class="erp-panel-body">
            <c:forEach items="${review.decisions}" var="decision"><p><c:out value="${decision.name}"/> · <spring:message code="loanGroups.${decision.decision}"/> · <c:out value="${decision.reason}"/></p></c:forEach>
            <c:if test="${review.canApprove or review.canReject or review.canVerify}">
                <form action="${groupUrl}/review" method="post">
                    <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}"/>
                    <input type="hidden" name="requestKey" value="${requestKey}"/>
                    <input type="hidden" name="approvalRequest" value="${review.request.id}"/>
                    <label><spring:message code="simpleGroup.reason"/><textarea class="aws-control" name="reason" maxlength="500" required><c:out value="${reviewReason}"/></textarea></label>
                    <div class="accounting-actions">
                        <c:if test="${review.canReject}"><button class="app-btn btn-neutral" name="decision" value="REJECT"><spring:message code="memberGroup.decision.REJECT"/></button></c:if>
                        <c:if test="${review.canVerify}">
                <button type="submit" class="app-btn btn-neutral" name="decision" value="RETURN"><spring:message code="loanGroups.return" /></button>
                <button type="submit" class="app-btn btn-launch" name="decision" value="VERIFY"><spring:message code="loanGroups.verify" /></button>
            </c:if>
            <c:if test="${review.canApprove}"><button class="app-btn btn-launch" name="decision" value="APPROVE"><spring:message code="memberGroup.decision.APPROVE"/></button></c:if>
                    </div>
                </form>
            </c:if>
        </div>
    </section>
</c:if>
<div class="accounting-actions accounting-form-actions">
    <c:if test="${review.canSubmit}">
        <form action="${groupUrl}/submit" method="post">
            <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}"/>
            <input type="hidden" name="requestKey" value="${requestKey}"/>
            <button class="app-btn btn-launch" type="submit"><spring:message code="memberGroup.submit"/></button>
        </form>
    </c:if>
    <c:if test="${memberStatus=='READY_FOR_DISBURSEMENT'}">
        <sec:authorize access="@access.has(principal,'DISBURSEMENT_QUEUE_DISBURSE')"><a class="app-btn btn-launch" href="${groupUrl}/funding"><spring:message code="memberGroup.disburse"/></a></sec:authorize>
    </c:if>
    <c:if test="${not empty memberGroup.batchId}">
        <sec:authorize access="@access.has(principal,'GROUP_LENDING_POST') and @access.has(principal,'LOAN_RECORDING_POST') and @access.has(principal,'ACCOUNTING_BUSINESS_CREATE')"><a class="app-btn btn-neutral" href="<c:url value='/finance/vouchers/receipts/group-repayment?groupId=${memberGroup.id}'/>"><spring:message code="memberGroup.repayment"/></a></sec:authorize>
    </c:if>
</div>

<c:if test="${canWithdrawGroup}">
    <section class="erp-resource-section"><h2><spring:message code="simpleGroup.withdraw"/></h2>
        <div class="erp-panel-body"><details><summary><spring:message code="memberGroup.withdraw"/></summary>
            <form method="post" action="${groupUrl}/withdraw">
                <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}"/>
                <input type="hidden" name="requestKey" value="${requestKey}"/>
                <label><spring:message code="simpleGroup.reason"/><textarea name="reason" class="aws-control" required maxlength="500"></textarea></label>
                <div class="accounting-actions"><button class="app-btn btn-neutral" type="submit"><spring:message code="memberGroup.withdraw"/></button></div>
            </form>
        </details></div>
    </section>
</c:if>
<%@ include file="../../fragments/footer.jspf" %>
