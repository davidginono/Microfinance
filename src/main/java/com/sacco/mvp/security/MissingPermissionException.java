package com.sacco.mvp.security;

import com.sacco.mvp.domain.UserClaim;
import org.springframework.security.access.AccessDeniedException;

import java.util.List;

public final class MissingPermissionException extends AccessDeniedException {
    private final List<UserClaim> claims;
    private final boolean anyOf;

    public MissingPermissionException(UserClaim claim) {
        this(List.of(claim), false);
    }

    public MissingPermissionException(List<UserClaim> claims, boolean anyOf) {
        super("Required permission missing");
        this.claims = List.copyOf(claims);
        this.anyOf = anyOf;
    }

    public List<UserClaim> claims() {
        return claims;
    }

    public boolean anyOf() {
        return anyOf;
    }
}
