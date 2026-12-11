<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ include file="../loans/support.jspf" %>
<div class="accounting-workspace" data-penalty-tabs data-load-error="<spring:message code='table.loadError' />">
    <div class="console-detail-tabs" role="tablist" aria-label="<spring:message code='penalty.title' />">
        <c:forEach items="${['ELIGIBLE','REVIEW','POSTED','STOPPED']}" var="key">
            <c:url value="/finance/overdue-penalties" var="tabUrl"><c:param name="tab" value="${key}" /></c:url>
            <a id="penalty-tab-${key}" role="tab" data-tab="${key}" aria-selected="${tab eq key}"
               aria-controls="penalty-register-panel" href="<c:out value='${tabUrl}' />" data-no-page-preloader="true"><spring:message code="penalty.tab.${key}" /></a>
        </c:forEach>
    </div>
    <div id="penalty-register-panel" class="min-w-0" role="tabpanel" tabindex="0" aria-labelledby="penalty-tab-${tab}" data-ui-loading-region>
        <jsp:include page="register-section.jsp" />
    </div>
</div>
<script src="<c:url value='/js/penalty-tabs.js' />" defer></script>
<%@ include file="../../fragments/footer.jspf" %>
