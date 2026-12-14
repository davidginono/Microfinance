package com.sacco.mvp.config;

import com.sacco.mvp.clients.onboarding.controller.OnboardingController;
import com.sacco.mvp.clients.onboarding.controller.ClientImportController;
import com.sacco.mvp.clients.onboarding.service.ClientImportService;
import com.sacco.mvp.clients.onboarding.dto.ClientImport.Batch;
import com.sacco.mvp.security.MissingPermissionException;
import com.sacco.mvp.clients.onboarding.controller.PortfolioAssignmentController;
import com.sacco.mvp.clients.onboarding.dto.OnboardingDtos.*;
import com.sacco.mvp.clients.onboarding.service.OnboardingService;
import com.sacco.mvp.domain.*;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.AccessControlService;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import java.time.*;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitWebConfig({MvcSecurityTestConfiguration.class,ClientOnboardingMvcTest.Config.class})
class ClientOnboardingMvcTest {
    @Autowired WebApplicationContext context;
    @Autowired OnboardingService service;
    @Autowired ClientImportService imports;
    MockMvc mvc;AppUserPrincipal actor;UUID client,revision;
    @Test void importRoutesCheckCsrfAndRenderTheExactPermissionDenial() throws Exception {
        String root = "/finance/clients/onboarding/import";
        mvc.perform(get(root).with(user(actor))).andExpect(view().name("onboarding/import"));
        mvc.perform(post(root + "/" + client).with(user(actor))).andExpect(status().isForbidden());
        verify(imports,never()).confirm(actor,client);
        var file = new org.springframework.mock.web.MockMultipartFile("file","clients.xlsx","application/octet-stream",new byte[]{1});
        when(imports.preview(actor,file)).thenReturn(new Batch(client,List.of()));
        mvc.perform(multipart(root).file(file).with(user(actor)).with(csrf())).andExpect(redirectedUrl(root+"/"+client));
        when(imports.latest(actor)).thenThrow(new MissingPermissionException(UserClaim.CLIENT_ONBOARDING_IMPORT));
        mvc.perform(get(root).with(user(actor))).andExpect(status().isForbidden()).andExpect(forwardedUrl("/error/403"));
        doThrow(new MissingPermissionException(UserClaim.CLIENT_ONBOARDING_IMPORT)).when(imports).confirm(actor,client);
        mvc.perform(post(root+"/"+client).with(user(actor)).with(csrf()).header("X-Workspace-Request","1"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("MISSING_PERMISSION"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Import")));
    }
    @Test void bulkAssignmentReviewsMultipleClientsAndRequiresCsrfToConfirm() throws Exception {
        String path="/finance/clients/onboarding/assign-officer";
        var ids=List.of(client,UUID.randomUUID());
        UUID key=UUID.randomUUID();
        mvc.perform(get(path).param("clientId",ids.get(0).toString(),ids.get(1).toString()).with(user(actor)))
            .andExpect(status().isOk()).andExpect(view().name("onboarding/assign-officer"))
            .andExpect(model().attributeExists("requestKey"));
        verify(service).previewAssignment(actor,ids);
        mvc.perform(post(path).with(user(actor))).andExpect(status().isForbidden());
        mvc.perform(post(path).param("clientId",ids.get(0).toString(),ids.get(1).toString()).param("revision","0","2")
            .param("requestKey",key.toString()).param("role","MANAGER").param("officerId",actor.getMemberId().toString())
            .with(user(actor)).with(csrf())).andExpect(redirectedUrl("/finance/clients/onboarding"));
        verify(service).assignClients(actor,ids,List.of(0,2),actor.getMemberId(),"MANAGER",key);
    }

    @BeforeEach void setup(){
        reset(service);mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        // A pre-removal session can still contain the old claim string.
        actor=new AppUserPrincipal(Member.builder().id(UUID.randomUUID()).saccoId("I1").stationId("B1").memberNo("STAFF-TEST").position(Position.ACCOUNTANT).staffAccessStatus(StaffAccessStatus.ACTIVE).status(MemberStatus.ACTIVE).build(),EnumSet.allOf(UserClaim.class)) {
            @Override public Set<String> getClaims(){var claims=new HashSet<>(super.getClaims());claims.add(UserClaim.CLIENT_ONBOARDING_REVIEW.name());return Set.copyOf(claims);}
        };
        client=UUID.randomUUID();revision=UUID.randomUUID();
        when(service.client(actor,client)).thenReturn(new Client(client,"CL-TEST","Example client","255712345678",null,"VERIFY",revision,1,null,false));
        when(service.latest(actor,client)).thenReturn(Optional.empty());when(service.documents(actor,client)).thenReturn(List.of());
        when(service.today()).thenReturn(LocalDate.of(2026,11,13));
    }
    @Test void registryPassesClientStatusSelectedGroupAndSortToTheService() throws Exception {
        var group=new GroupChoice(UUID.randomUUID(),"Example group");
        var records=new Page<>(List.of(new RegistryClient(client,"CL-TEST","Example client","INACTIVE","Example group","Example officer")),1,true);
        when(service.registry(actor,"Example","INACTIVE",group.id(),1,"group_desc",true)).thenReturn(new Registry(records,group));
        mvc.perform(get("/finance/clients/onboarding").with(user(actor)).param("search","Example")
                .param("status","INACTIVE").param("groupId",group.id().toString()).param("page","1").param("sort","group_desc"))
            .andExpect(status().isOk()).andExpect(view().name("onboarding/register"))
            .andExpect(model().attribute("records",records)).andExpect(model().attribute("selectedGroup",group))
            .andExpect(model().attribute("status","INACTIVE"))
            .andExpect(model().attribute("sort","group_desc"));
    }
    @Test void workspaceLoadsTheFiltersBeforeRequestingTheScopedRows() throws Exception {
        String url="/finance/clients/onboarding";
        when(service.registry(actor,"","",null,0,"number_asc",false)).thenReturn(new Registry(null,null));
        mvc.perform(get(url).with(user(actor)).header("X-Workspace-Request","1"))
            .andExpect(view().name("onboarding/register")).andExpect(model().attribute("pending",true))
            .andExpect(model().attributeDoesNotExist("records"));
        var records=new Page<RegistryClient>(List.of(),0,false);
        when(service.registry(actor,"","",null,0,"number_asc",true)).thenReturn(new Registry(records,null));
        mvc.perform(get(url).with(user(actor)).header("X-Workspace-Request","1").header("X-Requested-With","XMLHttpRequest"))
            .andExpect(view().name("onboarding/register-rows")).andExpect(model().attribute("records",records))
            .andExpect(header().string("Cache-Control","no-store"));
    }
    @Test void registryGroupLookupAcceptsSearchAndPageForSignedInStaff() throws Exception {
        var group=new GroupChoice(UUID.randomUUID(),"Example group");
        when(service.registryGroups(actor,"Example",1)).thenReturn(List.of(group));
        mvc.perform(get("/finance/clients/onboarding/group-filter-choices").with(user(actor))
                .param("search","Example").param("page","1"))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
            .andExpect(jsonPath("$[0].id").value(group.id().toString()))
            .andExpect(jsonPath("$[0].label").value("Example group"));
        mvc.perform(get("/finance/clients/onboarding/group-filter-choices")).andExpect(status().is3xxRedirection());
    }
    @Test void profileOpensWithoutReadingDocumentsOrHistoryAndHistoryPagesLoadIndependently() throws Exception {
        var path="/finance/clients/onboarding/"+client;
        var details=new ClientDetails(service.client(actor,client),null,null,true,"EXIT_REQUESTED");
        when(service.details(actor,client,null)).thenReturn(details);
        clearInvocations(service);
        mvc.perform(get(path).with(user(actor))).andExpect(status().isOk()).andExpect(view().name("onboarding/details"))
            .andExpect(model().attribute("duplicate",true)).andExpect(model().attribute("exitState","EXIT_REQUESTED"))
            .andExpect(model().attributeDoesNotExist("history","documents","decisions","reviewForm"));
        verify(service).details(actor,client,null);
        verifyNoMoreInteractions(service);
        var past=new Decision(UUID.randomUUID(),"VERIFY","Earlier recorded decision","","UNAVAILABLE","",LocalDate.of(2026,11,1),null,"",actor.getMemberId(),"Earlier reviewer",OffsetDateTime.now());
        when(service.history(actor,client,null,1)).thenReturn(new ClientHistory(List.of(past),new Page<>(List.of(),1,false)));
        mvc.perform(get(path).param("detailTab","client-history").param("page","1").header("X-Requested-With","XMLHttpRequest").with(user(actor)))
            .andExpect(status().isOk()).andExpect(view().name("onboarding/detail-panel")).andExpect(header().string("Cache-Control","no-store"))
            .andExpect(model().attributeDoesNotExist("client","revision","documents","reviewForm")).andExpect(model().attribute("decisions",List.of(past)));
        verify(service).history(actor,client,null,1);
        verifyNoMoreInteractions(service);
    }
    @Test void removedDecisionCommandsCannotBePostedWithAnOldPermissionAndValidCsrf() throws Exception {
        clearInvocations(service);
        for(String kind:List.of("VERIFY","RETURN","REJECT","REVOKE"))mvc.perform(post("/finance/clients/onboarding/"+client+"/review").with(user(actor)).with(csrf()).param("kind",kind).param("revisionId",revision.toString()))
            .andExpect(status().isNotFound());
        verifyNoInteractions(service);
    }
    @Test void historicalVersionsRemainReadOnlyAndScopedThroughTheService() throws Exception {
        var old=new Revision(revision,client,1,"RECORDED",new Profile(),actor.getMemberId(),"Earlier staff",OffsetDateTime.now());
        var details=new ClientDetails(service.client(actor,client),old,new DecisionState("REVOKE",null),false,null);
        when(service.details(actor,client,1)).thenReturn(details);
        mvc.perform(get("/finance/clients/onboarding/"+client+"/versions/1").with(user(actor))).andExpect(status().isOk()).andExpect(model().attribute("historical",true))
            .andExpect(model().attribute("revision",old)).andExpect(model().attribute("viewState","REVOKE"))
            .andExpect(model().attributeDoesNotExist("history","decisions","documents","reviewForm"));
        verify(service,never()).versionDocuments(actor,client,1);
        mvc.perform(get("/finance/clients/onboarding/"+client+"/versions/1").param("detailTab","client-documents")
            .header("X-Requested-With","XMLHttpRequest").with(user(actor))).andExpect(view().name("onboarding/detail-panel"))
            .andExpect(model().attribute("historical",true)).andExpect(model().attributeDoesNotExist("history","revision"));
        verify(service).versionDocuments(actor,client,1);
    }
    @Test void recordingAnUnassignedClientReturnsAnOfficerToTheirPortfolio() throws Exception {
        when(service.create(eq(actor),any())).thenReturn(client);
        mvc.perform(post("/finance/clients/onboarding/new").with(user(actor)).with(csrf())
                .param("profile.firstName","Example").param("profile.lastName","Client"))
            .andExpect(redirectedUrl("/finance/clients/onboarding")).andExpect(flash().attribute("successMessageCode","kyc.clientCreated"));
    }

    @Test void staffCanStillOpenAndSaveClientRecordsDirectly() throws Exception {
        when(service.canBrowseBranch(actor)).thenReturn(true);
        when(service.create(eq(actor),any())).thenReturn(client);
        mvc.perform(get("/finance/clients/onboarding/new").with(user(actor))).andExpect(status().isOk()).andExpect(model().attribute("formKind","create")).andExpect(model().attributeDoesNotExist("reviewForm"));
        mvc.perform(post("/finance/clients/onboarding/new").with(user(actor)).with(csrf()).param("profile.firstName","Example").param("profile.lastName","Client"))
            .andExpect(redirectedUrl("/finance/clients/onboarding/"+client)).andExpect(flash().attribute("successMessageCode","kyc.clientCreated"));
        mvc.perform(post("/finance/clients/onboarding/"+client+"/edit").with(user(actor)).with(csrf()).param("action","RECORDED"))
            .andExpect(redirectedUrl("/finance/clients/onboarding/"+client)).andExpect(flash().attribute("successMessageCode","kyc.profileSaved"));
        verify(service).save(eq(actor),eq(client),any());
    }
    @Test void clientRecordingStillRequiresLoginAndCsrf() throws Exception {
        mvc.perform(get("/finance/clients/onboarding/new")).andExpect(status().is3xxRedirection());
        mvc.perform(post("/finance/clients/onboarding/new").with(user(actor))).andExpect(status().isForbidden());
    }
    @Test void incomeSourceCheckboxesBindTogetherAndClearWhenNoneAreSelected() throws Exception {
        var path="/finance/clients/onboarding/"+client+"/edit";
        mvc.perform(post(path).with(user(actor)).with(csrf())
                .param("profile.incomeActivities","BUSINESS","EMPLOYMENT").param("_profile.incomeActivities","on"))
            .andExpect(redirectedUrl("/finance/clients/onboarding/"+client));
        mvc.perform(post(path).with(user(actor)).with(csrf()).param("_profile.incomeActivities","on"))
            .andExpect(redirectedUrl("/finance/clients/onboarding/"+client));
        var forms=org.mockito.ArgumentCaptor.forClass(ProfileForm.class);
        verify(service,times(2)).save(eq(actor),eq(client),forms.capture());
        var selected=forms.getAllValues().getFirst().getProfile();
        Assertions.assertEquals(List.of("BUSINESS","EMPLOYMENT"),selected.getIncomeActivities());
        Assertions.assertEquals(Boolean.TRUE,selected.getHasBusiness());
        var cleared=forms.getAllValues().getLast().getProfile();
        Assertions.assertTrue(cleared.getIncomeActivities().isEmpty());
        Assertions.assertEquals(Boolean.FALSE,cleared.getHasBusiness());
    }
    @Configuration @EnableWebMvc static class Config {
        @Bean("access") @Primary AccessControlService access(){return new AccessControlService();}
        @Bean OnboardingService service(){return mock(OnboardingService.class);}
        @Bean ClientImportService imports(){return mock(ClientImportService.class);}
        @Bean ClientImportController clientImports(ClientImportService imports){return new ClientImportController(imports);}
        @Bean OnboardingController controller(OnboardingService service){return new OnboardingController(service);}
        @Bean PortfolioAssignmentController assignments(OnboardingService service){return new PortfolioAssignmentController(service);}
    }
}
