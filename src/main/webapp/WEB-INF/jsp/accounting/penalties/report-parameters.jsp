<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="form" uri="http://www.springframework.org/tags/form" %>
<%@ include file="report-support.jspf" %>
<div class="accounting-workspace management-workspace">
    <div class="erp-page-header erp-detail-header" data-aws-page-header>
        <h1 class="erp-page-title"><spring:message code="penalty.report" /></h1>
    </div>
    <form:form class="management-report-form" method="get" action="${reportUrl}" modelAttribute="filter">
        <input type="hidden" name="run" value="true" />
        <section class="erp-panel management-parameters">
            <div class="erp-panel-header"><h2 class="erp-panel-title"><spring:message code="management.parameters" /></h2></div>
            <c:if test="${not empty problem}"><p class="coa-error" role="alert" tabindex="-1"><spring:message code="${problem}" /></p></c:if>
            <div class="management-filter-grid">
                <label><spring:message code="report.startDate" /><form:input path="from" type="date" cssClass="aws-control" required="required" /></label>
                <label><spring:message code="report.endDate" /><form:input path="through" type="date" cssClass="aws-control" required="required" /></label>
                <label><spring:message code="penalty.client" /><form:input path="client" cssClass="aws-control" maxlength="100" /></label>
                <label><spring:message code="penalty.product" /><form:input path="product" cssClass="aws-control" maxlength="100" /></label>
                <label><spring:message code="penalty.stoppedBy" /><form:input path="staff" cssClass="aws-control" maxlength="100" /></label>
                <label><spring:message code="penalty.state" />
                    <form:select path="state" cssClass="aws-control">
                        <c:forEach items="${['ALL','STOPPED','RESUMED']}" var="state">
                            <spring:message code="penalty.state.${state}" var="stateLabel" />
                            <form:option value="${state}" label="${stateLabel}" />
                        </c:forEach>
                    </form:select>
                </label>
            </div>
        </section>
        <div class="accounting-actions accounting-form-actions report-form-actions">
            <button class="app-btn btn-launch" type="submit"><spring:message code="management.run" /></button>
        </div>
    </form:form>
</div>
<%@ include file="../../fragments/footer.jspf" %>
