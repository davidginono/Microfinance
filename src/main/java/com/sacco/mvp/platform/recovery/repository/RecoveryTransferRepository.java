package com.sacco.mvp.platform.recovery.repository;

import org.postgresql.PGConnection;
import org.springframework.stereotype.Repository;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Properties;

@Repository
public class RecoveryTransferRepository {
    public record Database(String url,String user,String password) {
        public Properties properties() {
            var properties=new Properties();
            properties.setProperty("user",user);
            properties.setProperty("password",password);
            properties.setProperty("connectTimeout","15");
            properties.setProperty("socketTimeout","60");
            return properties;
        }
    }

    public Connection snapshot(Database database,String institution) throws SQLException {
        Connection connection=open(database);
        try {
            connection.setReadOnly(true);
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            connection.setAutoCommit(false);
            try (var statement=connection.createStatement()) {
                statement.execute("set transaction read only");
            }
            configure(connection);
            scope(connection,institution);
            return connection;
        } catch (SQLException failure) {
            connection.close();
            throw failure;
        }
    }

    public void scope(Connection connection,String institution) throws SQLException {
        try (var statement=connection.prepareStatement("select set_config('app.recovery_institution',?,true)")) {
            statement.setString(1,institution);
            statement.execute();
        }
    }

    public Connection open(Database database) throws SQLException {
        return DriverManager.getConnection(database.url(),database.properties());
    }

    public void configure(Connection connection) throws SQLException {
        try (var statement=connection.createStatement()) {
            statement.execute("set local time zone 'UTC'");
            statement.execute("set local datestyle to 'ISO, YMD'");
            statement.execute("set local intervalstyle to 'postgres'");
            statement.execute("set local bytea_output to 'hex'");
            statement.execute("set local extra_float_digits to 3");
            statement.execute("set local statement_timeout to '45s'");
        }
    }

    public String system(Connection connection) throws SQLException {
        return scalar(connection,"select system_identifier::text from pg_control_system()");
    }

    public String version(Connection connection) throws SQLException {
        return scalar(connection,"select version from public.flyway_schema_history where success and version is not null order by installed_rank desc limit 1");
    }

    public String snapshotAt(Connection connection) throws SQLException {
        try (var statement=connection.createStatement();var rs=statement.executeQuery("select transaction_timestamp()")) {
            if (!rs.next()) throw new SQLException("No database time");
            return rs.getObject(1,OffsetDateTime.class).toInstant().toString();
        }
    }

    public String ledger(Connection connection) throws SQLException {
        return scalar(connection,"""
            with totals as (
                select j.id,coalesce(sum(l.debit),0) debit,coalesce(sum(l.credit),0) credit,count(l.id) lines
                from gl_journal j left join gl_journal_line l on l.journal_id=j.id
                where j.sacco_id=current_setting('app.recovery_institution') and j.state='POSTED' group by j.id
            )
            select concat(count(*),'/',coalesce(sum(lines),0),'/',coalesce(sum(debit),0)::numeric(38,2),'/',
                    coalesce(sum(credit),0)::numeric(38,2),'/',count(*) filter(where debit<>credit or lines=0)) from totals
            """);
    }

    public long output(Connection connection,String select,OutputStream target) throws IOException,SQLException {
        return connection.unwrap(PGConnection.class).getCopyAPI().copyOut("copy ("+select+") to stdout (format csv, encoding 'UTF8')",target);
    }

    public long input(Connection connection,RecoveryInventory.Relation relation,InputStream source) throws IOException,SQLException {
        return connection.unwrap(PGConnection.class).getCopyAPI()
            .copyIn("copy "+relation.name()+" ("+relation.columnList()+") from stdin (format csv, encoding 'UTF8')",source);
    }

    public void create(Connection maintenance,String id) throws SQLException {
        String name=RecoveryInventory.identifier(id);
        try (var statement=maintenance.createStatement()) {
            statement.execute("create database "+name+" with template template0");
            statement.execute("revoke connect on database "+name+" from public");
        }
    }

    public void restrict(Connection maintenance,String id,String reader) throws SQLException {
        String name=RecoveryInventory.identifier(id);
        try (var statement=maintenance.createStatement()) {
            statement.execute("alter database "+name+" set default_transaction_read_only = on");
            if (!reader.isBlank()) statement.execute("grant connect on database "+name+" to "+RecoveryInventory.identifier(reader));
        }
    }

    public void grantReader(Connection target,String reader) throws SQLException {
        String role=RecoveryInventory.identifier(reader);
        try (var s=target.createStatement()) {
            s.execute("grant usage on schema public, accounting_archive to "+role);
            s.execute("grant select on all tables in schema public, accounting_archive to "+role);
        }
    }

    private static String scalar(Connection connection,String sql) throws SQLException {
        try (var statement=connection.createStatement();var rows=statement.executeQuery(sql)) {
            if (!rows.next()) throw new SQLException("Recovery metadata unavailable");
            return rows.getString(1);
        }
    }
}
