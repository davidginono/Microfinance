package com.sacco.mvp.platform.recovery.service;

import com.sacco.mvp.platform.recovery.dto.RecoveryModels.Kind;
import com.sacco.mvp.platform.recovery.repository.RecoveryInventory;
import com.sacco.mvp.platform.recovery.repository.RecoveryOperationRepository;
import com.sacco.mvp.platform.recovery.repository.RecoveryTransferRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

@RequiredArgsConstructor
public final class RecoveryWorker {
    private static final org.slf4j.Logger LOG=LoggerFactory.getLogger(RecoveryWorker.class);
    private final RecoveryOperationRepository jobs;
    private final InstitutionTransferService transfer;

    public boolean runNext() {
        var job=jobs.claim(UUID.randomUUID());
        if (job==null) return false;
        try {
            if (!jobs.canRun(job)) {
                jobs.finish(job,"PERMISSION",null,null);
            } else if (job.kind()==Kind.BACKUP) {
                var archive=transfer.backup(job,stage->requireLease(job.id(),jobs.progress(job,stage)));
                requireLease(job.id(),jobs.finish(job,"CHECKSUM",archive,null));
            } else {
                var backup=jobs.find(job.institution(),job.source());
                if (backup==null || !backup.state().equals("SUCCEEDED") || backup.kind()!=Kind.BACKUP) {
                    jobs.finish(job,"SOURCE",null,null);
                } else {
                    String recovered=transfer.restore(job,backup,stage->requireLease(job.id(),jobs.progress(job,stage)));
                    requireLease(job.id(),jobs.finish(job,"VERIFIED",null,recovered));
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (Exception failure) {
            LOG.warn("Recovery operation {} failed ({})",job.id(),failure.getClass().getSimpleName());
            jobs.finish(job,"FAILED",null,null);
        }
        return true;
    }

    public static void main(String[] args) throws Exception {
        var environment=new StandardEnvironment();
        var settings=new RecoverySettings(environment);
        if (!settings.enabled()) throw new IllegalStateException("Recovery worker is disabled");
        var queue=new DriverManagerDataSource(settings.required("queue.url"),settings.required("queue.user"),settings.optional("queue.password",""));
        var jdbc=new JdbcTemplate(queue);
        jdbc.setQueryTimeout(15);
        var worker=new RecoveryWorker(new RecoveryOperationRepository(jdbc),new InstitutionTransferService(settings,
            new RecoveryArchiveStore(settings),new RecoveryInventory(),new RecoveryTransferRepository(),environment,new ObjectMapper()));
        var scheduler=Executors.newSingleThreadScheduledExecutor();
        Runtime.getRuntime().addShutdownHook(Thread.ofPlatform().name("recovery-shutdown").unstarted(scheduler::shutdownNow));
        scheduler.scheduleWithFixedDelay(()->{
            try {worker.runNext();}
            catch (RuntimeException error) {LOG.warn("Recovery queue unavailable ({})",error.getClass().getSimpleName());}
        },0,5,TimeUnit.SECONDS);
    }

    private static void requireLease(UUID job,boolean held) {
        if (!held) throw new IllegalStateException("Recovery lease unavailable: "+job);
    }
}
