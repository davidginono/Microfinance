<%@ include file="head.jspf" %>
<c:set var="yearUrl" value="${yearsUrl}/${details.year.year}"/>
<div class="accounting-workspace" data-resource-details-page>
    <nav class="erp-page-path" aria-label="<spring:message code='common.breadcrumb'/>"><a href="${yearsUrl}"><spring:message code="financialYear.title"/></a><span aria-hidden="true">&#8250;</span><span aria-current="page"><spring:message code="financialYear.details"/></span></nav>
    <%@ include file="../../fragments/alerts.jspf" %>
    <h1 class="erp-page-title"><spring:message code="financialYear.details"/></h1>
    <section class="erp-resource-section">
        <dl class="erp-detail-facts">
            <div><dt><spring:message code="financialYear.year"/></dt><dd><c:out value="${details.year.year}"/></dd></div>
            <div><dt><spring:message code="kyc.field.state"/></dt><dd><spring:message code="financialYear.state.${details.year.state}"/></dd></div>
            <div><dt><spring:message code="financialYear.policy"/></dt><dd><c:out value="${details.policy.reference}"/></dd></div>
        </dl>
        <c:if test="${not empty details.year.reviewId}"><a class="resource-table-id-link" href="${yearUrl}/reviews/${details.year.reviewId}"><spring:message code="financialYear.trial"/></a></c:if>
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
                    <div><dt><spring:message code="financialYear.bankUnmatched"/></dt><dd><c:out value="${branch.bankUnmatched}"/></dd></div>
                    <div><dt><spring:message code="financialYear.postings"/></dt><dd><c:out value="${branch.pending}"/></dd></div>
                    <c:if test="${not empty branch.reference}"><div><dt><spring:message code="financialYear.reference"/></dt><dd><c:out value="${branch.reference}"/>
                        <c:if test="${branch.attachment}"> · <a class="resource-table-id-link" href="${yearUrl}/evidence/${branch.evidence}"><spring:message code="financialYear.document"/></a></c:if></dd></div></c:if>
                </dl>
                <c:if test="${details.year.state!='CLOSED'}">
                    <sec:authorize access="@access.has(principal,'FINANCIAL_YEARS_PREPARE')">
                        <%@ include file="evidence.jspf" %>
                    </sec:authorize>
                </c:if>
            </details>
        </c:forEach>
    </section>
    <sec:authorize access="@access.hasAny(principal,'FINANCIAL_YEARS_PREPARE','FINANCIAL_YEARS_CLOSE','FINANCIAL_YEARS_REOPEN')">
        <c:if test="${details.year.state!='CLOSED' or details.latestClosed}">
            <form method="post" action="${yearUrl}" class="erp-resource-section">
                <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}"/>
                <input type="hidden" name="requestKey" value="${requestKey}"/>
                <input type="hidden" name="expected" value="${details.year.revision}"/>
                <div class="erp-form-field"><label for="year-reason"><spring:message code="clientExit.reason"/></label><input class="aws-control" id="year-reason" name="reason" maxlength="500" value="<c:out value='${reason}'/>" required/></div>
                <div class="erp-form-actions">
                    <sec:authorize access="@access.has(principal,'FINANCIAL_YEARS_PREPARE')"><c:if test="${details.year.state!='CLOSED'}"><button class="app-btn btn-neutral" name="action" value="PREPARE" ${details.ready?'':'disabled'}><spring:message code="financialYear.action.PREPARE"/></button></c:if></sec:authorize>
                    <sec:authorize access="@access.has(principal,'FINANCIAL_YEARS_CLOSE')"><c:if test="${details.year.state=='IN_REVIEW'}"><button class="app-btn btn-primary" name="action" value="CLOSE" ${details.ready?'':'disabled'}><spring:message code="financialYear.action.CLOSE"/></button></c:if></sec:authorize>
                    <sec:authorize access="@access.has(principal,'FINANCIAL_YEARS_REOPEN')"><c:if test="${details.latestClosed}"><button class="app-btn btn-neutral" name="action" value="REOPEN"><spring:message code="financialYear.action.REOPEN"/></button></c:if></sec:authorize>
                </div>
            </form>
        </c:if>
    </sec:authorize>
    <section class="erp-resource-section"><h2><spring:message code="kyc.history"/></h2>
        <c:forEach items="${details.history}" var="event"><p><spring:message code="financialYear.action.${event.action}"/> · <c:out value="${event.actor}"/> · <c:out value="${appTime:display(event.date)}"/> · <c:out value="${event.reason}"/>
            <c:if test="${event.action=='PREPARE'}"> · <a class="resource-table-id-link" href="${yearUrl}/reviews/${event.id}"><spring:message code="financialYear.trial"/></a></c:if></p></c:forEach>
        <c:if test="${page>0}"><a href="?page=${page-1}"><spring:message code="common.previous"/></a></c:if>
        <c:if test="${details.hasNext}"><a href="?page=${page+1}"><spring:message code="common.next"/></a></c:if>
    </section>
</div>
<%@ include file="../../fragments/footer.jspf" %>
