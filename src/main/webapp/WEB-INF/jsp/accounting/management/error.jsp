<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="spring" uri="http://www.springframework.org/tags" %>
<%@ include file="../../fragments/header.jspf" %>
<%@ include file="../../fragments/sidebar.jspf" %>
<nav class="erp-page-path"><span aria-current="page"><spring:message code="accounting.actionFailed" /></span></nav>
<div class="erp-page-header" data-aws-page-header><h1 class="erp-page-title"><spring:message code="accounting.actionFailed" /></h1></div>
<p role="alert"><spring:message code="${managementError}" /></p>
<%@ include file="../../fragments/footer.jspf" %>
