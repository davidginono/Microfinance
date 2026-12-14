<%@ include file="head.jspf" %>
<div class="accounting-workspace">
    <nav class="erp-page-path" aria-label="<spring:message code='common.breadcrumb'/>"><a href="${yearsUrl}/${year}"><spring:message code="financialYear.details"/></a><span aria-hidden="true">&#8250;</span><span aria-current="page"><spring:message code="${carried?'financialYear.carried':'financialYear.trial'}"/></span></nav>
    <c:if test="${not empty statement}"><sec:authorize access="@access.has(principal,'FINANCIAL_REPORTS_INSTITUTION') and @access.has(principal,'FINANCIAL_REPORTS_VIEW') and @access.has(principal,'BALANCE_SHEET_VIEW')"><a class="resource-table-id-link" href="<c:url value='/reports/financial/statements/${statement}?kind=POSITION'/>"><spring:message code="financialYear.statements"/></a></sec:authorize></c:if>
    <section class="erp-table-wrap" data-resource-table="financial-year-trial" data-table-workspace>
        <h2 data-workspace-title><spring:message code="${carried?'financialYear.carried':'financialYear.trial'}"/> <c:out value="${carried?year+1:year}"/> (TZS)</h2>
        <div class="erp-table-scroll"><table data-table-sort-mode="none" data-table-sort-reason="financial-statement" class="erp-table"><thead><tr>
            <th scope="col"><spring:message code="financialYear.branch"/></th><th scope="col"><spring:message code="financialYear.account"/></th>
            <c:if test="${!carried}"><th scope="col"><spring:message code="financialYear.opening"/></th></c:if>
            <th scope="col"><spring:message code="financialYear.debit"/></th><th scope="col"><spring:message code="financialYear.credit"/></th>
            <c:if test="${!carried}"><th scope="col"><spring:message code="financialYear.ending"/></th></c:if>
        </tr></thead><tbody>
            <c:forEach items="${trial}" var="row"><tr><td><c:out value="${row.branch}"/></td><td><c:out value="${row.code}"/> · <c:out value="${row.name}"/></td><c:choose><c:when test="${carried}">
                <td><c:if test="${row.end>0}"><c:out value="${row.end}"/></c:if></td><td><c:if test="${row.end<0}"><c:out value="${row.end.abs()}"/></c:if></td>
            </c:when><c:otherwise><td><c:out value="${row.opening}"/></td><td><c:out value="${row.debit}"/></td><td><c:out value="${row.credit}"/></td><td><c:out value="${row.end}"/></td></c:otherwise></c:choose></tr></c:forEach>
            <c:if test="${empty trial}"><tr><td colspan="${carried?4:6}"><spring:message code="financialYear.noPostings"/></td></tr></c:if>
        </tbody></table></div>
        <div class="erp-table-footer"><c:if test="${page>0}"><a href="?page=${page-1}"><spring:message code="common.previous"/></a></c:if>
            <c:if test="${next}"><a href="?page=${page+1}"><spring:message code="common.next"/></a></c:if></div>
    </section>
</div>
<%@ include file="../../fragments/footer.jspf" %>
