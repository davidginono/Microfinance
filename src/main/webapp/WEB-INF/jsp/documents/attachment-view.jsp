<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ taglib prefix="fn" uri="jakarta.tags.functions" %>
<%@ include file="../fragments/header.jspf" %>
<%@ include file="../fragments/sidebar.jspf" %>
<c:url var="previewInlineHref" value="${previewInlineUrl}" />
<c:url var="previewDownloadHref" value="${previewDownloadUrl}" />

<c:if test="${previewIsPdf}"><link rel="stylesheet" href="<c:url value='/css/voucher-approval.css' />" /></c:if>
<div class="erp-page-header" data-aws-page-header>
    <p class="erp-breadcrumb"><spring:message code="kyc.documents" /> / <spring:message code="fs.preview" /></p>
    <h1 class="erp-page-title"><c:out value="${previewFileName}" /></h1>
</div>

<section class="erp-panel overflow-hidden">
    <div class="erp-panel-header">
        <div class="flex flex-wrap items-center justify-between gap-3">
            <h2 class="erp-panel-title"><spring:message code="approval.supportingDocument" /></h2>
            <div class="flex flex-wrap gap-2">
                <c:if test="${not previewIsPdf}"><a href="${fn:escapeXml(previewInlineHref)}" target="_blank" rel="noopener" class="app-btn btn-neutral"><spring:message code="common.open" /></a></c:if>
                <a href="${fn:escapeXml(previewDownloadHref)}" class="app-btn btn-primary" data-download-action="true"><spring:message code="common.download" /></a>
            </div>
            </div>
        </div>
    <div class="erp-panel-body">
        <c:choose>
            <c:when test="${previewIsImage}">
                <div class="attachment-preview-frame attachment-preview-frame--image">
                    <img src="${fn:escapeXml(previewInlineHref)}" alt="${fn:escapeXml(previewFileName)}" class="mx-auto block h-auto max-w-full bg-white" />
    </div>
            </c:when>
            <c:when test="${previewIsPdf}">
                <div data-attachment-preview>
                    <%@ include file="../fragments/document-preview.jspf" %>
                </div>
                <script type="module" src="<c:url value='/js/voucher-evidence.mjs' />"></script>
            </c:when>
            <c:otherwise>
                <div class="attachment-preview-frame px-4 py-4 text-sm text-slate-600">
                    <spring:message code="approval.documentPreviewError" />
                </div>
            </c:otherwise>
        </c:choose>
                </div>
</section>

<%@ include file="../fragments/footer.jspf" %>
