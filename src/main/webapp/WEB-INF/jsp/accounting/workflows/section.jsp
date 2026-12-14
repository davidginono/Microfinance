<%@ include file="head.jspf" %>
<nav class="erp-page-path" aria-label="<spring:message code='common.breadcrumb'/>">
    <a href="${workflowRoot}"><spring:message code="workflows.title"/></a><span aria-hidden="true">›</span>
    <span aria-current="page"><spring:message code="workflows.area.${area}"/></span>
</nav>
<%@ include file="../../fragments/alerts.jspf" %>
<div class="accounting-workspace">
    <h1 class="erp-page-title"><spring:message code="workflows.area.${area}"/></h1>
    <c:choose><c:when test="${area=='ACCOUNTS' or area=='YEAR_CLOSE'}"><p><spring:message code="workflows.institution"/></p></c:when>
        <c:otherwise><p><spring:message code="workflows.branch"/> · <c:out value="${branch}"/></p></c:otherwise></c:choose>
    <c:if test="${not empty error}"><div class="console-message" data-message-type="error" role="alert"><spring:message code="${error}" text="${error}"/></div></c:if>
    <c:choose>
        <c:when test="${area=='LOANS' or area=='PENALTIES'}"><%@ include file="product.jspf" %></c:when>
        <c:otherwise><%@ include file="rule.jspf" %></c:otherwise>
    </c:choose>
</div>
<%@ include file="../../fragments/footer.jspf" %>
