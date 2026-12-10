package com.sacco.mvp.security;

import com.sacco.mvp.domain.Member;
import com.sacco.mvp.domain.Position;
import com.sacco.mvp.domain.UserClaim;
import lombok.Getter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

@Getter
public class AppUserPrincipal implements UserDetails {
    private static final long serialVersionUID = -4042803929349064595L;

    private final UUID memberId;
    private final String saccoId;
    private final String stationId;
    private final String fullName;
    private final String email;
    private final Position position;
    private final Set<Position> staffRoles;
    private final boolean memberAccess;
    private final boolean staffSession;
    private final boolean platformSetupRequired;
    private final String memberNo;
    private final String username;
    private final String staffNo;
    private final String password;
    private final Set<String> claims;

    public AppUserPrincipal(Member member, Set<UserClaim> claims) {
        if(member==null||!member.isStaffAccessActive()||member.getStatus()!=com.sacco.mvp.domain.MemberStatus.ACTIVE)
            throw new IllegalArgumentException("Active staff identity required");
        this.memberId = member.getId();
        this.saccoId = member.getSaccoId();
        this.stationId = member.getStationId();
        this.fullName = member.getFullName();
        this.email = member.getEmail();
        this.platformSetupRequired = member.isPlatformSetupRequired();
        this.memberNo = member.getMemberNo();
        this.staffNo = member.getStaffNo();
        this.memberAccess = member.isMemberAccess();
        this.staffSession = true;
        this.staffRoles = java.util.Collections.unmodifiableSet(new LinkedHashSet<>(member.getActiveStaffRolesResolved()));
        this.position = Position.primaryRole(this.staffRoles, false);
        this.username = hasText(member.getStaffNo()) ? member.getStaffNo() : member.getMemberNo();
        this.password = member.getPasswordHash();
        this.claims = claims == null || claims.isEmpty()
            ? java.util.Collections.emptySet()
            : claims.stream().filter(UserClaim::isAvailable).map(UserClaim::name).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    public boolean hasMetadataRole(Position role) {
        return role != null && getStaffRoles().contains(role);
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return java.util.Collections.emptyList();
    }

    public Set<String> getClaims() {
        return claims == null ? java.util.Collections.emptySet() : claims;
    }

    public void requireClaims(UserClaim... required) {
        var missing = java.util.Arrays.stream(required).filter(claim -> !getClaims().contains(claim.name())).toList();
        if (!missing.isEmpty()) throw new MissingPermissionException(missing, false);
    }

    public Set<Position> getGrantedPositions() {
        return getStaffRoles();
    }

    public Set<Position> getStaffRoles() {
        return staffRoles == null ? java.util.Collections.emptySet() : staffRoles;
    }

    public boolean isPlatformIdentity() {
        return hasMetadataRole(Position.ADMIN);
    }

    public boolean isWorkspaceAdminScope() {
        return (hasMetadataRole(Position.MINOR_ADMIN) || hasMetadataRole(Position.ICT_MANAGER)) && !isPlatformIdentity();
    }

    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    @Override
    public boolean isAccountNonLocked() {
        return true;
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    @Override
    public boolean isEnabled() {
        return true;
    }
}

