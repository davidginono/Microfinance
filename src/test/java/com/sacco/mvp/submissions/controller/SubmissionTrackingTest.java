package com.sacco.mvp.submissions.controller;

import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.submissions.service.SubmissionService;
import com.sacco.mvp.submissions.service.SubmissionService.State;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.DispatcherServlet;
import org.springframework.web.servlet.FlashMap;
import org.springframework.web.servlet.ModelAndView;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class SubmissionTrackingTest {
    private final AppUserPrincipal actor = mock(AppUserPrincipal.class);
    private final SubmissionService service = mock(SubmissionService.class);
    private final SubmissionTracking.Tracker tracker = new SubmissionTracking.Tracker(service);
    private final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/finance/test");
    private final MockHttpServletResponse response = new MockHttpServletResponse();
    private final String session = request.getSession().getId();
    private final UUID key = UUID.randomUUID();
    private final FlashMap flash = new FlashMap();
    private HandlerMethod handler;

    public void action() {}

    @BeforeEach void prepare() throws Exception {
        handler = new HandlerMethod(this, getClass().getMethod("action"));
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(actor,null,"staff"));
        request.setAttribute(DispatcherServlet.OUTPUT_FLASH_MAP_ATTRIBUTE,flash);
        request.addHeader("X-Submission-Id",key.toString());
        when(service.begin(actor,session,key)).thenReturn(true);
    }

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    @Test void duplicateNeverReachesHandler() {
        when(service.begin(actor,session,key)).thenReturn(false);
        assertThat(tracker.preHandle(request,response,handler)).isFalse();
        assertThat(response.getStatus()).isEqualTo(409);
        assertThat(response.getHeader("X-Submission-Duplicate")).isEqualTo("1");
    }

    @Test void validationIsNotProofOfPosting() {
        tracker.preHandle(request,response,handler);
        tracker.postHandle(request,response,handler,new ModelAndView("form"));
        verify(service).finish(actor,session,key,State.RETURNED);
    }

    @Test void errorFlashCannotConfirmAnAction() {
        tracker.preHandle(request,response,handler);
        flash.put("successMessageCode","saved");
        flash.put("workflowError","conflict");
        tracker.postHandle(request,response,handler,new ModelAndView("redirect:/finance/test"));
        verify(service).finish(actor,session,key,State.RETURNED);
    }

    @Test void losingTheRedirectDoesNotChangeAnAcknowledgedCommand() {
        tracker.preHandle(request,response,handler);
        flash.put("successMessageCode","voucher.posted");
        tracker.postHandle(request,response,handler,new ModelAndView("redirect:/finance/test"));
        tracker.afterCompletion(request,response,handler,new java.io.IOException("connection lost"));
        verify(service).finish(actor,session,key,State.CONFIRMED);
        verify(service,never()).finish(actor,session,key,State.UNCERTAIN);
    }

    @Test void interruptedHandlerIsUncertain() {
        tracker.preHandle(request,response,handler);
        tracker.afterCompletion(request,response,handler,new RuntimeException("interrupted"));
        verify(service).finish(actor,session,key,State.UNCERTAIN);
    }

    @Test void legacySuccessFlashConfirmsReceiptOnlyOnRedirect() {
        tracker.preHandle(request,response,handler);
        flash.put("message","saved");
        tracker.postHandle(request,response,handler,new ModelAndView("redirect:/finance/test"));
        verify(service).finish(actor,session,key,State.CONFIRMED);
    }
}
