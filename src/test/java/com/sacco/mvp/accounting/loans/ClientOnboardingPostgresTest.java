package com.sacco.mvp.accounting.loans;

import com.sacco.mvp.clients.onboarding.dto.OnboardingDtos.*;
import com.sacco.mvp.clients.onboarding.service.OnboardingService;
import com.sacco.mvp.domain.*;
import com.sacco.mvp.grouplending.dto.GroupLendingDtos.MemberForm;
import com.sacco.mvp.grouplending.service.GroupLendingService;
import com.sacco.mvp.service.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import javax.imageio.ImageIO;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@EnabledIfEnvironmentVariable(named="MICROFINANCE_RECORDING_TEST_URL",matches="jdbc:postgresql://(127\\.0\\.0\\.1|localhost):[0-9]+/microfinance_recording_test")
class ClientOnboardingPostgresTest {
    final LoanRecordingPostgresTest f=new LoanRecordingPostgresTest();
    OnboardingService service;LocalDate day=LocalDate.now(ZoneId.of("Africa/Dar_es_Salaam"));byte[] image;String clientPhone;
    @BeforeAll void start()throws Exception {
        f.start();service=f.context.getBean(OnboardingService.class);
        var bytes=new ByteArrayOutputStream();ImageIO.write(new BufferedImage(2,2,BufferedImage.TYPE_INT_RGB),"png",bytes);image=bytes.toByteArray();
    }
    @AfterAll void stop(){f.stop();}
    @BeforeEach void fixture(){f.fixture();clientPhone=phone();f.jdbc.update("update members set phone=?,client_portal_enabled=false,password_hash='!NO_PORTAL_ACCESS' where id=?",clientPhone,f.client);when(f.context.getBean(ApplicationClock.class).today()).thenReturn(day);when(f.context.getBean(ApplicationClock.class).now()).thenReturn(day.atTime(12,0).atOffset(ZoneOffset.ofHours(3)));}
    String phone(){return "2557"+String.format("%08d",Math.floorMod(UUID.randomUUID().getLeastSignificantBits(),100000000));}
    ProfileForm profile(UUID client,String identity) {
        var form=new ProfileForm();form.setExpectedSequence(service.client(f.actor,client).sequence());var p=form.getProfile();
        p.setIdentityType("NATIONAL_ID");p.setIssuingCountry("TZ");p.setIdentityNumber(identity);p.setBirthDate(day.minusYears(30));p.setIdentityExpiresOn(day.plusYears(1));
        p.setAddress("Synthetic checked residence");p.setActivity("Synthetic shop");p.setActivityAddress("Synthetic market");p.setSourceOfFunds("Business");p.setNoticeVersion("Synthetic approved notice 1");p.setLawfulBasis("CONSENT");p.setConsentReference("Synthetic signed notice and purpose-specific consent");p.setConsentOn(day);p.setRetentionReference("Synthetic approved retention schedule");p.setRetentionReviewOn(day.plusYears(2));return form;
    }
    MockMultipartFile image(){return new MockMultipartFile("file","identity.png","image/png",image);}
    void documents(UUID client,UUID revision) {
        for(String category:List.of("IDENTITY","ADDRESS","ACTIVITY","CONSENT")){var form=new DocumentForm();form.setRevisionId(revision);form.setCategory(category);service.attach(f.actor,client,form,image());}
    }
    void policy(){
        f.jdbc.update("""
            insert into lending_credit_policy(id,sacco_id,station_id,revision,capacity_required,collateral_required,
               reference,request_key,payload_hash,actor_id,recorded_at,reminders_enabled,kyc_required)
            select ?,?,'B1',coalesce(max(revision),0)+1,false,false,'Synthetic approved branch KYC gate',?,?,?,?,false,true
              from lending_credit_policy where sacco_id=? and station_id='B1'
            """,UUID.randomUUID(),f.institution,UUID.randomUUID(),"0".repeat(64),f.actor.getMemberId(),
            java.time.OffsetDateTime.now(),f.institution);
    }
    String gate(){return f.jdbc.queryForObject("select client_kyc_error(?,?,?,?)",String.class,f.client,f.institution,"B1",day);}
    UUID otherClient(String branch){var id=UUID.randomUUID();f.jdbc.update("insert into members(id,sacco_id,station_id,member_no,full_name,phone,status,position,is_member,password_hash,client_portal_enabled,created_at) values(?,?,?,?,'Synthetic second client',?,'ACTIVE','MEMBER',true,'!NO_PORTAL_ACCESS',false,now())",id,f.institution,branch,id.toString(),phone());return id;}

    UUID group(String branch) {
        UUID id=UUID.randomUUID();var maker=branch.equals("B1")?f.actor:f.operator(branch);
        f.jdbc.update("insert into lending_group(id,sacco_id,station_id,request_key,payload_hash,code,name,legal_form,identity_evidence,created_by,created_at) values(?,?,?,?,?,?,?,'INFORMAL','Synthetic evidence',?,now())",id,f.institution,branch,UUID.randomUUID(),"a".repeat(64),id.toString().substring(0,8),"Synthetic group "+id,maker.getMemberId());return id;
    }
    @Test void registryFiltersByClientStatusAndListsCurrentGroupsWithinTheBranch() {
        UUID inactive=otherClient("B1"), foreign=otherClient("B2");
        f.jdbc.update("update members set status='INACTIVE' where id=?",inactive);
        var groups=f.context.getBean(GroupLendingService.class);
        UUID first=group("B1"), second=group("B1"), ended=group("B1");
        for (UUID group : List.of(first,second,ended)) {
            var member=new MemberForm();member.setClientId(f.client);member.setStartsOn(day);
            member.setEvidence("Synthetic membership");
            UUID membership=groups.addMember(f.actor,group,member);
            if (group.equals(ended)) groups.endMember(f.actor,group,membership,day,"Synthetic end of membership");
        }
        String groupNames=String.join(", ",List.of(first,second).stream().map(id->"Synthetic group "+id).sorted().toList());
        var all=service.registry(f.actor,"","",null,0,"group_asc").records().rows();
        assertThat(all).extracting(RegistryClient::id).containsExactly(f.client,inactive);
        assertThat(all.getFirst().groupNames()).isEqualTo(groupNames);
        assertThat(all.getFirst().status()).isEqualTo("ACTIVE");
        assertThat(all.getLast().groupNames()).isNull();
        assertThat(all.getLast().status()).isEqualTo("INACTIVE");
        assertThat(service.registry(f.actor,"","ACTIVE",null,0,"state_asc").records().rows()).containsExactly(all.getFirst());
        assertThat(service.registry(f.actor,"","INACTIVE",null,0,"state_desc").records().rows()).containsExactly(all.getLast());
        var branchTwo=f.operator("B2");
        assertThat(service.registry(branchTwo,"","",null,0,"number_asc").records().rows())
            .extracting(RegistryClient::id).containsExactly(foreign);
        var filtered=service.registry(f.actor,"Synthetic","ACTIVE",first,0,"group_desc");
        assertThat(filtered.records().rows()).containsExactly(all.getFirst());
        assertThat(filtered.selectedGroup()).isEqualTo(new GroupChoice(first,"Synthetic group "+first));
        assertThat(service.registry(f.actor,"Other search","ACTIVE",first,0,"number_asc").records().rows()).isEmpty();
        assertThat(service.registry(f.actor,"","INACTIVE",first,0,"number_asc").records().rows()).isEmpty();
        assertThat(service.registry(f.actor,"","",ended,0,"number_asc").records().rows()).isEmpty();
        assertThat(service.registry(f.actor,"","",first,1,"number_asc").records().rows()).isEmpty();
        assertThatThrownBy(()->service.registry(branchTwo,"","",first,0,"number_asc")).isInstanceOf(AccessDeniedException.class);
        assertThat(service.registryGroups(branchTwo,"Synthetic",0)).isEmpty();
        assertThat(service.registryGroups(f.actor,first.toString(),0)).containsExactly(filtered.selectedGroup());
        assertThat(service.client(f.actor,f.client).state()).isEqualTo("NOT_STARTED");
    }
    @Test void loanProfileUsesRecordedFiguresAndIgnoresLaterDraftsWithinTheCurrentBranch() {
        var form=profile(f.client,"SYNTHETIC-"+UUID.randomUUID());form.setAction("RECORDED");
        form.getProfile().setActivity("Employment");form.getProfile().setEmployerName("Synthetic employer");
        form.getProfile().setMonthlyIncome(new java.math.BigDecimal("2500000.50"));
        UUID revision=service.save(f.actor,f.client,form);
        var pending=service.profileForm(f.actor,f.client);pending.setAction("DRAFT");
        pending.getProfile().setMonthlyIncome(new java.math.BigDecimal("9000000.00"));
        assertThatThrownBy(()->service.save(f.actor,f.client,pending)).hasMessage("kyc.error.action");
        f.jdbc.update("""
            insert into client_onboarding_revision
            select ?,client_id,sacco_id,station_id,sequence+1,'DRAFT',jsonb_set(profile,'{monthlyIncome}','9000000.00'::jsonb),
                   identity_key,?,payload_hash,actor_id,recorded_at
              from client_onboarding_revision where id=?
            """,UUID.randomUUID(),UUID.randomUUID(),revision);
        var source=service.loanProfile(f.actor,f.client);
        assertThat(source.revisionId()).isEqualTo(revision);assertThat(source.employerName()).isEqualTo("Synthetic employer");
        assertThat(source.monthlyIncome()).isEqualByComparingTo("2500000.50");assertThat(source.monthlyDebtRepayments()).isNull();
        assertThat(source.monthlyExpenses()).isNull();
        assertThatThrownBy(()->service.loanProfile(f.operator("B2"),f.client)).isInstanceOf(AccessDeniedException.class);
    }
    @Test void profileCashFlowRejectsInvalidMoney() {
        var form=profile(f.client,"SYNTHETIC-"+UUID.randomUUID());
        form.getProfile().setMonthlyIncome(new java.math.BigDecimal("1.001"));
        assertThatThrownBy(()->service.save(f.actor,f.client,form)).hasMessage("kyc.error.monthlyIncome");
        form.getProfile().setMonthlyIncome(null);form.getProfile().setSourceOfFunds("Unsupported");
        assertThatThrownBy(()->service.save(f.actor,f.client,form)).hasMessage("kyc.error.sourceOfFunds");
    }
    @Test void recordedProfilesStayUnverifiedWithoutCreatingReviewDecisionsOrLoginAccess() {
        var form=profile(f.client,"SYNTHETIC-"+UUID.randomUUID());form.setAction("RECORDED");
        form.getProfile().setEmployeeNumber("EMP-1001");UUID draft=service.save(f.actor,f.client,form);
        documents(f.client,draft);var complete=service.profileForm(f.actor,f.client);complete.setAction("RECORDED");UUID revision=service.save(f.actor,f.client,complete);policy();
        assertThat(service.client(f.actor,f.client).state()).isEqualTo("RECORDED");
        assertThat(gate()).isNotNull();
        assertThat(f.jdbc.queryForObject("select employee_number from members where id=?",String.class,f.client)).isEqualTo("EMP-1001");
        assertThat(service.history(f.actor,f.client,null,0).decisions()).isEmpty();
        assertThat(f.jdbc.queryForObject("select count(*) from client_onboarding_decision where client_id=?",Integer.class,f.client)).isZero();
        assertThat(f.jdbc.queryForObject("select client_portal_enabled from members where id=?",Boolean.class,f.client)).isFalse();
        assertThatThrownBy(()->service.latest(f.operator("B2"),f.client)).isInstanceOf(AccessDeniedException.class);
    }
    @Test void extendedAssistedProfileCreatesOneIdentityWithOptionalEmailAndPreservesItsNumberOnCorrection() {
        UUID group=group("B1");var form=new CreateForm();var p=form.getProfile();p.setFirstName("Synthetic");p.setLastName("Borrower");p.setPhone(phone());p.setMaritalStatus("MARRIED");p.setGender("FEMALE");p.setDependants(2);p.setGroupId(group);p.setCity("Synthetic city");p.setBusinessName("Synthetic shop");p.setBusinessTin("123-456-789");p.setDailySales(new java.math.BigDecimal("125000.50"));p.setDailyExpenditure(new java.math.BigDecimal("75000.25"));p.setSpouseName("Synthetic spouse");p.setSpousePhone("0712345678");p.setBankName("Synthetic bank");p.setBankAccountName("Synthetic Borrower");p.setBankAccountNumber("1234567890");
        UUID id=service.create(f.actor,form);assertThat(service.create(f.actor,form)).isEqualTo(id);var c=service.client(f.actor,id);String number=c.number();assertThat(number).matches("CL-[0-9]{8,}");assertThat(c.staffUser()).isFalse();assertThat(c.state()).isEqualTo("RECORDED");assertThat(c.email()).isNull();
        var saved=service.latest(f.actor,id).orElseThrow().profile();assertThat(saved.getDailySales()).isEqualByComparingTo("125000.50");assertThat(saved.getDailyExpenditure()).isEqualByComparingTo("75000.25");assertThat(saved.getGroupId()).isEqualTo(group);assertThat(saved.getGroupName()).contains("Synthetic group");assertThat(saved.getSpousePhone()).isEqualTo("255712345678");assertThat(saved.getBankAccountNumber()).isEqualTo("1234567890");assertThat(saved.getMiddleName()).isEmpty();
        assertThat(f.jdbc.queryForObject("select count(*) from lending_group_member where client_id=? and group_id=? and ends_on is null",Integer.class,id,group)).isEqualTo(1);
        var edit=service.profileForm(f.actor,id);edit.getProfile().setFirstName("Corrected");edit.getProfile().setPhone(phone());edit.getProfile().setEmail("corrected-"+id+"@example.invalid");service.save(f.actor,id,edit);assertThat(service.client(f.actor,id).number()).isEqualTo(number);assertThat(service.client(f.actor,id).name()).isEqualToIgnoringCase("Corrected Borrower");assertThat(service.version(f.actor,id,1).profile().getFullName()).isEqualToIgnoringCase("Synthetic Borrower");
        var invalid=service.profileForm(f.actor,id);invalid.getProfile().setDailySales(new java.math.BigDecimal("-1"));assertThatThrownBy(()->service.save(f.actor,id,invalid)).hasMessage("kyc.error.dailySales");
        invalid.getProfile().setDailySales(null);invalid.getProfile().setGroupId(group("B2"));assertThatThrownBy(()->service.save(f.actor,id,invalid)).hasMessage("kyc.error.groupId");
        assertThatThrownBy(()->service.profileForm(f.operator("B2"),id)).isInstanceOf(AccessDeniedException.class);
    }

}
