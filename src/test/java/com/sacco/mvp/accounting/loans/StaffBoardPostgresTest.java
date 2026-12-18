package com.sacco.mvp.accounting.loans;

import com.sacco.mvp.dashboard.repository.*;
import com.sacco.mvp.dashboard.service.StaffBoardService;
import com.sacco.mvp.service.ApplicationClock;
import com.sacco.mvp.staffoffice.service.StaffOfficeService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@EnabledIfEnvironmentVariable(named="MICROFINANCE_RECORDING_TEST_URL",matches="jdbc:postgresql://127[.]0[.]0[.]1:[0-9]+/microfinance_recording_test")
class StaffBoardPostgresTest {
    final LoanRecordingPostgresTest fixture=new LoanRecordingPostgresTest();
    StaffBoardService service;
    StaffPortfolioRepository totals;
    @BeforeAll void start(){fixture.start();}
    @AfterAll void stop(){fixture.stop();}
    @BeforeEach void setup(){
        fixture.fixture();
        var jdbc=new NamedParameterJdbcTemplate(fixture.jdbc);
        var offices=mock(StaffOfficeService.class);
        when(offices.authorize(fixture.actor)).thenReturn(fixture.actor);
        var clock=mock(ApplicationClock.class);
        when(clock.zoneId()).thenReturn(ZoneId.of("Africa/Dar_es_Salaam"));
        when(clock.now()).thenReturn(OffsetDateTime.parse("2026-10-08T12:00:00+03:00"));
        totals=new StaffPortfolioRepository(jdbc);
        service=new StaffBoardService(offices,new StaffQueueRepository(jdbc),totals,clock);
    }
    @Test void branchSelectorIncludesOpenBranchesBeyondTheFirstPage(){
        fixture.jdbc.update("""
            insert into sacco_stations(id,sacco_id,station_id,active,access_status,created_at,updated_at)
            select gen_random_uuid(),?,'Z'||n,n<>501,'ACTIVE',now(),now() from generate_series(1,501) n
            """,fixture.institution);
        var page=service.page(fixture.actor,"Z99",false);
        assertThat(page.branches()).hasSize(502).doesNotHaveDuplicates()
            .contains("B1","B2","Z99","Z500").doesNotContain("Z501");
    }
    @Test void liveStaffLookupRejectsOtherScopesClientsAndChangedAssignments(){
        var members=fixture.context.getBean(com.sacco.mvp.repository.MemberRepository.class);
        var id=fixture.actor.getMemberId();
        assertThat(members.hasCurrentStaffAssignment(id,fixture.institution,"B1")).isTrue();
        assertThat(members.hasCurrentStaffAssignment(id,fixture.institution,"B2")).isFalse();
        assertThat(members.hasCurrentStaffAssignment(id,"OTHER","B1")).isFalse();
        assertThat(members.hasCurrentStaffAssignment(fixture.client,fixture.institution,"B1")).isFalse();
        fixture.jdbc.update("update members set station_id='B2' where id=?",id);
        assertThat(members.hasCurrentStaffAssignment(id,fixture.institution,"B1")).isFalse();
        assertThat(members.hasCurrentStaffAssignment(id,fixture.institution,"B2")).isTrue();
    }
    @Test void balancesUseOnlyFundedLedgerRowsAndNetCollections(){
        var id=fixture.disbursed("D-DASH-"+UUID.randomUUID());
        var current=service.portfolio(fixture.actor,null,false);
        assertThat(current.principal()).isEqualTo("1000.00");
        assertThat(new java.math.BigDecimal(current.disbursed())).isZero();
        var september=totals.read(fixture.institution,"B1",false,null,LocalDate.of(2026,9,30),"");
        assertThat(september.disbursed()).isEqualTo("1000.00");
        assertThat(current.active()).isOne();
        assertThat(service.portfolio(fixture.actor,"B2",false).active()).isZero();
        assertThat(service.portfolio(fixture.actor,null,true).principal()).isEqualTo(current.principal());
        assertThat(totals.read(fixture.institution,"B1",false,UUID.randomUUID(),current.today(),"").active()).isZero();
        fixture.receiptService().post(fixture.actor,fixture.receiptForm(id));
        var paid=service.portfolio(fixture.actor,null,false);
        assertThat(new java.math.BigDecimal(paid.principal()).add(new java.math.BigDecimal(paid.collected())))
            .isEqualByComparingTo("1000");
        assertThat(paid.principal()).isNotEqualTo(current.principal());
    }
    @Test void queuesAreBranchScopedAndOversightHasNoCommands(){
        var reviews=new LoanGroupApprovalPostgresTest();
        reviews.start();
        try {
        reviews.fixture();
        var request=reviews.submit();
        var offices=mock(StaffOfficeService.class);
        when(offices.authorize(any())).thenAnswer(call->call.getArgument(0));
        var dashboard=new StaffBoardService(offices,new StaffQueueRepository(new NamedParameterJdbcTemplate(fixture.jdbc)),
            totals,new ApplicationClock("Africa/Dar_es_Salaam"));
        assertThat(dashboard.work(reviews.first,null,false).mine()).anyMatch(i->i.key().equals("loans") && i.count()==1);
        assertThat(dashboard.work(reviews.f.actor,null,false).mine()).noneMatch(i->i.key().equals("loans"));
        reviews.decide(reviews.first,request,"APPROVE");
        assertThat(dashboard.work(reviews.first,null,false).mine()).noneMatch(i->i.key().equals("loans"));
        assertThat(service.work(fixture.actor,"B2",false).team()).isEmpty();
        var all=dashboard.work(reviews.first,null,true);
        assertThat(all.team()).allMatch(i->i.href()==null);
        assertThat(all.mine()).isEmpty();
        assertThat(all.branches()).hasSize(2);
        assertThat(all.branches()).anyMatch(b->b.id().equals("B2") && b.count()==0);
        assertThat(service.page(fixture.actor,null,true).shortcuts()).isEmpty();
        } finally {reviews.stop();}
    }
}
