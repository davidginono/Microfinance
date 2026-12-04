<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ include file="support.jspf" %>
<c:url var="groupUrl" value="/finance/member-group-loans/${memberGroup.id}" />
<nav class="erp-page-path"><a href="${groupUrl}"><c:out value="${memberGroup.groupName}"/></a><span>›</span><span aria-current="page"><spring:message code="memberGroup.disburse"/></span></nav>
<div class="erp-page-header"><h1 class="erp-page-title"><spring:message code="memberGroup.disburse"/></h1></div>
<c:if test="${not empty groupError}"><div class="console-message" data-message-type="error" role="alert"><spring:message code="${groupError}"/></div></c:if>
<form action="${groupUrl}/funding" method="post" enctype="multipart/form-data">
    <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}"/>
    <input type="hidden" name="requestKey" value="${requestKey}"/>
    <section class="erp-resource-section"><h2><spring:message code="memberGroup.funding"/></h2><div class="erp-panel-body loan-form-grid">
        <c:choose><c:when test="${empty fundingPreview}">
            <div data-loan-choice data-choice-url="<c:url value='/disbursement/batches/accounts'/>"><label><spring:message code="memberGroup.moneyAccount"/>
                <select name="account" class="aws-control" data-choice-select="true" required>
                    <option value=""><spring:message code="voucher.choose"/></option>
                    <c:forEach items="${fundingAccounts}" var="item"><option value="${item.id}" ${item.id eq account?'selected':''}><c:out value="${item.label}"/></option></c:forEach>
                </select>
            </label><%@ include file="choice-search.jspf" %></div>
            <label><spring:message code="memberGroup.paymentReference"/><input class="aws-control" name="reference" maxlength="100" value="<c:out value='${reference}'/>"/></label>
        </c:when><c:otherwise>
            <input type="hidden" name="account" value="${fundingPreview.account}"/>
            <input type="hidden" name="reference" value="<c:out value='${reference}'/>"/>
            <input type="hidden" name="fingerprint" value="${fundingPreview.fingerprint}"/>
            <dl class="erp-detail-facts">
                <div><dt><spring:message code="memberGroup.moneyAccount"/></dt><dd><c:out value="${fundingPreview.accountName}"/></dd></div>
                <div><dt><spring:message code="memberGroup.postingDate"/></dt><dd><c:out value="${fundingPreview.date}"/></dd></div>
                <div><dt><spring:message code="memberGroup.net"/></dt><dd><c:out value="${fundingPreview.payout}"/> TZS</dd></div>
            </dl>
        </c:otherwise></c:choose>
    </div></section>
    <c:if test="${not empty fundingPreview}">
        <section class="erp-table-wrap"><h2><spring:message code="memberGroup.memberLoans"/></h2><div class="erp-table-scroll">
            <table class="erp-table" data-table-sort-mode="none" data-table-sort-reason="editor"><thead><tr><th scope="col"><spring:message code="recording.client"/></th><th scope="col"><spring:message code="memberGroup.amount"/></th><th scope="col"><spring:message code="memberGroup.deductions"/></th><th scope="col"><spring:message code="memberGroup.net"/></th><th scope="col"><spring:message code="recording.dueDate"/></th><th scope="col"><spring:message code="voucher.status"/></th></tr></thead>
            <tbody><c:forEach items="${fundingPreview.rows}" var="row"><tr><td><c:out value="${row.client}"/></td><td><c:out value="${row.principal}"/></td><td><c:out value="${row.deductions}" default="—"/></td><td><c:out value="${row.payout}" default="—"/></td><td><c:out value="${row.firstDate}" default="—"/></td><td>
                <c:choose><c:when test="${not empty row.issue}"><c:set var="blocked" value="${true}"/><spring:message code="${row.issue}"/></c:when><c:otherwise><spring:message code="memberGroup.ready"/></c:otherwise></c:choose>
                <c:if test="${row.proof and empty row.issue}"><label><spring:message code="memberGroup.proof"/><input type="file" class="aws-control" name="proof-${row.loan}" required multiple/></label></c:if>
            </td></tr></c:forEach></tbody></table>
        </div></section>
    </c:if>
    <div class="accounting-actions accounting-form-actions">
        <a class="app-btn btn-neutral" href="${empty fundingPreview?groupUrl:groupUrl.concat('/funding')}"><spring:message code="common.cancel"/></a>
        <c:choose><c:when test="${empty fundingPreview}"><button class="app-btn btn-neutral" type="submit"><spring:message code="memberGroup.preview"/></button></c:when>
            <c:otherwise><button class="app-btn btn-launch" type="submit" ${blocked?'disabled':''}><spring:message code="memberGroup.disburse"/></button></c:otherwise></c:choose>
    </div>
</form>

<script src="<c:url value='/js/loan-recording.js'/>" defer></script>
<%@ include file="../../fragments/footer.jspf" %>
