<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="report" tagdir="/WEB-INF/tags" %>
<%@ include file="report-support.jspf" %>
<div class="accounting-workspace management-workspace">
    <div class="erp-page-header erp-detail-header" data-aws-page-header>
        <h1 class="erp-page-title"><spring:message code="penalty.report" /></h1>
        <div class="report-page-actions" data-aws-action-pin="true">
            <a class="app-btn btn-neutral" href="<c:out value='${reportUrl}${parametersQuery}' />"><spring:message code="management.editParameters" /></a>
            <sec:authorize access="@access.has(principal,'FINANCIAL_REPORTS_EXPORT')">
                <c:forEach items="${['print','pdf']}" var="format">
                    <a class="app-btn btn-neutral" href="<c:out value='${reportUrl}/${format}${snapshotQuery}' />"
                       data-print-action="${format eq 'print'}" data-download-action="${format eq 'pdf'}"><report:reportExport format="${format}" /></a>
                </c:forEach>
            </sec:authorize>
        </div>
    </div>
    <sec:authorize access="@access.has(principal,'LOAN_PENALTIES_VIEW')" var="canOpenPenalty" />
    <section class="erp-table-wrap management-preview" data-aws-no-titlebar="true">
        <div class="management-canvas management-canvas--reference">
            <%@ include file="report-document.jspf" %>
        </div>
        <nav class="management-pager accounting-actions" aria-label="<spring:message code='table.pagination' />">
            <span><spring:message code="management.page" arguments="${filter.page+1}" /></span>
            <c:forEach items="${['previous','next']}" var="move">
                <c:if test="${move eq 'previous' ? filter.page gt 0 : report.more}">
                    <c:set var="targetPage" value="${filter.page + (move eq 'previous' ? -1 : 1)}" />
                    <a class="app-btn btn-neutral" href="<c:out value='${reportUrl}${snapshotQuery}&run=true&page=${targetPage}' />"><spring:message code="common.${move}" /></a>
                </c:if>
            </c:forEach>
        </nav>
    </section>
</div>
<%@ include file="../../fragments/footer.jspf" %>
