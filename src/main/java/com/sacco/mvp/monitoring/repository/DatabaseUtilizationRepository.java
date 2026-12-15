package com.sacco.mvp.monitoring.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
@RequiredArgsConstructor
public class DatabaseUtilizationRepository {
    private final JdbcClient jdbc;

    public record Sample(double sizeMb, int connections, int maxConnections) {}

    public Optional<Sample> trySample(long lockKey) {
        // The statement transaction owns the scheduler lock and releases it even on failure.
        return jdbc.sql("""
                select pg_database_size(current_database()) / 1048576.0 as size_mb,
                       (select count(*) from pg_stat_activity where datname = current_database()) as connections,
                       current_setting('max_connections')::int as max_connections
                where pg_try_advisory_xact_lock(:lockKey)
                """)
            .param("lockKey", lockKey)
            .query(Sample.class)
            .optional();
    }
}
