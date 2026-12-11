package com.sacco.mvp.security;

import com.sacco.mvp.domain.UserClaim;
import org.springframework.security.access.AccessDeniedException;

import java.util.List;

public final class MissingPermissionException extends AccessDeniedException {
    private final List<List<UserClaim>> options;

    public MissingPermissionException(UserClaim claim) {
        this(List.of(claim), false);
    }

    public MissingPermissionException(List<UserClaim> claims, boolean anyOf) {
        this(anyOf ? claims.stream().map(List::of).toList() : List.of(claims));
    }

    public MissingPermissionException(List<List<UserClaim>> options) {
        super("Required permission missing");
        this.options = options.stream().filter(option -> !option.isEmpty()).map(List::copyOf).toList();
    }

    public static void requireAll(java.util.function.Predicate<UserClaim> permits, UserClaim... required) {
        var missing = java.util.Arrays.stream(required).distinct().filter(permits.negate()).toList();
        if (!missing.isEmpty()) throw new MissingPermissionException(missing, false);
    }

    public List<List<UserClaim>> options() {
        return options;
    }
}
