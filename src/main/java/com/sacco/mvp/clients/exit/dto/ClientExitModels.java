package com.sacco.mvp.clients.exit.dto;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public final class ClientExitModels {
    private ClientExitModels() {}

    public enum Action { REQUEST, CANCEL, CONFIRM }

    public record Event(UUID id, String action, String reason, String evidence, String actor, OffsetDateTime date) {}
    public record Blocker(String kind, UUID loan, long count) {}
    public record Current(UUID eventId, String state, UUID reviewRequest) {}
    public record View(UUID eventId, String state, List<Event> history, List<Blocker> blockers, boolean hasNext, boolean canConfirm) {}
    public record Command(UUID requestKey, UUID expected, Action action, String reason, String evidence) {}
}
