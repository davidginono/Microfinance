<%@ include file="head.jspf" %>
<c:url var="clientsUrl" value="/finance/clients/onboarding"/>
<c:url var="importUrl" value="/finance/clients/onboarding/import"/>
<nav class="erp-page-path" aria-label="<spring:message code='common.breadcrumb'/>">
    <a class="erp-page-path__link" href="${clientsUrl}"><spring:message code="kyc.title"/></a>
    <span aria-hidden="true">&#8250;</span><span aria-current="page"><spring:message code="clientImport.title"/></span>
</nav>
<div class="accounting-workspace accounting-create" data-resource-form-page>
    <div class="erp-page-header"><h1 class="erp-page-title"><spring:message code="clientImport.title"/></h1></div>
    <c:if test="${not empty importError}">
        <div class="console-message" data-message-type="error" role="alert"><spring:message code="${importError}"/></div>
    </c:if>
    <c:if test="${empty batch.id}">
        <form method="post" enctype="multipart/form-data" action="${importUrl}" id="client-import-upload" data-workspace-submit="preview">
            <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}"/>
            <section class="erp-resource-section">
                <h2><spring:message code="clientImport.workbook"/></h2>
                <a class="app-btn btn-neutral" href="${importUrl}/template.xlsx" download><spring:message code="clientImport.template"/></a>
                <p id="import-file-help"><spring:message code="clientImport.fileHelp"/></p>
                <label class="kyc-field"><span><spring:message code="clientImport.file"/></span>
                    <input class="aws-control" type="file" name="file" accept=".xlsx" aria-describedby="import-file-help" required/>
                </label>
            </section>
            <div class="accounting-actions accounting-form-actions">
                <c:if test="${not empty latest}"><a class="app-btn btn-neutral" href="${importUrl}/${latest}"><spring:message code="clientImport.latest"/></a></c:if>
                <button class="app-btn btn-launch" type="submit"><spring:message code="clientImport.check"/></button>
            </div>
        </form>
    </c:if>
    <c:if test="${not empty batch}">
        <section class="erp-table-wrap" data-resource-table="client-import-preview" data-table-selection="none">
            <h2><spring:message code="clientImport.rows"/></h2>
            <p role="status"><spring:message code="clientImport.counts"><spring:argument value="${batch.getReady()}"/><spring:argument value="${batch.getCreated()}"/><spring:argument value="${batch.getProblems()}"/></spring:message></p>
            <div class="erp-table-scroll"><table class="erp-table" data-table-sort-mode="none" data-table-sort-reason="workbook-order">
                <thead><tr><th scope="col"><spring:message code="clientImport.row"/></th>
                    <c:forEach items="${columns}" var="column"><th scope="col"><spring:message code="${column.label}"/></th></c:forEach>
                    <th scope="col"><spring:message code="common.status"/></th></tr></thead>
                <tbody><c:forEach items="${batch.rows}" var="row"><tr>
                    <th scope="row">${row.number}</th>
                    <c:forEach items="${row.cells}" var="cell"><td><c:out value="${cell}"/></td></c:forEach>
                    <td><c:choose>
                        <c:when test="${not empty row.issues}"><c:forEach items="${row.issues}" var="issue">
                            <div><strong><spring:message code="${issue.column.label}"/></strong> &ndash; <spring:message code="${issue.message}" arguments="${issue.otherRow}"/></div>
                        </c:forEach></c:when>
                        <c:when test="${row.created}"><spring:message code="clientImport.created"/></c:when>
                        <c:otherwise><spring:message code="clientImport.ready"/></c:otherwise>
                    </c:choose></td>
                </tr></c:forEach></tbody>
            </table></div>
        </section>
        <c:if test="${not empty batch.id}">
            <form class="accounting-actions accounting-form-actions" action="${importUrl}/${batch.id}" method="post"
                  id="client-import-confirm" data-workspace-submit="tracked">
                <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}"/>
                <a class="app-btn btn-neutral" href="${importUrl}"><spring:message code="clientImport.another"/></a>
                <c:if test="${batch.getReady() gt 0}"><button class="app-btn btn-launch" type="submit"><spring:message code="clientImport.confirm" arguments="${batch.getReady()}"/></button></c:if>
            </form>
        </c:if>
    </c:if>
</div>
<%@ include file="../fragments/footer.jspf" %>
