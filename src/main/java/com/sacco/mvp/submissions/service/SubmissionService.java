package com.sacco.mvp.submissions.service;

import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.submissions.repository.SubmissionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class SubmissionService {
    public enum State { PENDING, CONFIRMED, RETURNED, UNCERTAIN, NOT_RECEIVED }

    private final SubmissionRepository receipts;

    // A receipt can only describe the caller's own submission in this live session.
    // A changed scope or permission set must not reveal an earlier outcome.
    private String owner(AppUserPrincipal actor, String sessionId) {
        if (actor == null || !actor.isStaffSession() || actor.getMemberId() == null || sessionId == null) {
            throw new AccessDeniedException("Staff session required");
        }
        String scope = String.join("\n", sessionId, actor.getMemberId().toString(), actor.getSaccoId(),
            actor.getStationId(), String.join(",", actor.getClaims().stream().sorted().toList()));
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(scope.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    // Commit admission before dispatch. Never hold a lock or connection during a controller call.
    @Transactional
    public boolean begin(AppUserPrincipal actor, String sessionId, UUID id) {
        return receipts.reserve(id, owner(actor, sessionId), State.PENDING.name());
    }

    @Transactional
    public void finish(AppUserPrincipal actor, String sessionId, UUID id, State state) {
        if (state == State.NOT_RECEIVED || state == State.PENDING) throw new IllegalArgumentException();
        receipts.finish(id, owner(actor, sessionId), state.name());
    }

    @Transactional
    public State check(AppUserPrincipal actor, String sessionId, UUID id) {
        String key = owner(actor, sessionId);
        // The upload may still be in flight. Claim its ID before saying it is safe to
        // submit again. If the controller got there first, only report its actual state.
        if (receipts.reserve(id, key, State.NOT_RECEIVED.name())) return State.NOT_RECEIVED;
        return receipts.state(id, key).map(State::valueOf).orElse(State.UNCERTAIN);
    }
}
