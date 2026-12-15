<%@ page pageEncoding="UTF-8" %>
<%@ include file="head.jspf" %>
<link rel="stylesheet" href="<c:url value='/css/workflow-settings.css'/>"/>
<nav class="erp-page-path" aria-label="<spring:message code='common.breadcrumb'/>">
    <a href="${workflowRoot}"><spring:message code="workflows.title"/></a><span aria-hidden="true">&#8250;</span>
    <span aria-current="page"><spring:message code="workflows.area.${area}"/></span>
</nav>
<c:if test="${not empty error}"><spring:message code="${error}" text="${error}" var="error" htmlEscape="false"/></c:if>
<%@ include file="../../fragments/alerts.jspf" %>
<c:if test="${not empty editNotice}">
    <section class="console-message workspace-permission-notice" role="alert" data-message-type="error">
        <h2 class="workspace-permission-title"><c:out value="${editNotice.title}"/></h2>
        <span data-permission-message><c:out value="${editNotice.message}"/></span>
        <span><spring:message code="workspace.access.permissionHelp"/></span>
    </section>
</c:if>
<div class="accounting-workspace accounting-create-workspace workflow-settings">
    <h1 class="erp-page-title"><spring:message code="workflows.area.${area}"/></h1>
    <c:choose>
        <c:when test="${area=='PENALTIES'}"><%@ include file="product.jspf" %></c:when>
        <c:otherwise><%@ include file="rule.jspf" %></c:otherwise>
    </c:choose>
</div>
<script src="<c:url value='/js/workflow-settings.js'/>" defer></script>
<%@ include file="../../fragments/footer.jspf" %>
