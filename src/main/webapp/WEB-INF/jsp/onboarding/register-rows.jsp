<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ taglib prefix="spring" uri="http://www.springframework.org/tags" %>
<spring:htmlEscape defaultHtmlEscape="true"/>
<c:url value="/finance/clients/onboarding" var="registerUrl"/>
<div data-resource-table="client-onboarding" data-table-sort="<c:out value='${sort}'/>">
    <%@ include file="register-table.jspf" %>
</div>
