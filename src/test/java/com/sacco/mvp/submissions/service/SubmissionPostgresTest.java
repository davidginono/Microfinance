package com.sacco.mvp.submissions.service;

import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.submissions.repository.SubmissionRepository;
import com.sacco.mvp.submissions.service.SubmissionService.State;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="SUBMISSION_TEST_JDBC",matches="jdbc:postgresql://(localhost|127.0.0.1):[0-9]+/[a-zA-Z0-9_]+")
class SubmissionPostgresTest {
    @Test void oneAdmissionEvenAcrossNodesAndDelayedRequestsCannotRaceAStatusCheck() throws Exception {
        String url=System.getenv("SUBMISSION_TEST_JDBC");
        String user=System.getenv("PGUSER"),password=System.getenv("PGPASSWORD");
        String schema="submission_test_"+UUID.randomUUID().toString().replace("-","");
        var admin=JdbcClient.create(new DriverManagerDataSource(url,user,password));
        admin.sql("create schema "+schema).update();
        try {
            var data=new DriverManagerDataSource(url+"?currentSchema="+schema,user,password);
            new ResourceDatabasePopulator(new ClassPathResource("db/migration/V226__workspace_submission_receipts.sql")).execute(data);
            var service=new SubmissionService(new SubmissionRepository(JdbcClient.create(data)));
            var actor=mock(AppUserPrincipal.class);
            when(actor.getMemberId()).thenReturn(UUID.randomUUID());
            when(actor.getSaccoId()).thenReturn("test");
            when(actor.getStationId()).thenReturn("one");
            when(actor.isStaffSession()).thenReturn(true);
            when(actor.getClaims()).thenReturn(Set.of("ACCOUNTING_BUSINESS_VIEW"));
            var id=UUID.randomUUID();
            try(var pool=Executors.newFixedThreadPool(4)) {
                Callable<Boolean> start=()->service.begin(actor,"session",id);
                int admitted=0;
                for(var result:pool.invokeAll(List.of(start,start,start,start)))if(result.get())admitted++;
                assertThat(admitted).isOne();
            }
            assertThat(service.check(actor,"session",id)).isEqualTo(State.PENDING);
            service.finish(actor,"session",id,State.CONFIRMED);
            service.finish(actor,"session",id,State.UNCERTAIN);
            assertThat(service.check(actor,"session",id)).isEqualTo(State.CONFIRMED);
            assertThat(service.begin(actor,"session",id)).isFalse();
            assertThat(service.check(actor,"newSession",id)).isEqualTo(State.UNCERTAIN);
            when(actor.getStationId()).thenReturn("two");
            assertThat(service.check(actor,"session",id)).isEqualTo(State.UNCERTAIN);
            when(actor.getStationId()).thenReturn("one");
            when(actor.getClaims()).thenReturn(Set.of());
            assertThat(service.check(actor,"session",id)).isEqualTo(State.UNCERTAIN);
            var delayed=UUID.randomUUID();
            assertThat(service.check(actor,"session",delayed)).isEqualTo(State.NOT_RECEIVED);
            assertThat(service.begin(actor,"session",delayed)).isFalse();
            assertThat(service.check(actor,"session",delayed)).isEqualTo(State.NOT_RECEIVED);
        } finally {
            admin.sql("drop schema "+schema+" cascade").update();
        }
    }
}
