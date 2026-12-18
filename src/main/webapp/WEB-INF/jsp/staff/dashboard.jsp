<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ taglib prefix="spring" uri="http://www.springframework.org/tags" %>
<c:set var="staffStatusPage" value="${true}" scope="page" />
<%@ include file="../fragments/header.jspf" %>
<%@ include file="../fragments/sidebar.jspf" %>
<%@ include file="../fragments/alerts.jspf" %>
<link rel="stylesheet" href="<c:url value='/css/staff-board.css' />" />
<c:url var="homeUrl" value="/staff/dashboard" />
<div class="erp-page-header staff-board-header" data-aws-page-header>
    <h1 class="erp-page-title"><spring:message code="menu.dashboard" /></h1>
    <span class="staff-board-updated" data-staff-updated></span>
    <div class="staff-board-branch">
        <c:choose><c:when test="${not empty board.branches}">
            <label for="dashboardBranch"><spring:message code="staffBoard.branch" /></label>
            <select class="aws-control" id="dashboardBranch" data-staff-branch>
                <c:forEach var="id" items="${board.branches}">
                    <c:url var="choice" value="/staff/dashboard"><c:if test="${id ne board.home}"><c:param name="branch" value="${id}" /></c:if></c:url>
                    <option value="<c:out value='${choice}' />" ${!board.all and id eq board.branch ? 'selected' : ''}><c:out value="${id}" /></option>
                </c:forEach>
                <option value="${homeUrl}?all=true" ${board.all ? 'selected' : ''}><spring:message code="staffBoard.all" /></option>
            </select>
        </c:when><c:otherwise><spring:message code="staffBoard.branch" /> <strong><c:out value="${board.home}" /></strong></c:otherwise></c:choose>
    </div>
</div>
<div data-staff-board data-home-url="${homeUrl}" data-context="<c:out value='${pageContext.request.contextPath}' />"
     data-branch-portfolio="${board.branchPortfolio}" data-institution-portfolio="${board.institutionPortfolio}">
    <template data-staff-labels>
        <c:forEach var="key" items="updated,day,days,today,empty,missing,stale,denied,failed,profiles,branchprofiles,loans,drafts,adjustments,funding,vouchers,posting,errors,accounts,penalties,collections,support,branchloans,branchdrafts,branchadjustments,branchfunding,branchvouchers,branchposting,brancherrors,branchaccounts,branchpenalties,branchcollections,branchsupport,receipt,payment,journal,application,client,group,request">
            <span data-key="${key}"><spring:message code="staffBoard.${key}" /></span>
        </c:forEach>
        <c:forEach var="group" items="LOAN_OFFICER,MANAGER,FINANCE_MANAGER,ACCOUNTANT,ICT_MANAGER,CREDIT_OFFICER,ACCOUNTS_CLERK,CUSTOMER_CARE,ACCOUNTS_CLERK_2">
            <span data-key="${group}"><spring:message code="userGroup.${group}" /></span>
        </c:forEach>
    </template>
    <div class="staff-read-only" hidden>
        <strong><spring:message code="staffBoard.readOnly" /></strong>
        <span data-institution-note hidden><spring:message code="staffBoard.institution" /></span>
        <a data-switch-branch href="${homeUrl}"><spring:message code="staffBoard.home" /> <c:out value="${board.home}" /></a>
    </div>
    <div data-refusal hidden></div>
    <c:if test="${board.branchPortfolio}">
        <section class="erp-panel staff-portfolio" data-source="portfolio" ${board.all and not board.institutionPortfolio ? 'hidden' : ''}>
            <div class="erp-panel-header">
                <h2 class="erp-panel-title"><spring:message code="staffBoard.portfolio" /></h2>
                <span data-personal hidden><spring:message code="staffBoard.personal" /></span>
            </div>
            <div class="erp-panel-body">
                <div data-region-status data-ui-loading-region role="status"></div>
                <div data-region hidden>
                    <div class="staff-figures">
                        <dl>
                            <c:forEach var="key" items="principal,interest,fees,penaltiesDue,total">
                                <div ${key eq 'penaltiesDue' ? 'data-penalties hidden' : ''}><dt><spring:message code="staffBoard.${key}" /></dt><dd data-money="${key}"></dd></div>
                            </c:forEach>
                        </dl>
                        <dl>
                            <c:forEach var="key" items="active,overdue,arrears,accrued">
                                <div><dt><spring:message code="staffBoard.${key}" /></dt><dd data-money="${key}"></dd></div>
                            </c:forEach>
                        </dl>
                        <div>
                            <h3><spring:message code="staffBoard.month" /> <span data-period></span></h3>
                            <dl>
                                <c:forEach var="key" items="disbursed,collected,received">
                                    <div><dt><spring:message code="staffBoard.${key}" /></dt><dd data-money="${key}"></dd></div>
                                </c:forEach>
                            </dl>
                        </div>
                    </div>
                    <details class="staff-note">
                        <summary><spring:message code="staffBoard.about" /></summary>
                        <p><spring:message code="staffBoard.explanation" /></p>
                    </details>
                </div>
            </div>
        </section>
    </c:if>
    <div class="staff-tasks">
        <section class="erp-panel" data-source="work">
            <div class="erp-panel-header">
                <h2 class="erp-panel-title"><spring:message code="staffBoard.work" /></h2>
                <div class="staff-switch" role="group" aria-label="<spring:message code='staffBoard.work' />" ${board.readOnly ? 'hidden' : ''}>
                    <button type="button" data-mode="mine" aria-pressed="true"><spring:message code="staffBoard.mine" /> <span data-count="mine"></span></button>
                    <button type="button" data-mode="team" aria-pressed="false"><spring:message code="staffBoard.team" /> <span data-count="team"></span></button>
                </div>
            </div>
            <div class="erp-panel-body">
                <div data-region-status data-ui-loading-region role="status"></div>
                <div data-region hidden>
                    <div class="staff-row staff-row-heading">
                        <span data-heading="mine"><spring:message code="staffBoard.task" /></span>
                        <span data-heading="team"><spring:message code="staffBoard.queue" /></span>
                        <span><spring:message code="staffBoard.waiting" /></span>
                        <span><spring:message code="staffBoard.oldest" /></span>
                    </div>
                    <div data-work-list></div>
                </div>
            </div>
        </section>
        <section class="erp-panel" data-links ${empty board.shortcuts ? 'hidden' : ''}>
            <div class="erp-panel-header">
                <h2 class="erp-panel-title" data-create><spring:message code="staffBoard.create" /></h2>
                <h2 class="erp-panel-title" data-branches hidden><spring:message code="staffBoard.branches" /></h2>
            </div>
            <div class="erp-panel-body" data-link-list>
                <c:forEach var="link" items="${board.shortcuts}">
                    <a data-shortcut="${link.key}" href="<c:url value='${link.href}' />"><spring:message code="staffBoard.${link.key}" /></a>
                </c:forEach>
            </div>
        </section>
    </div>
</div>
<script src="<c:url value='/js/staff-board.js' />" defer></script>
<%@ include file="../fragments/footer.jspf" %>
