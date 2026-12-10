<%@ include file="head.jspf" %>
<div class="accounting-workspace">
    <nav class="erp-page-path" aria-label="<spring:message code='common.breadcrumb'/>"><a href="${yearsUrl}/${year}"><spring:message code="financialYear.details"/></a><span aria-hidden="true">&#8250;</span><span aria-current="page"><spring:message code="financialYear.trial"/></span></nav>
    <section class="erp-table-wrap" data-resource-table="financial-year-trial" data-table-workspace>
        <h2 data-workspace-title><spring:message code="financialYear.trial"/> <c:out value="${year}"/> (TZS)</h2>
        <div class="erp-table-scroll"><table class="erp-table"><thead><tr>
            <th scope="col"><spring:message code="financialYear.branch"/></th><th scope="col"><spring:message code="financialYear.account"/></th>
            <th scope="col"><spring:message code="financialYear.opening"/></th><th scope="col"><spring:message code="financialYear.debit"/></th>
            <th scope="col"><spring:message code="financialYear.credit"/></th><th scope="col"><spring:message code="financialYear.ending"/></th>
        </tr></thead><tbody>
            <c:forEach items="${trial}" var="row"><tr><td><c:out value="${row.branch}"/></td><td><c:out value="${row.code}"/> · <c:out value="${row.name}"/></td><td><c:out value="${row.opening}"/></td><td><c:out value="${row.debit}"/></td><td><c:out value="${row.credit}"/></td><td><c:out value="${row.end}"/></td></tr></c:forEach>
            <c:if test="${empty trial}"><tr><td colspan="6"><spring:message code="financialYear.noPostings"/></td></tr></c:if>
        </tbody></table></div>
        <div class="erp-table-footer"><c:if test="${page>0}"><a href="?page=${page-1}"><spring:message code="common.previous"/></a></c:if>
            <c:if test="${next}"><a href="?page=${page+1}"><spring:message code="common.next"/></a></c:if></div>
    </section>
</div>
<%@ include file="../../fragments/footer.jspf" %>
