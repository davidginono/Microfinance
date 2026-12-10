<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ include file="support.jspf" %>
<c:url var="receiptUrl" value="/finance/vouchers/receipts/group-repayment"/>
<nav class="erp-page-path"><a href="<c:url value='/finance/vouchers/receipts'/>"><spring:message code="voucher.register.RECEIPT"/></a><span>›</span><span aria-current="page"><spring:message code="memberGroup.repayment"/></span></nav>
<div class="erp-page-header"><h1 class="erp-page-title"><spring:message code="memberGroup.repayment"/></h1></div>
<c:if test="${not empty groupError}"><div class="console-message" data-message-type="error" role="alert"><spring:message code="${groupError}" text="Check the receipt."/></div></c:if>
<c:choose><c:when test="${empty choices}">
    <section class="erp-resource-section"><h2><spring:message code="simpleGroup.group"/></h2><div class="erp-panel-body">
        <form action="${receiptUrl}" method="get" class="aws-filter-toolbar" data-aws-filter-toolbar data-aws-filter-pin="true">
            <label><spring:message code="common.search"/><input class="aws-control" name="search" maxlength="100" value="<c:out value='${search}'/>"/></label>
            <div><button class="app-btn btn-neutral"><spring:message code="common.search"/></button></div>
        </form>
        <c:forEach items="${groups}" var="group"><c:url var="optionUrl" value="${receiptUrl}"><c:param name="groupId" value="${group.id}"/></c:url>
            <p><a class="resource-table-id-link" href="${optionUrl}"><c:out value="${group.label}"/></a></p>
        </c:forEach>
        <c:if test="${empty groups}"><p><spring:message code="memberGroup.noGroups"/></p></c:if>
        <c:if test="${page>0}"><c:url var="previous" value="${receiptUrl}"><c:param name="search" value="${search}"/><c:param name="page" value="${page-1}"/></c:url><a href="${previous}"><spring:message code="common.previous"/></a></c:if>
        <c:if test="${moreGroups}"><c:url var="next" value="${receiptUrl}"><c:param name="search" value="${search}"/><c:param name="page" value="${page+1}"/></c:url><a href="${next}"><spring:message code="common.next"/></a></c:if>
    </div></section>
</c:when><c:otherwise>
    <form action="${receiptUrl}" method="post">
        <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}"/>
        <input type="hidden" name="groupId" value="${choices.group.id}"/>
        <input type="hidden" name="requestKey" value="${receiptForm.requestKey}"/>
        <c:choose><c:when test="${empty receiptPreview}">
            <section class="erp-resource-section"><h2><c:out value="${choices.group.groupName}"/></h2><div class="erp-panel-body loan-form-grid">
                <div><strong><spring:message code="batch.rvNumber"/></strong> <span><spring:message code="batch.rvPending"/></span></div>
                <label><spring:message code="memberGroup.payer"/>
                    <select name="payerId" class="aws-control" required><option value=""><spring:message code="voucher.choose"/></option>
                        <c:forEach items="${choices.payers}" var="payer"><option value="${payer.id}" ${payer.id eq receiptForm.payerId?'selected':''}><c:out value="${payer.name}"/></option></c:forEach>
                    </select>
                </label>
                <div data-loan-choice data-choice-url="${receiptUrl}/accounts">
                    <label><spring:message code="memberGroup.moneyAccount"/>
                        <select name="moneyAccountId" class="aws-control" data-choice-select="true" required>
                            <option value=""><spring:message code="voucher.choose"/></option>
                            <c:if test="${not empty selectedAccount}"><option value="${selectedAccount.id}" selected><c:out value="${selectedAccount.label}"/></option></c:if>
                            <c:forEach items="${accounts}" var="account"><c:if test="${account.id ne receiptForm.moneyAccountId}"><option value="${account.id}"><c:out value="${account.label}"/></option></c:if></c:forEach>
                        </select>
                    </label>
                    <%@ include file="choice-search.jspf" %>
                </div>
                <label><spring:message code="memberGroup.postingDate"/><input class="aws-control" type="date" name="effectiveDate" value="${receiptForm.effectiveDate}" required/></label>
                <label><spring:message code="memberGroup.received"/> (TZS)<input class="aws-control" type="number" name="received" value="${receiptForm.received}" min="0.01" step="0.01" required/></label>
                <label><spring:message code="memberGroup.paymentReference"/><input class="aws-control" name="reference" maxlength="76" value="<c:out value='${receiptForm.reference}'/>" required/></label>
                <label><spring:message code="memberGroup.evidence"/><input class="aws-control" name="evidence" maxlength="500" value="<c:out value='${receiptForm.evidence}'/>" required/></label>
            </div></section>
        </c:when><c:otherwise>
            <input type="hidden" name="previewHash" value="${receiptPreview.hash}"/>
            <input type="hidden" name="payerId" value="${receiptForm.payerId}"/>
            <input type="hidden" name="moneyAccountId" value="${receiptForm.moneyAccountId}"/>
            <input type="hidden" name="effectiveDate" value="${receiptForm.effectiveDate}"/>
            <input type="hidden" name="received" value="${receiptForm.received}"/>
            <input type="hidden" name="reference" value="<c:out value='${receiptForm.reference}'/>"/>
            <input type="hidden" name="evidence" value="<c:out value='${receiptForm.evidence}'/>"/>
            <section class="erp-resource-section"><h2><c:out value="${choices.group.groupName}"/></h2><dl class="erp-detail-facts">
                <div><dt><spring:message code="batch.rvNumber"/></dt><dd><spring:message code="batch.rvPending"/></dd></div>
                <div><dt><spring:message code="memberGroup.payer"/></dt><dd><c:out value="${receiptForm.remitter}"/></dd></div>
                <div><dt><spring:message code="memberGroup.received"/></dt><dd><c:out value="${receiptPreview.total}"/> TZS</dd></div>
            </dl></section>
        </c:otherwise></c:choose>
        <section class="erp-table-wrap"><h2><spring:message code="memberGroup.memberLoans"/></h2><div class="erp-table-scroll">
            <table class="erp-table" data-table-sort-mode="none" data-table-sort-reason="editor"><thead><tr><th scope="col"><spring:message code="simpleGroup.loanId"/></th><th scope="col"><spring:message code="recording.client"/></th><th scope="col"><spring:message code="voucher.amount"/> (TZS)</th>
                <c:if test="${not empty receiptPreview}"><th scope="col"><spring:message code="recording.principal"/></th><th scope="col"><spring:message code="recording.interest"/></th><th scope="col"><spring:message code="memberGroup.fees"/></th></c:if>
            </tr></thead><tbody>
                <c:choose><c:when test="${empty receiptPreview}"><c:forEach items="${choices.loans}" var="loan" varStatus="row"><tr>
                    <td><c:out value="${loan.loanNumber}"/></td><td><c:out value="${loan.name}"/></td><td>
                        <input type="hidden" name="rows[${row.index}].loanId" value="${loan.loanId}"/>
                        <input type="number" class="aws-control" name="rows[${row.index}].amount" value="${allocations[loan.loanId]}"
                            aria-label="<spring:message code='voucher.amount'/> TZS · <c:out value='${loan.name}'/>" min="0.01" step="0.01"/>
                    </td>
                </tr></c:forEach></c:when><c:otherwise>
                    <c:forEach items="${receiptPreview.loans}" var="row" varStatus="line"><tr>
                        <td><c:out value="${row.beneficiary.loanNumber}"/></td><td><c:out value="${row.beneficiary.name}"/></td>
                        <td><c:out value="${row.amount}"/><input type="hidden" name="rows[${line.index}].loanId" value="${row.beneficiary.loanId}"/><input type="hidden" name="rows[${line.index}].amount" value="${row.amount}"/></td>
                        <td><c:out value="${row.allocation.principal}"/></td><td><c:out value="${row.allocation.interest}"/></td><td><c:out value="${row.allocation.charges}"/></td>
                    </tr></c:forEach>
                </c:otherwise></c:choose>
            </tbody></table>
        </div></section>
        <div class="accounting-actions accounting-form-actions">
            <a class="app-btn btn-neutral" href="<c:url value='/finance/member-group-loans/${choices.group.id}'/>"><spring:message code="common.cancel"/></a>
            <c:choose><c:when test="${empty receiptPreview}"><button type="submit" class="app-btn btn-neutral"><spring:message code="memberGroup.preview"/></button></c:when>
                <c:otherwise><button type="submit" class="app-btn btn-launch"><spring:message code="memberGroup.postReceipt"/></button></c:otherwise></c:choose>
        </div>
    </form>
</c:otherwise></c:choose>
<script src="<c:url value='/js/loan-recording.js'/>" defer></script>
<%@ include file="../../fragments/footer.jspf" %>
