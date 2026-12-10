package com.sacco.mvp.platform.recovery.service;

import com.sacco.mvp.domain.MemberStatus;
import com.sacco.mvp.domain.Position;
import com.sacco.mvp.domain.UserClaim;
import com.sacco.mvp.platform.recovery.dto.RecoveryModels.*;
import com.sacco.mvp.platform.recovery.repository.RecoveryOperationRepository;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.security.MissingPermissionException;
import com.sacco.mvp.service.AccessControlService;
import com.sacco.mvp.service.MemberDirectoryService;
import com.sacco.mvp.service.UserClaimService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class RecoveryOperationsService {
    private final RecoveryOperationRepository operations;
    private final AccessControlService access;
    private final MemberDirectoryService directory;
    private final UserClaimService claims;
    private final RecoverySettings settings;

    @Transactional(readOnly=true)
    public History history(AppUserPrincipal actor,String institution,String search,int page) {
        require(actor,UserClaim.INSTITUTION_RECOVERY_VIEW);
        if (page<0 || page>10000 || search.length()>100) throw invalid("filter");
        var available=operations.institutions(search.strip());
        var selected=institution.isBlank()?null:institution(institution);
        var rows=selected==null?List.<Operation>of():operations.history(selected.id(),page);
        return new History(selected,available,rows.stream().limit(25).toList(),rows.size()>25);
    }

    @Transactional
    public void enqueue(AppUserPrincipal actor,String id,UUID key,Kind kind,UUID source,String reason) {
        require(actor,UserClaim.INSTITUTION_RECOVERY_VIEW,kind==Kind.BACKUP?UserClaim.INSTITUTION_RECOVERY_BACKUP:UserClaim.INSTITUTION_RECOVERY_RESTORE);
        institution(id);
        if (!settings.enabled()) throw invalid("disabled");
        String note=reason.strip();
        if (kind==Kind.RESTORE && (source==null || note.isEmpty() || note.length()>500)) throw invalid("reason");
        if (kind==Kind.BACKUP && (source!=null || !note.isEmpty())) throw invalid("changed");
        operations.lock(id);
        var previous=operations.find(id,key);
        if (previous!=null) {
            if (previous.kind()!=kind || !previous.actorId().equals(actor.getMemberId()) ||
                !Objects.equals(previous.source(),source) || !previous.reason().equals(note)) throw invalid("changed");
            return;
        }
        if (operations.active(id)) throw invalid("busy");
        if (source!=null) {
            var backup=operations.find(id,source);
            if (backup==null || backup.kind()!=Kind.BACKUP || !backup.state().equals("SUCCEEDED")) throw invalid("source");
        }
        operations.enqueue(id,key,kind,actor.getMemberId(),source,note);
    }

    public boolean enabled() { return settings.enabled(); }

    private Institution institution(String id) {
        var institution=operations.institution(id);
        if (institution==null) throw new AccessDeniedException("Institution unavailable");
        return institution;
    }

    private void require(AppUserPrincipal actor,UserClaim... required) {
        if (!access.isPlatformIdentity(actor)) throw new AccessDeniedException("Platform admin required");
        access.requirePermissions(actor,java.util.Arrays.stream(required).map(UserClaim::name).toArray(String[]::new));
        var current=directory.find(actor.getMemberId()).orElseThrow(()->new AccessDeniedException("Platform admin unavailable"));
        if (current.getStatus()!=MemberStatus.ACTIVE || !current.getActiveStaffRolesResolved().contains(Position.ADMIN))
            throw new AccessDeniedException("Platform admin unavailable");
        var effective=claims.effectiveClaims(current.getId(),current.getActiveStaffRolesResolved(),current.isMemberAccess());
        var missing=java.util.Arrays.stream(required).filter(permission->!effective.contains(permission)).toList();
        if (!missing.isEmpty()) throw new MissingPermissionException(missing,false);
    }

    private static IllegalArgumentException invalid(String key) {
        return new IllegalArgumentException("institutionRecovery.error."+key);
    }
}
