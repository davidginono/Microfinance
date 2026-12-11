package com.sacco.mvp.web;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class WebRequestClassifierTest {

    @Test
    void penaltyRegisterFragmentsSkipOnlyTheirOwnShell() {
        var path = "/app/finance/overdue-penalties";
        var request = new MockHttpServletRequest("GET", path);
        request.setContextPath("/app");
        assertThat(WebRequestClassifier.isShellFreeRequest(request)).isFalse();
        request.addHeader("X-Penalty-Fragment", "register");
        assertThat(WebRequestClassifier.isShellFreeRequest(request)).isTrue();
        request.setMethod("POST");
        assertThat(WebRequestClassifier.isShellFreeRequest(request)).isFalse();
        request.setMethod("GET");
        request.setRequestURI(path + "/" + java.util.UUID.randomUUID());
        assertThat(WebRequestClassifier.isShellFreeRequest(request)).isFalse();
    }

    @Test
    void onlyGeneratedBankReportsAndTheirDetailsCanSkipTheShell() {
        var base="/reports/financial/bank-disbursements";
        var request=new MockHttpServletRequest("GET",base);
        request.addHeader("X-Statement-Fragment","report");
        assertThat(WebRequestClassifier.isStatementReportFragment(request)).isFalse();
        request.setParameter("run","true");
        assertThat(WebRequestClassifier.isStatementReportFragment(request)).isTrue();
        request.setRequestURI(base+"/"+java.util.UUID.randomUUID());
        assertThat(WebRequestClassifier.isStatementReportFragment(request)).isTrue();
        request.setRequestURI(request.getRequestURI()+"/pdf");
        assertThat(WebRequestClassifier.isStatementReportFragment(request)).isFalse();
    }

    @Test
    void recognizesJsonAcceptHeader() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Accept", "application/json");

        assertThat(WebRequestClassifier.isJsonRequest(request)).isTrue();
    }

    @Test
    void recognizesXmlHttpRequestHeader() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Requested-With", "XMLHttpRequest");

        assertThat(WebRequestClassifier.isJsonRequest(request)).isTrue();
    }

    @Test
    void leavesHtmlRequestsUnchanged() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Accept", "text/html");

        assertThat(WebRequestClassifier.isJsonRequest(request)).isFalse();
    }
}
