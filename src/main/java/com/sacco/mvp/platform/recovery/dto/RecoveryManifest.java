package com.sacco.mvp.platform.recovery.dto;

import java.util.List;
import java.util.UUID;

public record RecoveryManifest(int format,UUID backup,String institution,String version,String sourceSystem,
                               String snapshotAt,String ledger,List<Entry> entries) {
    public record Entry(String name,long bytes,long rows,String checksum) {}
}
