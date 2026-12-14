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
                       data-print-action="${format eq 'print'}"><report:reportExport format="${format}" /></a>
                </c:forEach>
            </sec:authorize>
        </div>
    </div>
    <sec:authorize access="@access.has(principal,'LOAN_PENALTIES_VIEW')" var="canOpenPenalty" />
    <section class="erp-table-wrap management-preview" data-aws-no-titlebar="true">
        <div class="management-canvas management-canvas--reference" role="region" aria-labelledby="stoppage-document-title" tabindex="0">
            <article class="reference-document">
                <header>
                    <h2 id="stoppage-document-title"><spring:message code="penalty.report" /></h2>
                    <p><c:out value="${report.institution}" /> &middot; <c:out value="${report.branch}" /></p>
                    <p><spring:message code="management.period" /> &middot; ${appTime:date(filter.from)} &mdash; ${appTime:date(filter.through)}</p>
                    <c:forEach items="${['client','product','staff']}" var="field">
                        <c:if test="${not empty filter[field]}">
                            <p><spring:message code="penalty.${field eq 'staff' ? 'stoppedBy' : field}" /> &middot; <c:out value="${filter[field]}" /></p>
                        </c:if>
                    </c:forEach>
                    <p><spring:message code="penalty.state" /> &middot; <spring:message code="penalty.state.${filter.state}" /></p>
                    <p class="reference-stamp"><spring:message code="penalty.cutoff" /> &middot; ${appTime:display(filter.cutoff)}</p>
                </header>
                <dl class="erp-detail-facts">
                    <div><dt><spring:message code="penalty.stopped" /></dt><dd>${report.stopped}</dd></div>
                    <div><dt><spring:message code="penalty.resumed" /></dt><dd>${report.resumed}</dd></div>
                    <div><dt><spring:message code="penalty.open" /></dt><dd>${report.open}</dd></div>
                </dl>
                <table data-table-sort-mode="none" data-table-sort-reason="document" class="reference-table">
                    <thead><tr>
                        <c:forEach items="${['loan','client','product','stoppedOn','stoppedBy','reason','evidence','resumedOn','requestedBy','resumeReason','verifiedBy','duration']}" var="column">
                            <th scope="col"><spring:message code="penalty.${column}" /></th>
                        </c:forEach>
                    </tr></thead>
                    <tbody>
                    <c:forEach items="${report.rows}" var="row">
                        <tr>
                            <td>
                                <c:choose>
                                    <c:when test="${canOpenPenalty}"><a class="resource-table-id-link" href="<c:url value='/finance/overdue-penalties/${row.loan}' />"><c:out value="${row.number}" /></a></c:when>
                                    <c:otherwise><c:out value="${row.number}" /></c:otherwise>
                                </c:choose>
                            </td>
                            <td><c:out value="${row.client}" /></td>
                            <td><c:out value="${row.product}" /></td>
                            <td>${appTime:date(row.stopped)}</td>
                            <td><c:out value="${row.stoppedBy}" /></td>
                            <td><c:out value="${row.reason}" /></td>
                            <td><c:out value="${row.reference}" /></td>
                            <td><c:choose><c:when test="${not empty row.resumed}">${appTime:date(row.resumed)}</c:when><c:otherwise><spring:message code="penalty.open" /></c:otherwise></c:choose></td>
                            <td><c:out value="${row.requestedBy}" /></td>
                            <td><c:out value="${row.resumeReason}" /></td>
                            <td><c:out value="${row.verifiedBy}" /></td>
                            <td>${row.days}</td>
                        </tr>
                    </c:forEach>
                    <c:if test="${empty report.rows}"><tr><td colspan="12"><spring:message code="report.noMatches" /></td></tr></c:if>
                    </tbody>
                </table>
            </article>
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
