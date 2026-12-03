<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ taglib prefix="fmt" uri="jakarta.tags.fmt" %>
<%@ taglib prefix="spring" uri="http://www.springframework.org/tags" %>
<c:set var="target" value="${preview.target}" />
<c:set var="evidence" value="${preview.evidence}" />
<c:set var="review" value="${target.review}" />
<section data-review-confirmation-content>
    <input type="hidden" name="request" value="${review.request.id}" />
    <input type="hidden" name="step" value="${review.step}" />
    <input type="hidden" name="key" value="${commandKey}" />
    <p><strong><c:out value="${target.loan.number}" /> · <c:out value="${target.loan.clientName}" /></strong></p>
    <p><spring:message code="userGroup.${review.steps[review.step].group}" /> ·
        <spring:message code="office.reviewStep"><spring:argument value="${review.step+1}" /></spring:message>
    </p>
    <p><spring:message code="recording.recordedBy" /> <c:out value="${review.request.submittedBy}" /></p>
    <%@ include file="loan-review-terms.jspf" %>
    <c:if test="${not empty target.memberGroup}">
        <h3><c:out value="${target.memberGroup.groupName}" /></h3>
        <p><spring:message code="office.reviewWholeGroup" /></p>
        <%@ include file="loan-review-member-table.jspf" %>
    </c:if>
    <c:if test="${not empty evidence.sharedGroup}">
        <h3><spring:message code="group.members" /></h3>
        <ul><c:forEach items="${evidence.sharedGroup.borrowers}" var="borrower"><li><c:out value="${borrower.name}" /></li></c:forEach></ul>
    </c:if>
</section>
