package com.sacco.mvp.service;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;

/** Coordinates the physical file operation with an independent recovery worker. */
@Service
@RequiredArgsConstructor
public class RecoveryMediaFence {
    private final DataSource dataSource;
    @Value("${app.recovery.enabled:false}")
    private boolean enabled;

    public void write(String key,Runnable action) {
        if (!enabled) {
            action.run();
            return;
        }
        Connection connection=DataSourceUtils.getConnection(dataSource);
        try {
            lock(connection,key,false);
            try {action.run();}
            finally {unlock(connection,key,false);}
        } catch (SQLException failure) {
            throw new IllegalStateException("File operation could not acquire its recovery lock",failure);
        } finally {
            DataSourceUtils.releaseConnection(connection,dataSource);
        }
    }

    public static void lock(Connection connection,String key,boolean shared) throws SQLException {
        apply(connection,key,shared?"pg_advisory_lock_shared":"pg_advisory_lock");
    }

    public static void unlock(Connection connection,String key,boolean shared) throws SQLException {
        apply(connection,key,shared?"pg_advisory_unlock_shared":"pg_advisory_unlock");
    }

    private static void apply(Connection connection,String key,String function) throws SQLException {
        try (var statement=connection.prepareStatement("select "+function+"(hashtextextended('INSTITUTION_MEDIA/'||?,0))")) {
            statement.setQueryTimeout(10);
            statement.setString(1,key);
            statement.execute();
        }
    }
}
