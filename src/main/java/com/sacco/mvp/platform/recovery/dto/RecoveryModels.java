package com.sacco.mvp.platform.recovery.dto;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public final class RecoveryModels {
    private RecoveryModels() {}

    public enum Kind { BACKUP, RESTORE }
    public record Institution(String id,String name) {}
    public record Operation(UUID id,String institution,Kind kind,String state,UUID actorId,String actor,UUID source,
                            String reason,OffsetDateTime requested,OffsetDateTime started,OffsetDateTime finished,
                            UUID lease,String stage,int attempts,String store,String archive,String checksum,String keyId,
                            String schemaVersion,String recoveryReference,String result) {}
    public record Archive(String store,String key,String checksum,String keyId,String schemaVersion) {}
    public record History(Institution institution,List<Institution> institutions,List<Operation> rows,boolean next) {}
}
