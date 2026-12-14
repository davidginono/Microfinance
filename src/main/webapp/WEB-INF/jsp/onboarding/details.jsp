<%@ include file="head.jspf" %>
<div class="accounting-workspace" data-resource-details-page data-detail-default="${empty loadedPanel ? 'client-profile' : loadedPanel}" data-client-details>
<nav class="erp-page-path" aria-label="<spring:message code='common.breadcrumb'/>"><a class="erp-page-path__link" href="<c:url value='/finance/clients/onboarding'/>"><spring:message code="kyc.title"/></a><span aria-hidden="true">&#8250;</span><span aria-current="page"><spring:message code="kyc.details"/></span></nav>
<%@ include file="../fragments/alerts.jspf" %>
<div class="erp-page-header erp-detail-header" data-aws-page-header>
<h1 class="erp-page-title"><spring:message code="kyc.details"/></h1>
<c:if test="${not historical}"><details class="page-action-menu" data-page-action-menu data-aws-action-pin="true">
        <summary class="app-btn btn-neutral"><spring:message code="common.actions" /></summary>
        <div class="page-action-options">
    <c:if test="${empty exitState}"><sec:authorize access="@access.has(principal,'LOAN_RECORDING_CREATE')"><a href="<c:url value='/finance/loan-records/new'><c:param name='clientId' value='${client.id}'/></c:url>"><spring:message code="applications.create"/></a></sec:authorize></c:if>
    <sec:authorize access="@access.has(principal,'CLIENT_ONBOARDING_UPDATE')"><a href="<c:url value='/finance/clients/onboarding/${client.id}/edit'/>"><spring:message code="kyc.edit"/></a><c:if test="${client.state=='DRAFT' or client.state=='RECORDED'}"><a href="<c:url value='/finance/clients/onboarding/${client.id}/documents/new'/>"><spring:message code="kyc.addDocument"/></a></c:if></sec:authorize>
    <a href="<c:url value='/finance/clients/onboarding/${client.id}/exit'/>"><spring:message code="clientExit.title"/></a>
</div></details></c:if>
</div>
<c:if test="${duplicate}"><p class="console-message" data-message-type="warning" role="status"><spring:message code="kyc.error.duplicate"/></p></c:if>
<%@ include file="facts.jspf" %>
<c:if test="${not empty exitState}"><p><spring:message code="clientExit.title"/> · <spring:message code="kyc.clientStatus.${exitState}"/></p></c:if>

    <div id="client-profile" class="kyc-detail-group" data-detail-panel>
    <h2 class="sr-only"><spring:message code="kyc.tab.profile"/></h2>
    <c:if test="${empty revision}"><p><spring:message code="kyc.noRecordedProfile"/></p></c:if>
    <c:if test="${not empty revision}">
    <%@ include file="profile.jspf" %>
    <c:set var="profileValues" value="${revision.profile}"/>
    <c:set var="profileSections" value="${['bio','contact','spouse']}"/>
    <%@ include file="profile-details.jspf" %>
    </c:if>
    </div>
<c:if test="${not empty revision}">
    <div id="client-business" class="kyc-detail-group" data-detail-panel>
    <h2 class="sr-only"><spring:message code="kyc.tab.business"/></h2>
    <c:set var="profileSections" value="${['business','bank']}"/>
    <%@ include file="profile-details.jspf" %>
    </div>
    <div id="client-documents" data-detail-panel>
        <h2 class="sr-only"><spring:message code="kyc.documents"/></h2>
        <div data-client-panel data-ui-loading-region data-loading="<spring:message code='kyc.loadingDocuments'/>" data-load-error="<spring:message code='kyc.documentsLoadError'/>">
            <c:choose><c:when test="${loadedPanel=='client-documents'}"><jsp:include page="detail-panel.jsp"/></c:when>
                <c:otherwise><noscript><a href="?detailTab=client-documents"><spring:message code="kyc.documents"/></a></noscript></c:otherwise></c:choose>
        </div>
    </div>
</c:if>
<div id="client-history" data-detail-panel>
    <h2 class="sr-only"><spring:message code="kyc.history"/></h2>
    <div data-client-panel data-ui-loading-region data-loading="<spring:message code='kyc.loadingHistory'/>" data-load-error="<spring:message code='kyc.historyLoadError'/>">
        <c:choose><c:when test="${loadedPanel=='client-history'}"><jsp:include page="detail-panel.jsp"/></c:when>
            <c:otherwise><noscript><a href="?detailTab=client-history"><spring:message code="kyc.history"/></a></noscript></c:otherwise></c:choose>
    </div>
</div>
</div>
<script src="<c:url value='/js/client-details.js'/>" defer></script>
<%@ include file="../fragments/footer.jspf" %>
