<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="appTime" uri="https://sacco.local/tags/time" %>
<%@ include file="../loans/support.jspf" %>
<c:set var="base" value="/finance/overdue-penalties" />
<c:set var="reportPath" value="/reports/financial/operations/penalty-stoppage" />
<div class="accounting-workspace">
    <section class="erp-table-wrap" data-resource-table="penalty-stoppage" data-table-workspace data-aws-table-region>
        <div class="app-table-titlebar voucher-toolbar">
            <h2 class="erp-panel-title" data-workspace-title><spring:message code="penalty.report" /></h2>
            <c:if test="${not empty report}">
                <sec:authorize access="@access.has(principal,'FINANCIAL_REPORTS_EXPORT')">
                    <div class="accounting-actions">
                        <button class="app-btn btn-neutral" form="stoppageQuery" formaction="<c:url value='${reportPath}/pdf' />"><spring:message code="voucher.pdf" /></button>
                        <button class="app-btn btn-neutral" form="stoppageQuery" formtarget="_blank" formaction="<c:url value='${reportPath}/print' />"><spring:message code="common.print" /></button>
                    </div>
                </sec:authorize>
            </c:if>
        </div>
        <form class="voucher-filters" method="get">
            <label><spring:message code="voucher.from" /><input class="aws-control" type="date" name="from" value="${filter.from}" required /></label>
            <label><spring:message code="voucher.through" /><input class="aws-control" type="date" name="through" value="${filter.through}" required /></label>
            <c:forEach items="${['client','product','staff']}" var="key">
                <label><spring:message code="penalty.${key eq 'staff' ? 'stoppedBy' : key}" /><input name="${key}" class="aws-control" value="<c:out value='${filter[key]}' />" maxlength="100" /></label>
            </c:forEach>
            <label><spring:message code="penalty.state" /><select name="state" class="aws-control">
                <c:forEach items="${['ALL','STOPPED','RESUMED']}" var="key"><option value="${key}" ${filter.state eq key ? 'selected' : ''}><spring:message code="penalty.state.${key}" /></option></c:forEach>
            </select></label>
            <button class="app-btn btn-launch"><spring:message code="common.search" /></button>
        </form>
        <c:if test="${not empty problem}"><p role="alert" class="erp-field-error"><spring:message code="${problem}" /></p></c:if>
        <c:if test="${not empty report}">
            <form id="stoppageQuery" data-table-command action="<c:url value='${reportPath}' />" method="get">
                <c:forEach items="${['from','through','client','product','staff','state','cutoff']}" var="key"><input type="hidden" name="${key}" value="<c:out value='${filter[key]}' />" /></c:forEach>
            </form>
            <div class="erp-panel-body">
                <dl class="erp-detail-facts">
                    <div><dt><spring:message code="penalty.stopped" /></dt><dd>${report.stopped}</dd></div>
                    <div><dt><spring:message code="penalty.resumed" /></dt><dd>${report.resumed}</dd></div>
                    <div><dt><spring:message code="penalty.open" /></dt><dd>${report.open}</dd></div>
                    <div><dt><spring:message code="penalty.cutoff" /></dt><dd>${appTime:display(filter.cutoff)}</dd></div>
                </dl>
            </div>
            <sec:authorize access="@access.has(principal,'LOAN_PENALTIES_VIEW')" var="canOpenPenalty" />
            <div class="erp-table-scroll"><table class="erp-table" data-table-sort-mode="none" data-table-sort-reason="evidence-history"><thead><tr>
                <th><spring:message code="penalty.loan" /></th><th><spring:message code="penalty.client" /></th><th><spring:message code="penalty.product" /></th><th><spring:message code="penalty.stoppedOn" /></th><th><spring:message code="penalty.stoppedBy" /></th><th><spring:message code="penalty.reason" /></th><th><spring:message code="penalty.evidence" /></th><th><spring:message code="penalty.resumedOn" /></th><th><spring:message code="penalty.requestedBy" /></th><th><spring:message code="penalty.resumeReason" /></th><th><spring:message code="penalty.verifiedBy" /></th><th><spring:message code="penalty.duration" /></th>
            </tr></thead><tbody>
                <c:forEach items="${report.rows}" var="row"><tr>
                    <td><c:choose><c:when test="${canOpenPenalty}"><a class="resource-table-id-link" href="<c:url value='${base}/${row.loan}' />"><c:out value="${row.number}" /></a></c:when><c:otherwise><c:out value="${row.number}" /></c:otherwise></c:choose></td>
                    <td><c:out value="${row.client}" /></td><td><c:out value="${row.product}" /></td><td>${appTime:display(row.stopped)}</td>
                    <td><c:out value="${row.stoppedBy}" /></td><td><c:out value="${row.reason}" /></td><td><c:out value="${row.reference}" /></td>
                    <td><c:choose><c:when test="${not empty row.resumed}">${appTime:display(row.resumed)}</c:when><c:otherwise><spring:message code="penalty.open" /></c:otherwise></c:choose></td>
                    <td><c:out value="${row.requestedBy}" /></td><td><c:out value="${row.resumeReason}" /></td><td><c:out value="${row.verifiedBy}" /></td><td>${row.days}</td>
                </tr></c:forEach>
                <c:if test="${empty report.rows}"><tr><td colspan="12"><spring:message code="voucher.noMatches" /></td></tr></c:if>
            </tbody></table></div>
            <div data-table-pagination data-page="${filter.page}" class="voucher-pagination">
                <spring:message code="voucher.page" /> ${filter.page+1}
                <div class="accounting-actions">
                    <button class="app-btn btn-neutral" form="stoppageQuery" name="page" value="${filter.page-1}" ${filter.page eq 0 ? 'disabled' : ''}><spring:message code="common.previous" /></button>
                    <button class="app-btn btn-neutral" form="stoppageQuery" name="page" value="${filter.page+1}" ${report.more ? '' : 'disabled'}><spring:message code="common.next" /></button>
                </div>
            </div>
        </c:if>
    </section>
</div>
<%@ include file="../../fragments/footer.jspf" %>
