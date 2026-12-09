package com.sacco.mvp.accounting.batch;

import com.sacco.mvp.accounting.batch.service.ReceiptBatchWorker;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class ReceiptBatchWorkerShutdownTest {
    @Test
    void contextCloseCancelsPendingWorkAndDrainsTheRunningStep() throws Exception {
        try (var context = new AnnotationConfigApplicationContext()) {
            var beanDestruction = new CountDownLatch(1);
            context.registerBean("receiptBatchScheduler", ThreadPoolTaskScheduler.class, ReceiptBatchWorker::receiptBatchScheduler);
            context.registerBean(DisposableBean.class, () -> beanDestruction::countDown,
                definition -> definition.setDependsOn("receiptBatchScheduler"));
            context.refresh();
            var scheduler = context.getBean(ThreadPoolTaskScheduler.class);
            var executor = scheduler.getScheduledThreadPoolExecutor();
            var started = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var running = scheduler.submit(() -> {
                started.countDown();
                return release.await(10, SECONDS);
            });
            var pending = scheduler.schedule(() -> {
                throw new AssertionError("Pending receipt work started during shutdown");
            }, Instant.now().plusSeconds(60));
            var close = new FutureTask<Void>(context::close, null);

            try {
                assertThat(started.await(5, SECONDS)).isTrue();
                Thread.startVirtualThread(close);
                await().atMost(Duration.ofSeconds(5)).until(pending::isCancelled);
                assertThat(running.isDone()).isFalse();
                assertThat(beanDestruction.getCount()).isEqualTo(1);
                release.countDown();
                close.get(5, SECONDS);
                assertThat(running.get(5, SECONDS)).isTrue();
                assertThat(executor.isTerminated()).isTrue();
                assertThat(beanDestruction.getCount()).isZero();
            } finally {
                release.countDown();
                pending.cancel(false);
            }
        }
    }
}
