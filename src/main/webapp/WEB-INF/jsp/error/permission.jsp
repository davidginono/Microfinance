<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ include file="../fragments/header.jspf" %>
<%@ include file="../fragments/sidebar.jspf" %>
<section class="console-message workspace-permission-notice" role="alert" data-message-type="error"
         data-workspace-denial="MISSING_PERMISSION">
    <h1 class="workspace-permission-title"><c:out value="${errorTitle}" /></h1>
    <span data-permission-message><c:out value="${errorSummary}" /></span>
    <span><spring:message code="workspace.access.permissionHelp" /></span>
</section>
<%@ include file="../fragments/footer.jspf" %>
