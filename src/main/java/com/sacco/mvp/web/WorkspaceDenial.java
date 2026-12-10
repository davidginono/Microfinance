package com.sacco.mvp.web;

import com.sacco.mvp.domain.UserClaim;
import com.sacco.mvp.security.MissingPermissionException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.context.MessageSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.web.servlet.i18n.SessionLocaleResolver;

import java.util.Locale;
import java.util.stream.Collectors;

public record WorkspaceDenial(String code, String title, String message) {
    public static final String REQUEST_HEADER = "X-Workspace-Request";
    public static final String RESPONSE_ATTRIBUTE = WorkspaceDenial.class.getName();

    public static WorkspaceDenial describe(HttpServletRequest request, MessageSource messages, AccessDeniedException failure,
                                           boolean authenticated) {
        Locale locale = locale(request);
        if (failure instanceof CsrfException) {
            return authenticated
                ? message(messages, locale, "FORM_EXPIRED", "formExpired")
                : message(messages, locale, "SESSION_EXPIRED", "sessionExpired");
        }
        if (authenticated && failure instanceof MissingPermissionException missing && !missing.options().isEmpty()) {
            var options = missing.options();
            var groups = options.stream().map(option -> option.stream()
                .map(claim -> permissionLabel(messages, locale, claim)).collect(Collectors.joining(", "))).toList();
            if (options.size() > 1 && options.stream().anyMatch(option -> option.size() > 1)) {
                String or = messages.getMessage("workspace.access.or", null, "or", locale);
                return message(messages, locale, "MISSING_PERMISSION", "permissionOptions",
                    groups.stream().map(group -> "(" + group + ")").collect(Collectors.joining(" " + or + " ")));
            }
            String permissions = String.join(", ", groups);
            String key = options.size() > 1 ? "permissionAny" : options.getFirst().size() == 1 ? "permission" : "permissionAll";
            return message(messages, locale, "MISSING_PERMISSION", key, permissions);
        }
        return message(messages, locale, "ACCESS_DENIED", "denied");
    }

    public static WorkspaceDenial sessionExpired(HttpServletRequest request, MessageSource messages) {
        return message(messages, locale(request), "SESSION_EXPIRED", "sessionExpired");
    }

    private static Locale locale(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        Object selected = session == null ? null : session.getAttribute(SessionLocaleResolver.LOCALE_SESSION_ATTRIBUTE_NAME);
        return selected instanceof Locale saved ? saved : request.getLocale();
    }

    private static WorkspaceDenial message(MessageSource messages, Locale locale, String code, String key, Object... arguments) {
        String titleKey = switch (code) {
            case "MISSING_PERMISSION" -> "permissionTitle";
            case "SESSION_EXPIRED" -> "sessionExpiredTitle";
            case "FORM_EXPIRED" -> "formExpiredTitle";
            default -> "deniedTitle";
        };
        String defaultTitle = switch (titleKey) {
            case "permissionTitle" -> "You need permissions";
            case "sessionExpiredTitle" -> "Sign in again";
            case "formExpiredTitle" -> "Form expired";
            default -> "Access denied";
        };
        String defaultMessage = switch (key) {
            case "sessionExpired" -> "Your session has expired. Sign in again to continue.";
            case "formExpired" -> "This form has expired. Reopen the page before submitting again.";
            case "permission" -> "You need the {0} permission to continue.";
            case "permissionAny" -> "You need any one of these permissions to continue: {0}.";
            case "permissionAll" -> "You need all of these permissions to continue: {0}.";
            case "permissionOptions" -> "You need every permission in one of these groups. {0}.";
            default -> "You do not have access to this page or action.";
        };
        return new WorkspaceDenial(code, messages.getMessage("workspace.access." + titleKey, null, defaultTitle, locale),
            messages.getMessage("workspace.access." + key, arguments, defaultMessage, locale));
    }

    private static String permissionLabel(MessageSource messages, Locale locale, UserClaim claim) {
        var feature = claim.getFeature();
        var action = claim.getAction();
        String actionKey = action.name().equals("UPDATE") ? "access.matrix.edit" : "access.action." + action.name();
        return messages.getMessage("access.feature." + feature.name(), null, feature.getDisplayName(), locale)
            + " – " + messages.getMessage(actionKey, null, action.getDisplayName(), locale);
    }
}
