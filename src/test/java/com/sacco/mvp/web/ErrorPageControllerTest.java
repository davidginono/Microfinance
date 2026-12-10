package com.sacco.mvp.web;

import jakarta.servlet.RequestDispatcher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ErrorPageControllerTest {
    @Test
    void directPermissionDenialsDisplayTheSameMessageAsWorkspaceRequests() throws Exception {
        String message = "You need the Loan recording – Create permission to continue.";
        MockMvcBuilders.standaloneSetup(new ErrorPageController()).build()
            .perform(get("/error/403")
                .requestAttr(WorkspaceDenial.RESPONSE_ATTRIBUTE, new WorkspaceDenial("MISSING_PERMISSION", "You need permissions", message)))
            .andExpect(status().isForbidden())
            .andExpect(view().name("error/permission"))
            .andExpect(model().attribute("workspaceDenialCode", "MISSING_PERMISSION"))
            .andExpect(model().attribute("errorSummary", message));
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "POST"})
    void forbiddenPageSupportsSecurityForwardsWithoutLosingThe403Status(String method) throws Exception {
        MockMvcBuilders.standaloneSetup(new ErrorPageController()).build()
            .perform(request(HttpMethod.valueOf(method), "/error/403")
                .requestAttr(RequestDispatcher.FORWARD_REQUEST_URI, "/repayments/loans/example/payments"))
            .andExpect(status().isForbidden())
            .andExpect(view().name("error/general"))
            .andExpect(model().attribute("errorStatus", 403))
            .andExpect(model().attribute("errorPath", "/repayments/loans/example/payments"));
    }
}
