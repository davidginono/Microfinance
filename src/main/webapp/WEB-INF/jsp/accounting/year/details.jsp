<%@ include file="head.jspf" %>
<c:set var="yearUrl" value="${yearsUrl}/${details.year.year}"/>
<div class="accounting-workspace" data-resource-details-page>
    <nav class="erp-page-path" aria-label="<spring:message code='common.breadcrumb'/>"><a href="${yearsUrl}"><spring:message code="financialYear.title"/></a><span aria-hidden="true">&#8250;</span><span aria-current="page"><spring:message code="financialYear.details"/></span></nav>
    <%@ include file="../../fragments/alerts.jspf" %>
    <h1 class="erp-page-title"><spring:message code="financialYear.details"/> <c:out value="${details.year.year}"/></h1>
    <section class="erp-resource-section">
        <dl class="erp-detail-facts">
            <div><dt><spring:message code="financialYear.closeMode"/></dt><dd><spring:message code="${details.year.reviewRequired?'financialYear.independent':'financialYear.direct'}"/></dd></div>
            <div><dt><spring:message code="kyc.field.state"/></dt><dd><spring:message code="financialYear.state.${details.year.state}"/></dd></div>
            <div><dt><spring:message code="financialYear.policy"/></dt><dd><c:out value="${details.policy.reference}"/></dd></div>
        </dl>
        <c:if test="${not empty details.year.reviewId}"><a class="resource-table-id-link" href="${yearUrl}/reviews/${details.year.reviewId}"><spring:message code="financialYear.trial"/></a></c:if>
        <c:if test="${not empty details.statementId}"><sec:authorize access="@access.has(principal,'FINANCIAL_REPORTS_INSTITUTION') and @access.has(principal,'FINANCIAL_REPORTS_VIEW') and @access.has(principal,'BALANCE_SHEET_VIEW')"><a class="resource-table-id-link" href="<c:url value='/reports/financial/statements/${details.statementId}?kind=POSITION'/>"><spring:message code="financialYear.statements"/></a></sec:authorize></c:if>
        <c:if test="${details.year.state=='CLOSED'}"><a class="resource-table-id-link" href="${yearUrl}/opening-balances"><spring:message code="financialYear.viewCarried" arguments="${details.year.year+1}"/></a></c:if>
    </section>
    <c:if test="${not empty yearError}"><p class="console-message" data-message-type="error" role="alert"><spring:message code="${yearError}"/></p></c:if>
    <section class="erp-resource-section">
        <h2><spring:message code="financialYear.branches"/></h2>
        <c:forEach items="${details.branches}" var="branch">
            <details ${input.branch==branch.id?'open':''}>
                <summary><c:out value="${branch.name}"/> · <spring:message code="${branch.ready()?'financialYear.ready':'financialYear.pending'}"/></summary>
                <dl class="erp-detail-facts">
                    <div><dt><spring:message code="financialYear.amount.cash"/></dt><dd><c:out value="${branch.cash}"/> TZS</dd></div>
                    <div><dt><spring:message code="financialYear.amount.bank"/></dt><dd><c:out value="${branch.bank}"/> TZS</dd></div>
                    <div><dt><spring:message code="financialYear.amount.mobile"/></dt><dd><c:out value="${branch.mobile}"/> TZS</dd></div>
                    <div><dt><spring:message code="financialYear.amount.principal"/></dt><dd><c:out value="${branch.principal}"/> TZS</dd></div>
                    <c:if test="${branch.bankConfirmed!=null}">
                        <div><dt><spring:message code="financialYear.bankCheck"/></dt><dd><spring:message code="${branch.bankConfirmed?'financialYear.confirmed':'financialYear.needsCheck'}"/></dd></div>
                        <c:if test="${not empty branch.checkedBy}"><div><dt><spring:message code="financialYear.checkedBy"/></dt><dd><c:out value="${branch.checkedBy}"/> · <c:out value="${appTime:display(branch.checkedAt)}"/></dd></div></c:if>
                        <div><dt><spring:message code="financialYear.remaining"/></dt><dd><c:out value="${branch.untransferred}"/> TZS</dd></div>
                        <c:if test="${not empty branch.transferNumber}"><div><dt><spring:message code="financialYear.postedTransfer"/></dt><dd><c:out value="${branch.transferNumber}"/></dd></div></c:if>
                    </c:if>
                    <div><dt><spring:message code="financialYear.postings"/></dt><dd><c:out value="${branch.pending}"/><c:if test="${ownBranch==branch.id and not empty branch.pendingReferences}"> · <c:out value="${branch.pendingReferences}"/></c:if></dd></div>
                    <c:if test="${not empty branch.reference}"><div><dt><spring:message code="financialYear.reference"/></dt><dd><c:out value="${branch.reference}"/>
                        <c:if test="${branch.attachment}"> · <a class="resource-table-id-link" href="${yearUrl}/evidence/${branch.evidence}"><spring:message code="financialYear.requiredScan"/></a></c:if></dd></div></c:if>
                </dl>
                <c:if test="${details.year.state!='CLOSED' and !branch.earningsReady and ownBranch==branch.id and empty transfer.lines}"><p class="console-message" data-message-type="warning"><spring:message code="financialYear.checkClosing"/></p></c:if>
                <c:if test="${details.year.state!='CLOSED' and ownBranch==branch.id and details.yearEnded}">
                    <sec:authorize access="@access.has(principal,'FINANCIAL_YEARS_PREPARE')">
                        <%@ include file="evidence.jspf" %>
                        <c:if test="${not empty branch.pendingTransfer}"><a class="resource-table-id-link" href="<c:url value='/finance/approval/${branch.pendingTransfer}'/>"><spring:message code="financialYear.pendingVoucher"/></a></c:if>
                        <c:if test="${not empty transfer.lines}">
                            <h3><spring:message code="financialYear.transfer"/></h3>
                            <dl class="erp-detail-facts"><c:forEach items="${transfer.lines}" var="line"><div><dt><c:out value="${line.code} · ${line.name}"/></dt>
                                <dd><spring:message code="${line.amount>0?'financialYear.debit':'financialYear.credit'}"/> <c:out value="${line.amount.abs()}"/> TZS</dd></div></c:forEach>
                                <div><dt><spring:message code="financialYear.earningsAccount"/>
                                    <c:forEach items="${accounts}" var="a"><c:if test="${a.id==details.year.earningsAccount}"> · <c:out value="${a.code} · ${a.name}"/></c:if></c:forEach></dt>
                                    <dd><spring:message code="${transfer.profit<0?'financialYear.debit':'financialYear.credit'}"/> <c:out value="${transfer.profit.abs()}"/> TZS</dd></div>
                            </dl>
                            <c:choose><c:when test="${empty details.year.earningsAccount}"><p class="console-message" data-message-type="warning"><spring:message code="financialYear.error.equity"/></p></c:when>
                            <c:otherwise><sec:authorize access="@access.has(principal,'ACCOUNTING_JOURNALS_CREATE')">
                                <form method="post" action="${yearUrl}/transfer">
                                    <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}"/>
                                    <input type="hidden" name="requestKey" value="${transferKey}"/><input type="hidden" name="expected" value="${details.year.revision}"/>
                                    <input type="hidden" name="fingerprint" value="${transfer.fingerprint}"/>
                                    <button type="submit" class="app-btn btn-neutral"><spring:message code="financialYear.transferAction"/></button>
                                </form>
                            </sec:authorize></c:otherwise></c:choose>
                        </c:if>
                    </sec:authorize>
                </c:if>
            </details>
        </c:forEach>
    </section>
    <c:if test="${details.year.state=='OPEN'}"><sec:authorize access="@access.has(principal,'FINANCIAL_YEARS_CONFIGURE')">
        <details class="erp-resource-section" ${settingsInput?'open':''}><summary><spring:message code="financialYear.action.CONFIGURE"/></summary>
            <form method="post" action="${yearUrl}">
                <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}"/>
                <input type="hidden" name="requestKey" value="${requestKey}"/><input type="hidden" name="expected" value="${details.year.revision}"/>
                <input type="hidden" name="action" value="CONFIGURE"/>
                <div class="erp-form-field"><label><spring:message code="financialYear.closeMode"/>
                    <select class="aws-control" name="reviewRequired"><c:set var="reviewMode" value="${settingsInput?selectedReview:details.year.reviewRequired}"/>
                        <option value="true" ${reviewMode?'selected':''}><spring:message code="financialYear.independent"/></option>
                        <option value="false" ${!reviewMode?'selected':''}><spring:message code="financialYear.direct"/></option></select></label></div>
                <div class="erp-form-field"><label><spring:message code="financialYear.earningsAccount"/>
                    <select class="aws-control" name="earningsAccount"><option value=""></option><c:forEach items="${accounts}" var="a">
                        <option value="${a.id}" ${(settingsInput?selectedEquity:details.year.earningsAccount)==a.id?'selected':''}><c:out value="${a.code} · ${a.name}"/></option>
                    </c:forEach></select></label></div>
                <div class="erp-form-field"><label><input type="checkbox" name="bankPdfRequired" value="true" ${(settingsInput?selectedBankPdf:details.year.bankPdfRequired)?'checked':''}/> <spring:message code="financialYear.requireScan"/></label></div>
                <div class="erp-form-field"><label><spring:message code="clientExit.reason"/><input class="aws-control" name="reason" value="<c:out value='${settingsInput?reason:""}'/>" maxlength="500" required/></label></div>
                <button type="submit" class="app-btn btn-neutral"><spring:message code="common.save"/></button>
            </form>
        </details>
    </sec:authorize></c:if>
    <sec:authorize access="@access.hasAny(principal,'FINANCIAL_YEARS_PREPARE','FINANCIAL_YEARS_CLOSE','FINANCIAL_YEARS_REOPEN')">
        <c:if test="${details.year.state!='CLOSED' or details.latestClosed}">
            <form method="post" action="${yearUrl}" class="erp-resource-section">
                <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}"/>
                <input type="hidden" name="requestKey" value="${requestKey}"/>
                <input type="hidden" name="expected" value="${details.year.revision}"/>
                <div class="erp-form-field"><label for="year-reason"><spring:message code="clientExit.reason"/></label><input class="aws-control" id="year-reason" name="reason" maxlength="500" value="<c:out value='${reason}'/>" required/></div>
                <div class="erp-form-actions">
                    <sec:authorize access="@access.has(principal,'FINANCIAL_YEARS_PREPARE')"><c:if test="${details.year.state!='CLOSED' and details.year.reviewRequired and details.yearEnded}"><button class="app-btn btn-neutral" name="action" value="PREPARE" ${details.ready?'':'disabled'}><spring:message code="financialYear.action.PREPARE"/></button></c:if></sec:authorize>
                    <sec:authorize access="@access.has(principal,'FINANCIAL_YEARS_CLOSE')"><c:if test="${(details.year.state=='IN_REVIEW' or (details.year.state=='OPEN' and !details.year.reviewRequired)) and details.yearEnded}"><button class="app-btn btn-primary" name="action" value="CLOSE" ${details.ready?'':'disabled'}><spring:message code="financialYear.action.CLOSE"/></button></c:if></sec:authorize>
                    <sec:authorize access="@access.has(principal,'FINANCIAL_YEARS_CLOSE')"><c:if test="${details.year.state=='IN_REVIEW'}"><button class="app-btn btn-neutral" name="action" value="RETURN"><spring:message code="financialYear.action.RETURN"/></button></c:if></sec:authorize>
                    <sec:authorize access="@access.has(principal,'FINANCIAL_YEARS_REOPEN')"><c:if test="${details.latestClosed}"><button class="app-btn btn-neutral" name="action" value="REOPEN"><spring:message code="financialYear.action.REOPEN"/></button></c:if></sec:authorize>
                </div>
            </form>
        </c:if>
    </sec:authorize>
    <section class="erp-resource-section"><h2><spring:message code="kyc.history"/></h2>
        <c:forEach items="${details.history}" var="event"><p><spring:message code="financialYear.action.${event.action}"/> · <c:out value="${event.actor}"/> · <c:out value="${appTime:display(event.date)}"/> · <c:out value="${event.reason}"/>
            <c:if test="${event.action=='PREPARE' or (event.action=='CLOSE' and empty event.related)}"> · <a class="resource-table-id-link" href="${yearUrl}/reviews/${event.id}"><spring:message code="financialYear.trial"/></a></c:if></p></c:forEach>
        <c:if test="${page>0}"><a href="?page=${page-1}"><spring:message code="common.previous"/></a></c:if>
        <c:if test="${details.hasNext}"><a href="?page=${page+1}"><spring:message code="common.next"/></a></c:if>
    </section>
</div>
<%@ include file="../../fragments/footer.jspf" %>
