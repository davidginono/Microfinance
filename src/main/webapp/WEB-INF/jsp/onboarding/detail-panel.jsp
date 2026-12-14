<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ taglib prefix="spring" uri="http://www.springframework.org/tags" %>
<%@ taglib prefix="sec" uri="http://www.springframework.org/security/tags" %>
<%@ taglib prefix="appTime" uri="https://sacco.local/tags/time" %>
<spring:htmlEscape defaultHtmlEscape="true"/>
<div class="kyc-detail-group" data-client-panel-content="${loadedPanel}">
<c:choose><c:when test="${loadedPanel=='client-documents'}">
    <%@ include file="documents.jspf" %>
</c:when><c:otherwise>
    <c:forEach items="${decisions}" var="decision"><section class="erp-resource-section"><h2><spring:message code="kyc.field.decision"/></h2><dl class="erp-detail-facts">
        <div><dt><spring:message code="kyc.field.state"/></dt><dd><c:set var="onboardingStatusState" value="${decision.kind}"/><%@ include file="status.jspf" %></dd></div>
        <c:forEach items="${historical ? ['reason','clientMessage','screening','screeningReference','checkedOn','reviewDue','policyReference'] : ['reason','clientMessage','checkedOn']}" var="field"><div><dt><spring:message code="kyc.field.${field}"/></dt><dd><c:choose><c:when test="${field=='screening'}"><spring:message code="kyc.screening.${decision.screening}"/></c:when><c:otherwise><c:out value="${decision[field]}"/></c:otherwise></c:choose></dd></div></c:forEach>
        <div><dt><spring:message code="kyc.recordedBy"/></dt><dd><c:out value="${decision.actorName}"/> &#183; <c:out value="${appTime:display(decision.recordedAt)}"/></dd></div>
    </dl></section></c:forEach>
<section class="erp-resource-section"><h2><spring:message code="kyc.history"/></h2>
    <c:forEach items="${history.rows}" var="entry"><p><a class="resource-table-id-link" href="<c:url value='/finance/clients/onboarding/${clientId}/versions/${entry.sequence}'/>"><spring:message code="kyc.version"/> <c:out value="${entry.sequence}"/></a> &#183; <c:set var="onboardingStatusState" value="${entry.result}"/><%@ include file="status.jspf" %> &#183; <c:out value="${entry.actor}"/> &#183; <c:out value="${appTime:display(entry.recordedAt)}"/></p></c:forEach>
    <c:if test="${history.page>0}"><a data-history-page href="?detailTab=client-history&amp;page=${history.page-1}"><spring:message code="common.previous"/></a></c:if>
    <c:if test="${history.hasNext}"><a data-history-page href="?detailTab=client-history&amp;page=${history.page+1}"><spring:message code="common.next"/></a></c:if>
</section>
</c:otherwise></c:choose>
</div>
