<%@ page pageEncoding="UTF-8" %>
<%@ include file="head.jspf" %>
<nav class="erp-page-path" aria-label="<spring:message code='common.breadcrumb'/>"><span aria-current="page"><spring:message code="workflows.title"/></span></nav>
<%@ include file="../../fragments/alerts.jspf" %>
<div class="accounting-workspace">
    <section class="erp-table-wrap" data-resource-table="approval-workflows" data-table-workspace>
        <h2 data-workspace-title><spring:message code="workflows.title"/></h2>
        <div class="erp-table-scroll"><table data-table-sort-mode="local" class="erp-table"><thead><tr>
            <th scope="col"><spring:message code="workflows.workflow"/></th><th scope="col"><spring:message code="workflows.applies"/></th>
        </tr></thead><tbody><c:forEach items="${areas}" var="item"><tr>
            <td><a class="resource-table-id-link" href="${workflowRoot}/${item}"><spring:message code="workflows.area.${item}"/></a></td>
            <td><spring:message code="${item=='ACCOUNTS'?'workflows.whole':(item=='YEAR_CLOSE'?'workflows.year':(item=='PENALTIES'?'workflows.branchProduct':'workflows.branch'))}"/></td>
        </tr></c:forEach></tbody></table></div>
    </section>
</div>
<%@ include file="../../fragments/footer.jspf" %>
