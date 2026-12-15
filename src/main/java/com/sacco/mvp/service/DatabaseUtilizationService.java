package com.sacco.mvp.service;

import com.sacco.mvp.monitoring.repository.DatabaseUtilizationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;

@Service
@RequiredArgsConstructor
public class DatabaseUtilizationService {
    private static final int MAX_POINTS = 24;
    private static final DateTimeFormatter LABEL_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final DatabaseUtilizationRepository repository;
    private final Deque<DatabaseUtilizationPoint> history = new ConcurrentLinkedDeque<>();
    private volatile boolean sampleFailed;

    @Scheduled(fixedDelayString = "${app.db-utilization.sample-ms:15000}")
    public void sampleNow() {
        try {
            var sample = repository.trySample(SchedulerLockService.DATABASE_UTILIZATION).orElse(null);
            if (sample == null) return;
            double sizeMb = round(sample.sizeMb());
            int active = sample.connections();
            int max = sample.maxConnections();
            double utilizationPercent = round((active * 100.0) / max);

            history.addLast(new DatabaseUtilizationPoint(
                OffsetDateTime.now(),
                sizeMb,
                active,
                max,
                utilizationPercent
            ));
            while (history.size() > MAX_POINTS) {
                history.pollFirst();
            }
            sampleFailed = false;
        } catch (DataAccessException unavailable) {
            sampleFailed = true;
        }
    }

    public DatabaseUtilizationPayload snapshot() {
        // Dashboard reads must never wait for a database-wide size scan.
        var samples = List.copyOf(history);
        List<DatabaseUtilizationPointView> points = new ArrayList<>();
        for (DatabaseUtilizationPoint point : samples) {
            points.add(new DatabaseUtilizationPointView(
                point.capturedAt().atZoneSameInstant(ZoneId.systemDefault()).format(LABEL_FORMAT),
                point.sizeMb(),
                point.activeConnections(),
                point.maxConnections(),
                point.utilizationPercent()
            ));
        }

        DatabaseUtilizationPoint latest = samples.isEmpty() ? null : samples.getLast();
        DatabaseUtilizationSummary summary = latest == null
            ? null
            : new DatabaseUtilizationSummary(
                latest.capturedAt().atZoneSameInstant(ZoneId.systemDefault()).format(LABEL_FORMAT),
                latest.sizeMb(),
                latest.activeConnections(),
                latest.maxConnections(),
                latest.utilizationPercent()
            );

        return new DatabaseUtilizationPayload(summary, points, latest == null && !sampleFailed);
    }

    private double round(double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    private record DatabaseUtilizationPoint(
        OffsetDateTime capturedAt,
        double sizeMb,
        int activeConnections,
        int maxConnections,
        double utilizationPercent
    ) {
    }

    public record DatabaseUtilizationPayload(
        DatabaseUtilizationSummary latest,
        List<DatabaseUtilizationPointView> history,
        boolean pending
    ) {
    }

    public record DatabaseUtilizationSummary(
        String capturedAtLabel,
        double sizeMb,
        int activeConnections,
        int maxConnections,
        double utilizationPercent
    ) {
    }

    public record DatabaseUtilizationPointView(
        String label,
        double sizeMb,
        int activeConnections,
        int maxConnections,
        double utilizationPercent
    ) {
    }
}
