<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="spring" uri="http://www.springframework.org/tags" %>
<%@ include file="../../fragments/header.jspf" %>
<%@ include file="../../fragments/sidebar.jspf" %>
<nav class="erp-page-path"><span aria-current="page"><spring:message code="accounting.actionFailed" /></span></nav>
<div class="erp-panel" role="alert"><p><spring:message code="${managementError}" /></p></div>
<%@ include file="../../fragments/footer.jspf" %>
