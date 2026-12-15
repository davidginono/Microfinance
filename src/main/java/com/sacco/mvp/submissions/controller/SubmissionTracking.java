package com.sacco.mvp.submissions.controller;

import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.submissions.service.SubmissionService;
import com.sacco.mvp.submissions.service.SubmissionService.State;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.support.RequestContextUtils;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@Configuration(proxyBeanMethods = false)
public class SubmissionTracking {
    /** Only use on handlers whose redirect follows a successful command. */
    @Target(ElementType.METHOD)
    @Retention(RetentionPolicy.RUNTIME)
    public @interface SuccessfulRedirect {}

    /** The application accepted the command. A queued job may still be processing. */
    @Target({ElementType.METHOD, ElementType.TYPE})
    @Retention(RetentionPolicy.RUNTIME)
    public @interface AcceptedJson {}

    @Bean
    WebMvcConfigurer submissionTrackingConfigurer(SubmissionService submissions) {
        return new WebMvcConfigurer() {
            @Override
            public void addInterceptors(InterceptorRegistry registry) {
                registry.addInterceptor(new Tracker(submissions))
                    .excludePathPatterns("/workspace/submissions/**", "/session/**", "/error", "/error/**");
            }
        };
    }

    @RequiredArgsConstructor
    static final class Tracker implements HandlerInterceptor {
        private static final String ATTRIBUTE = Tracker.class.getName();
        private static final Set<String> WRITES = Set.of("POST", "PUT", "PATCH", "DELETE");
        // Existing controller conventions for accepted actions, including administrative
        // updates and disbursement. Do not inspect or retain translated flash text.
        private static final Set<String> SUCCESS = Set.of("successMessageCode", "message", "recordingSaved",
            "reviewSubmitted", "prepaymentSaved", "branchSaved");
        private final SubmissionService submissions;

        private record Attempt(AppUserPrincipal actor, String sessionId, UUID id) {}

        @Override
        public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
            String key = request.getHeader("X-Submission-Id");
            if (key == null || !(handler instanceof HandlerMethod) || !WRITES.contains(request.getMethod())) return true;
            var auth = SecurityContextHolder.getContext().getAuthentication();
            var session = request.getSession(false);
            if (session == null || auth == null || !(auth.getPrincipal() instanceof AppUserPrincipal actor)) {
                response.setStatus(401);
                return false;
            }
            UUID id;
            try {
                id = UUID.fromString(key);
                if (!id.toString().equalsIgnoreCase(key)) throw new IllegalArgumentException();
            } catch (IllegalArgumentException badId) {
                response.setStatus(400);
                return false;
            }
            var attempt = new Attempt(actor, session.getId(), id);
            if (!submissions.begin(actor, attempt.sessionId(), id)) {
                response.setStatus(409);
                response.setHeader("X-Submission-Duplicate", "1");
                return false;
            }
            request.setAttribute(ATTRIBUTE, attempt);
            return true;
        }

        @Override
        public void postHandle(HttpServletRequest request, HttpServletResponse response, Object handler, ModelAndView view) {
            if (!(request.getAttribute(ATTRIBUTE) instanceof Attempt attempt)) return;
            State outcome = State.RETURNED;
            // A normal 200 can be a validation page. Never infer a posting from an HTTP status.
            if (response.getStatus() >= 400) {
                outcome = State.UNCERTAIN;
            } else if (view == null && response.getStatus() >= 200 && response.getStatus() < 300
                    && handler instanceof HandlerMethod method
                    && (method.hasMethodAnnotation(AcceptedJson.class) || method.getBeanType().isAnnotationPresent(AcceptedJson.class))) {
                outcome = State.CONFIRMED;
            } else if (view != null && view.getViewName() != null && view.getViewName().startsWith("redirect:")) {
                var flash = RequestContextUtils.getOutputFlashMap(request);
                boolean error = flash.keySet().stream().anyMatch(k -> k.toLowerCase(Locale.ROOT).contains("error"));
                if (!error && (((HandlerMethod) handler).hasMethodAnnotation(SuccessfulRedirect.class)
                        || SUCCESS.stream().anyMatch(k -> flash.get(k) != null && !Boolean.FALSE.equals(flash.get(k))))) {
                    outcome = State.CONFIRMED;
                }
            }
            submissions.finish(attempt.actor(), attempt.sessionId(), attempt.id(), outcome);
            request.removeAttribute(ATTRIBUTE);
        }

        @Override
        public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception error) {
            if (request.getAttribute(ATTRIBUTE) instanceof Attempt attempt) {
                submissions.finish(attempt.actor(), attempt.sessionId(), attempt.id(), State.UNCERTAIN);
            }
        }
    }
}
