<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ include file="../../fragments/header.jspf" %>
<%@ include file="../../fragments/sidebar.jspf" %>
<nav class="erp-page-path" aria-label="<spring:message code='common.breadcrumb'/>">
    <a class="erp-page-path__link" href="<c:url value='/finance/opening-balances'/>"><spring:message code="openings.title"/></a>
    <span aria-hidden="true">›</span><span aria-current="page"><spring:message code="migration.title"/></span>
</nav>
<%@ include file="../../fragments/alerts.jspf" %>
<c:if test="${not empty errorCode}"><p role="alert" class="console-message" data-message-type="error"><c:if test="${not empty rowIssue}"><c:out value="${rowIssue[0]}"/> · <c:out value="${rowIssue[1]}"/> · <c:out value="${rowIssue[2]}"/>. </c:if><spring:message code="${errorCode}" htmlEscape="true"/>
    <c:if test="${not empty comparison}"><spring:message code="migration.expected" arguments="${comparison[0]}" htmlEscape="true"/> <spring:message code="migration.entered" arguments="${comparison[1]}" htmlEscape="true"/></c:if></p></c:if>
<header class="erp-page-header" data-aws-page-header><h1 class="erp-page-title"><spring:message code="migration.title"/></h1></header>
<c:choose><c:when test="${empty migration}">
    <form class="erp-resource-section" method="post" action="<c:url value='/finance/opening-balances/migration'/>">
        <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}"/>
        <label for="migration-day"><spring:message code="migration.through"/></label>
        <input class="app-input" type="date" id="migration-day" name="cutoff" required max="${today}"/>
        <button class="app-btn btn-launch" type="submit"><spring:message code="migration.prepare"/></button>
    </form>
    <c:if test="${not empty recentDrafts}"><section class="erp-resource-section"><h2><spring:message code="migration.recent"/></h2>
        <ul><c:forEach var="draft" items="${recentDrafts}"><li><a class="resource-table-id-link" href="<c:url value='/finance/opening-balances/migration/${draft.id}'/>"><c:out value="${draft.cutoff}"/> · <spring:message code="migration.state.${draft.state}"/> · <spring:message code="migration.revision" arguments="${draft.revision}"/></a></li></c:forEach></ul>
    </section></c:if>
</c:when><c:otherwise>
    <c:url var="base" value="/finance/opening-balances/migration/${migration.id}"/>
    <section class="erp-resource-section"><dl class="erp-detail-facts"><div><dt><spring:message code="migration.through"/></dt>
        <dd><c:out value="${migration.cutoff}"/></dd></div></dl>
    <c:if test="${migration.canRevise}"><form method="post" action="${base}/revise">
        <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}"/>
        <button type="submit" class="app-btn"><spring:message code="migration.revise"/></button></form></c:if>
    <c:if test="${migration.state eq 'DRAFT'}">
        <a class="app-btn" href="${base}/workbook" download><spring:message code="migration.download"/></a>
        <form method="post" action="${base}/preview" enctype="multipart/form-data">
            <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}"/><input type="hidden" name="revision" value="${migration.revision}"/>
            <label for="branch-file"><spring:message code="migration.workbook"/></label>
            <input id="branch-file" type="file" name="workbook" accept=".xlsx" required/>
            <button type="submit" class="app-btn"><spring:message code="migration.preview"/></button>
        </form>
    </c:if></section>
    <c:set var="p" value="${migration.preview}"/>
    <c:if test="${not empty p}">
        <section class="erp-resource-section"><h2><spring:message code="migration.loans"/> (<c:out value="${p.loans.size()}"/>)</h2>
            <c:forEach var="loan" items="${p.loans}"><details><summary><c:out value="${loan.borrower}"/> · <c:out value="${loan.productName}"/> · TZS <c:out value="${loan.outstanding.toPlainString()}"/></summary>
                <p><spring:message code="migration.interestDue"/> · TZS <c:out value="${loan.interestDue.toPlainString()}"/> · <spring:message code="migration.chargesDue"/> · TZS <c:out value="${loan.chargesDue.toPlainString()}"/></p>
                <div class="erp-table-scroll"><table class="erp-table" data-table-sort-mode="none" data-table-sort-reason="repayment-order"><thead><tr><th><spring:message code="migration.due"/></th><th><spring:message code="migration.principal"/></th><th><spring:message code="migration.interest"/></th></tr></thead><tbody>
                    <c:forEach var="i" items="${loan.instalments}"><tr><td><c:out value="${i.due}"/></td><td><c:out value="${i.unpaidPrincipal.toPlainString()}"/></td><td><c:out value="${i.unpaidInterest.toPlainString()}"/></td></tr></c:forEach>
                </tbody></table></div>
            </details></c:forEach>
        </section>
        <section class="erp-resource-section"><h2><spring:message code="migration.vouchers"/> (<c:out value="${p.vouchers.size()}"/>)</h2>
            <c:set var="duplicates" value="${p.possibleDuplicates()}"/>
            <c:forEach var="v" items="${p.vouchers}"><details><summary><c:out value="${v.date}"/> · <c:out value="${v.description}"/> · TZS <c:out value="${v.total.toPlainString()}"/> <c:if test="${duplicates.contains(v.row)}"> · <spring:message code="migration.checkDuplicate"/></c:if></summary>
                <p><c:out value="${v.partyName}"/></p><ul><c:forEach var="line" items="${v.lines}"><li><spring:message code="migration.row"/> <c:out value="${line.row}"/> · <c:out value="${line.kind}"/> · TZS <c:out value="${line.amount.toPlainString()}"/></li></c:forEach></ul>
            </details></c:forEach>
        </section>
        <section class="erp-resource-section"><h2><spring:message code="openings.title"/></h2><div class="erp-table-scroll"><table class="erp-table" data-table-sort-mode="local">
            <thead><tr><th><spring:message code="migration.account"/></th><th><spring:message code="migration.debit"/></th><th><spring:message code="migration.credit"/></th></tr></thead>
            <tbody><c:forEach var="r" items="${p.openings}"><tr><td><c:out value="${r.code}"/></td><td><c:out value="${r.debit}"/></td><td><c:out value="${r.credit}"/></td></tr></c:forEach></tbody>
        </table></div></section>
        <c:if test="${migration.state eq 'DRAFT' and empty errorCode}"><form method="post" action="${base}/confirm">
            <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}"/><input type="hidden" name="revision" value="${migration.revision}"/>
            <input type="hidden" name="approval" value="${migration.review}"/>
            <button class="app-btn btn-launch" type="submit"><spring:message code="${migration.review?'migration.send':'openings.post'}"/></button>
        </form></c:if>
        <c:if test="${migration.state ne 'DRAFT'}"><a class="app-btn" href="<c:url value='/finance/opening-balances/${migration.id}'/>"><spring:message code="openings.details"/></a></c:if>
    </c:if>
</c:otherwise></c:choose>
<%@ include file="../../fragments/footer.jspf" %>
