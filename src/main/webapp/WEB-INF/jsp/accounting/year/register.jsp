<%@ include file="head.jspf" %>
<div class="accounting-workspace">
    <nav class="erp-page-path" aria-label="<spring:message code='common.breadcrumb'/>"><span aria-current="page"><spring:message code="financialYear.title"/></span></nav>
    <%@ include file="../../fragments/alerts.jspf" %>
    <section class="erp-table-wrap" data-resource-table="financial-years" data-table-workspace>
        <h2 data-workspace-title><spring:message code="financialYear.title"/></h2>
        <div class="erp-table-scroll">
            <table data-table-sort-mode="none" data-table-sort-reason="fiscal-year-order" class="erp-table">
                <thead><tr><th scope="col"><spring:message code="financialYear.year"/></th><th scope="col"><spring:message code="kyc.field.state"/></th></tr></thead>
                <tbody><c:forEach items="${rows}" var="row"><tr>
                    <td><a class="resource-table-id-link" href="${yearsUrl}/${row.year}"><c:out value="${row.year}"/></a></td>
                    <td><spring:message code="financialYear.state.${row.state}"/></td>
                </tr></c:forEach>
                <c:if test="${empty rows}"><tr><td colspan="2"><spring:message code="financialYear.empty"/></td></tr></c:if></tbody>
            </table>
        </div>
        <div class="erp-table-footer"><c:if test="${page>0}"><a href="?page=${page-1}"><spring:message code="common.previous"/></a></c:if>
            <c:if test="${next}"><a href="?page=${page+1}"><spring:message code="common.next"/></a></c:if></div>
    </section>
    <sec:authorize access="@access.has(principal,'FINANCIAL_YEARS_PREPARE')">
        <details class="erp-resource-section" ${not empty yearError?'open':''}>
            <summary><spring:message code="financialYear.action.OPEN"/></summary>
            <form method="post" action="${yearsUrl}">
                <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}"/>
                <input type="hidden" name="requestKey" value="${requestKey}"/>
                <c:if test="${not empty yearError}"><p class="console-message" data-message-type="error" role="alert"><spring:message code="${yearError}"/></p></c:if>
                <div class="erp-form-field"><label for="year"><spring:message code="financialYear.year"/></label><input class="aws-control" id="year" name="year" type="number" min="1900" max="9998" value="<c:out value='${inputYear}'/>" required/></div>
                <div class="erp-form-field"><label for="year-reference"><spring:message code="financialYear.reference"/></label><input class="aws-control" id="year-reference" name="reason" maxlength="500" value="<c:out value='${reason}'/>" required/></div>
                <c:if test="${empty policy}"><div class="erp-form-field"><label for="earnings-account"><spring:message code="financialYear.earningsAccount"/></label><select class="aws-control" id="earnings-account" name="earningsAccount"><option value=""></option><c:forEach items="${accounts}" var="a"><option value="${a.id}" ${earningsAccount==a.id?'selected':''}><c:out value="${a.code} · ${a.name}"/></option></c:forEach></select></div></c:if>
                <button class="app-btn btn-primary" type="submit"><spring:message code="financialYear.action.OPEN"/></button>
            </form>
        </details>
    </sec:authorize>
</div>
<%@ include file="../../fragments/footer.jspf" %>
