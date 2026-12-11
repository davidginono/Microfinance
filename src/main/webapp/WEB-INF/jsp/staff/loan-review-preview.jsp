<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ taglib prefix="fmt" uri="jakarta.tags.fmt" %>
<%@ taglib prefix="spring" uri="http://www.springframework.org/tags" %>
<%@ taglib prefix="appTime" uri="https://sacco.local/tags/time" %>
<c:set var="target" value="${preview.target}" />
<c:set var="evidence" value="${preview.evidence}" />
<c:set var="application" value="${evidence.application}" />
<spring:message code="recording.reviewUnavailable" var="unavailable" />
<div class="office-review-evidence" data-split-content data-split-sections>
    <p data-split-identity><c:out value="${target.loan.number}" /> · <c:out value="${target.loan.clientName}" /></p>

    <section>
        <h3><spring:message code="office.reviewTerms" /></h3>
        <p><spring:message code="recording.recordedBy" /> <c:out value="${target.review.request.submittedBy}" /></p>
    <%@ include file="loan-review-terms.jspf" %>
        <c:if test="${not empty evidence.fees}">
            <ul><c:forEach items="${evidence.fees}" var="fee"><li>
                <spring:message code="charges.kind.${fee.kind}" /> · TZS <fmt:formatNumber value="${fee.amount}" minFractionDigits="2" maxFractionDigits="2" />
                · <spring:message code="office.reviewFee.${fee.collection}" />
            </li></c:forEach></ul>
        </c:if>
    </section>

    <section>
        <h3><spring:message code="recording.reviewFinances" /></h3>
        <dl class="erp-detail-facts">
            <div><dt><spring:message code="recording.income" /> (TZS)</dt><dd><c:out value="${evidence.income}" default="${unavailable}" /></dd></div>
            <c:if test="${empty evidence.sharedGroup}">
                <div><dt><spring:message code="recording.reviewExpenses" /> (TZS)</dt><dd><c:out value="${application.clientProfile.monthlyExpenses}" default="${unavailable}" /></dd></div>
                <div><dt><spring:message code="recording.reviewOutsideDebt" /> (TZS)</dt><dd><c:out value="${application.clientProfile.monthlyDebtRepayments}" default="${unavailable}" /></dd></div>
            </c:if>
            <div><dt><spring:message code="recording.reviewRecordedDebt" /> (TZS)</dt><dd><c:out value="${evidence.recordedDebt}" default="${unavailable}" /></dd></div>
            <div><dt><spring:message code="office.reviewBasis" /></dt><dd><spring:message code="recording.source.${evidence.source}" text="${unavailable}" /></dd></div>
        </dl>
        <c:if test="${empty evidence.sharedGroup and not empty application.clientProfile.revisionId}"><p><spring:message code="office.reviewProfileBasis" /></p></c:if>
    </section>

    <c:if test="${not empty target.memberGroup}">
        <section>
            <h3><c:out value="${target.memberGroup.groupName}" /></h3>
            <p><spring:message code="office.reviewWholeGroup" /></p>
            <%@ include file="loan-review-member-table.jspf" %>
        </section>
    </c:if>
    <c:if test="${not empty evidence.sharedGroup}">
        <section>
            <h3><spring:message code="group.members" /></h3>
            <div class="erp-table-scroll office-review-evidence-table" role="region" tabindex="0" aria-label="<spring:message code='group.members' />">
                <table class="erp-table" data-table-sort-mode="none" data-table-sort-reason="recorded-roster">
                    <thead><tr><th scope="col"><spring:message code="simpleGroup.clientNumber" /></th><th scope="col"><spring:message code="office.name" /></th>
                        <th scope="col"><spring:message code="recording.income" /> (TZS)</th><th scope="col"><spring:message code="recording.reviewExpenses" /> (TZS)</th>
                        <th scope="col"><spring:message code="recording.reviewOutsideDebt" /> (TZS)</th><th scope="col"><spring:message code="recording.reviewRecordedDebt" /> (TZS)</th>
                        <th scope="col"><spring:message code="office.reviewBasis" /></th><th scope="col"><spring:message code="simpleGroup.signedOn" /></th></tr></thead>
                    <tbody><c:forEach items="${evidence.sharedGroup.borrowers}" var="borrower"><tr>
                        <td><c:out value="${borrower.number}" /></td><td><c:out value="${borrower.name}" /></td>
                        <td><c:out value="${borrower.income}" default="${unavailable}" /></td><td><c:out value="${borrower.expenses}" default="${unavailable}" /></td>
                        <td><c:out value="${borrower.outsideDebt}" default="${unavailable}" /></td><td><c:out value="${borrower.recordedDebt}" default="${unavailable}" /></td>
                        <td><c:out value="${borrower.evidence}" default="${unavailable}" /></td>
                        <td>${empty borrower.signedOn ? '—' : appTime:display(borrower.signedOn)}</td>
                    </tr></c:forEach></tbody>
                </table>
            </div>
        </section>
    </c:if>

    <section>
        <h3><spring:message code="applications.guarantors" /></h3>
        <c:choose><c:when test="${empty application.guarantors}"><p><spring:message code="office.reviewNoneRecorded" /></p></c:when>
        <c:otherwise><ul><c:forEach items="${application.guarantors}" var="guarantor"><li>
            <strong><c:out value="${not empty guarantor.fullName ? guarantor.fullName : evidence.guarantorNames[guarantor.clientId]}" default="${unavailable}" /></strong>
            <c:if test="${not empty guarantor.guaranteeBudget}"> · TZS <fmt:formatNumber value="${guarantor.guaranteeBudget}" minFractionDigits="2" maxFractionDigits="2" /></c:if>
            · <spring:message code="${not empty guarantor.guaranteeEvidence ? 'office.reviewEvidenceOnFile' : 'office.reviewNoEvidence'}" />
            <c:if test="${not empty guarantor.signedAmountCap}"> · <spring:message code="minimumLoan.guaranteeCap" /> <fmt:formatNumber value="${guarantor.signedAmountCap}" minFractionDigits="2" maxFractionDigits="2" /></c:if>
            <c:if test="${not empty guarantor.guaranteeEvidence}"> · <c:out value="${guarantor.guaranteeEvidence}" /></c:if>
            <c:if test="${not empty guarantor.signedOn}"> · ${appTime:display(guarantor.signedOn)}</c:if>
        </li></c:forEach></ul></c:otherwise></c:choose>
    </section>

    <section>
        <h3><spring:message code="applications.collateral" /></h3>
        <c:if test="${not empty evidence.collateralRequired}"><p><spring:message code="${evidence.collateralRequired ? 'office.reviewRequired' : 'office.reviewOptional'}" /></p></c:if>
        <c:choose><c:when test="${empty application.collateral}"><p><spring:message code="office.reviewNoneRecorded" /></p></c:when>
        <c:otherwise><ul><c:forEach items="${application.collateral}" var="asset"><li>
            <strong><c:out value="${asset.itemName}" /></strong>
            <c:if test="${not empty asset.itemNumber}"> · <c:out value="${asset.itemNumber}" /></c:if>
            <c:if test="${not empty asset.owner}"> · <c:out value="${asset.owner}" /></c:if>
            <c:if test="${not empty asset.estimatedValue}"> · TZS <fmt:formatNumber value="${asset.estimatedValue}" minFractionDigits="2" maxFractionDigits="2" /></c:if>
        </li></c:forEach></ul></c:otherwise></c:choose>
    </section>

    <section>
        <h3><spring:message code="recording.attachments" /></h3>
        <c:if test="${evidence.documents.required}">
            <ul><c:forEach items="${evidence.documents.documents}" var="requirement">
                <c:set var="received" value="${false}" />
                <c:forEach items="${evidence.files}" var="file"><c:if test="${file.requiredAttachmentId eq requirement.id.toString()}"><c:set var="received" value="${true}" /></c:if></c:forEach>
                <li><c:out value="${requirement.name}" /> · <spring:message code="${received ? 'office.reviewReceived' : 'office.reviewMissing'}" /></li>
            </c:forEach></ul>
        </c:if>
        <c:if test="${empty evidence.files and not evidence.sharedGroup.agreementAvailable}"><p><spring:message code="loan.attachments.empty" /></p></c:if>
        <ul>
            <c:forEach items="${evidence.files}" var="file">
                <li><a class="resource-table-id-link" href="<c:url value='/staff/offices/${reviewOffice}/queue/${target.loan.id}/attachments/${file.id}' />" download><c:out value="${file.originalName}" /></a></li>
            </c:forEach>
            <c:if test="${evidence.sharedGroup.agreementAvailable}">
                <li><c:choose><c:when test="${preview.canExportAgreement}"><a class="resource-table-id-link" href="<c:url value='/finance/loan-records/${target.loan.id}/group-agreement' />" download><spring:message code="simpleGroup.agreement" /></a></c:when>
                    <c:otherwise><spring:message code="simpleGroup.agreement" /></c:otherwise></c:choose>
                    · <c:out value="${evidence.sharedGroup.reference}" /></li>
            </c:if>
        </ul>
    </section>
</div>
