<%@ tag pageEncoding="UTF-8" body-content="empty" %>
<%@ attribute name="number" type="java.lang.String" %>
<%@ attribute name="applicationId" type="java.util.UUID" %>
<%@ attribute name="canOpen" type="java.lang.Boolean" %>
<%@ attribute name="branchId" type="java.lang.String" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<c:choose>
  <c:when test="${canOpen and not empty number and not empty applicationId}">
    <c:choose>
      <c:when test="${not empty branchId}">
        <c:url value="/staff/branches/loans/${applicationId}" var="detailsUrl"><c:param name="branch" value="${branchId}" /></c:url>
      </c:when>
      <c:otherwise><c:url value="/finance/loan-records/${applicationId}" var="detailsUrl" /></c:otherwise>
    </c:choose>
    <a class="resource-table-id-link" href="<c:out value='${detailsUrl}' />"><c:out value="${number}" /></a>
  </c:when>
  <c:otherwise><c:out value="${empty number ? '—' : number}" /></c:otherwise>
</c:choose>
