package com.sacco.mvp.clients.onboarding.service;

import com.sacco.mvp.support.ResourceTableSort;

import com.sacco.mvp.accounting.service.GeneralLedgerService;
import com.sacco.mvp.clients.onboarding.dto.OnboardingDtos.*;
import com.sacco.mvp.clients.onboarding.repository.OnboardingRepository;
import com.sacco.mvp.domain.AuditEventStatus;
import com.sacco.mvp.domain.Position;
import com.sacco.mvp.domain.UserClaim;
import com.sacco.mvp.security.MissingPermissionException;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.*;
import com.sacco.mvp.web.form.MemberRegistrationForm;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.ObjectMapper;
import javax.imageio.ImageIO;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;

@Service
@RequiredArgsConstructor
public class OnboardingService {
    public static final List<Position> OFFICER_ROLES = Position.staffAssignableRoles()
        .stream().filter(role->!role.isSuperAdminRole()).toList();
    public static final Set<String> IDENTITY_TYPES=Set.of("NATIONAL_ID","PASSPORT","VOTER_ID","DRIVING_LICENCE","OTHER");
    public static final Set<String> DOCUMENT_CATEGORIES=Set.of("IDENTITY","ADDRESS","ACTIVITY","CONSENT","PROFILE_PHOTO","SPOUSE_PHOTO");
    public static final Set<String> PHOTO_CATEGORIES=Set.of("PROFILE_PHOTO","SPOUSE_PHOTO");
    public static final String[] PERSONAL_FIELDS={"identityType","issuingCountry","identityNumber","birthDate","identityExpiresOn","identityNoExpiry","address","activity","incomeActivities","activityAddress","sourceOfFunds","gender","maritalStatus","dependants","familiarName","groupId","postalAddress","city","ward","villageStreet","nearbyPlace","hasBusiness","businessName","businessTin","businessType","businessLocation","businessWard","businessCity","businessLicence","otherIncomeSources","dailySales","dailyExpenditure","monthlyIncome","employerName","spouseName","spouseRelationship","spousePhone","spouseWork","spouseWorkLocation","bankName","bankAccountName","bankAccountNumber","employeeNumber"};
    private final OnboardingRepository records;
    private final com.sacco.mvp.grouplending.service.GroupLendingService groups;
    private final GeneralLedgerService access;
    private final MemberRegistrationService registration;
    private final StoredUploadStorageService uploads;
    private final ApplicationClock clock;
    private final AuditService audit;
    private final ObjectMapper json;
    private final PlatformTransactionManager transactions;

    public void authorize(AppUserPrincipal a,String action) {
        access.requireActor(a,"CLIENT_ONBOARDING_VIEW");
        if(!action.equals("VIEW"))access.requireActor(a,"CLIENT_ONBOARDING_"+action);
    }

    @Transactional(readOnly=true)
    public OfficerState officerState(AppUserPrincipal actor,UUID client) {
        access.requireActor(actor,"LOAN_RECORDING_CREATE");
        access.requirePortfolioClient(actor,client);
        return records.officerState(actor,client);
    }

    @Transactional(readOnly=true)
    public List<OfficerChoice> officerChoices(AppUserPrincipal actor,String role,String search,int page,UUID selected) {
        access.requireActor(actor,"LOAN_RECORDING_CREATE");
        check(OFFICER_ROLES.stream().anyMatch(r->r.name().equals(role)) && search.length()<=100,"query");
        page(page);
        return records.officerChoices(actor,role,search.strip(),page,selected,false);
    }

    @Transactional
    public void assignOfficer(AppUserPrincipal actor,UUID client,UUID key,OfficerChange change) {
        access.requireActor(actor,"LOAN_RECORDING_CREATE");
        if(client==null || !client.equals(change.getClientId()) || change.getOfficerId()==null || change.getRevision()==null
                || change.getRevision()<0 || OFFICER_ROLES.stream().noneMatch(r->r.name().equals(change.getRole())))
            throw new IllegalArgumentException("recording.error.officer");
        if(change.getRevision()>0) {
            access.requireActor(actor,"CLIENT_ONBOARDING_UPDATE");
            if(!change.isConfirmed())throw new IllegalArgumentException("recording.error.handover");
        }
        records.lockOfficerClient(actor,client);
        if(records.assignedByRequest(actor,key,change))return;
        access.requirePortfolioClient(actor,client);
        if(records.officerState(actor,client).revision()!=change.getRevision())
            throw new IllegalArgumentException("recording.error.officerChanged");
        if(records.officerChoices(actor,change.getRole(),"",0,change.getOfficerId(),true).isEmpty())
            throw new IllegalArgumentException("recording.error.officer");
        records.assignOfficer(actor,key,change,today(),clock.now());
    }
    public boolean canBrowseBranch(AppUserPrincipal actor) { return access.portfolioOfficer(actor)==null; }

    private Set<UserClaim> assignmentAccess(AppUserPrincipal actor) {
        var claims=access.actorClaims(actor);
        MissingPermissionException.requireAll(claims::contains,UserClaim.CLIENT_ONBOARDING_VIEW,UserClaim.CLIENT_ONBOARDING_ASSIGN);
        return claims;
    }

    @Transactional(readOnly=true)
    public List<OfficerChoice> assignmentOfficers(AppUserPrincipal actor,String role,String search,int page,UUID selected) {
        assignmentAccess(actor);
        check(OFFICER_ROLES.stream().anyMatch(p->p.name().equals(role)) && search.length()<=100,"query");
        page(page);
        return records.officerChoices(actor,role,search.strip(),page,selected,false);
    }

    private UUID[] assignmentIds(List<UUID> ids) {
        if(ids==null || ids.isEmpty() || ids.size()>25 || ids.stream().anyMatch(Objects::isNull)
                || new HashSet<>(ids).size()!=ids.size())throw new IllegalArgumentException("officer.batch.selection");
        return ids.toArray(UUID[]::new);
    }

    @Transactional(readOnly=true)
    public List<AssignmentClient> previewAssignment(AppUserPrincipal actor,List<UUID> clients) {
        var grants=assignmentAccess(actor);
        return assignmentClients(actor,assignmentIds(clients),grants);
    }

    private List<AssignmentClient> assignmentClients(AppUserPrincipal actor,UUID[] ids,Set<UserClaim> grants) {
        var rows=records.assignmentClients(actor,ids);
        if(rows.size()!=ids.length)throw new org.springframework.security.access.AccessDeniedException("Client unavailable");
        if(!grants.contains(UserClaim.OTHER_OFFICER_PORTFOLIOS_VIEW)
                && rows.stream().anyMatch(c->!actor.getMemberId().equals(c.currentOfficer())))
            throw new MissingPermissionException(UserClaim.OTHER_OFFICER_PORTFOLIOS_VIEW);
        return rows;
    }

    @Transactional(timeout=15)
    public void assignClients(AppUserPrincipal actor,List<UUID> clients,List<Integer> revisions,UUID officer,String role,UUID requestKey) {
        var grants=assignmentAccess(actor);
        UUID[] ids=assignmentIds(clients);
        if(requestKey==null || revisions==null || revisions.size()!=ids.length || revisions.stream().anyMatch(v->v==null || v<0))
            throw new IllegalArgumentException("officer.batch.selection");
        if(officer==null || OFFICER_ROLES.stream().noneMatch(p->p.name().equals(role))
                || records.officerChoices(actor,role,"",0,officer,true).isEmpty())
            throw new IllegalArgumentException("recording.error.officer");
        Map<UUID,Integer> expected=new LinkedHashMap<>();
        for(int i=0;i<ids.length;i++)expected.put(ids[i],revisions.get(i));
        if(!records.startOfficerBatch(actor,requestKey,officer,role,expected))return;
        records.lockAssignmentClients(actor,ids);
        var rows=assignmentClients(actor,ids,grants);
        if(rows.stream().anyMatch(c->expected.get(c.id())!=c.revision()))
            throw new IllegalArgumentException("officer.batch.changed");
        records.applyOfficerBatch(actor,requestKey,today(),clock.now());
    }

    public void requirePortfolioLoan(AppUserPrincipal actor, UUID loan) { access.requirePortfolioLoan(actor,loan); }

    public LocalDate today() {return clock.today();}
    @Transactional(readOnly=true)
    public LoanProfile loanProfile(AppUserPrincipal actor,UUID client) {
        access.requireActor(actor,"LOAN_RECORDING_CREATE");
        access.requirePortfolioClient(actor,client);
        return records.loanProfile(actor,client).orElse(new LoanProfile(null,null,null,null,"","","","",""));
    }
    @Transactional(readOnly=true) public ContactCheck checkContact(AppUserPrincipal a,UUID client,String field,String value) {
        authorize(a,client==null?"CREATE":"UPDATE");
        if(client!=null)access.requirePortfolioClient(a,client);
        check(Set.of("phone","email").contains(field),"query");
        if(value==null || value.length()>(field.equals("phone")?16:255))return new ContactCheck(false,false);
        String normalized=value.strip().toLowerCase(Locale.ROOT);
        if(field.equals("phone"))normalized=TanzaniaPhoneNumber.normalizeOptional(value);
        if(normalized==null || (field.equals("phone") && normalized.isBlank()) || (field.equals("email") && !normalized.isBlank() && !normalized.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")))return new ContactCheck(false,false);
        return new ContactCheck(true,registration.contactRegistered(a,client,field,normalized));
    }
    @Transactional(readOnly=true)
    public Registry registry(AppUserPrincipal actor,String search,String status,UUID groupId,int page,String sort) {
        return registry(actor,search,status,groupId,page,sort,true);
    }
    @Transactional(readOnly=true)
    public Registry registry(AppUserPrincipal actor,String search,String status,UUID groupId,int page,String sort,boolean loadRows) {
        authorize(actor,"VIEW");check(search!=null&&search.length()<=100,"query");page(page);
        check(Set.of("","ACTIVE","INACTIVE","EXIT_REQUESTED","CLOSED").contains(status),"query");
        var fields=Map.of("number","m.member_no","name","m.full_name","state","client_status","group","group_names","officer","officer_name");
        var order=clientOrder(sort,fields)+ResourceTableSort.secondary("client-onboarding",fields);
        var selectedGroup=groupId==null?null:records.registryGroup(actor,groupId)
            .orElseThrow(()->new org.springframework.security.access.AccessDeniedException("Group unavailable"));
        if (!loadRows) return new Registry(null,selectedGroup);
        var rows=records.registry(actor,search,status,groupId,page,order,today(),access.portfolioOfficer(actor));
        return new Registry(new Page<>(rows.stream().limit(25).toList(),page,rows.size()>25),selectedGroup);
    }
    @Transactional(readOnly=true)
    public ClientDetails details(AppUserPrincipal actor, UUID id, Integer sequence) {
        var client = client(actor,id);
        if (sequence != null) {
            var revision = records.version(actor,id,sequence);
            var state = records.lastDecisionState(revision.id()).orElse(new DecisionState(revision.mode(),null));
            return new ClientDetails(client,revision,state,false,null);
        }
        var revision = records.latest(actor,id);
        String identity = revision.map(r -> identity(r.profile())).orElse("");
        boolean duplicate = !identity.isBlank() && records.duplicate(actor.getSaccoId(),identity,id);
        return new ClientDetails(client,revision.orElse(null),null,duplicate,records.exitState(actor,id));
    }
    @Transactional(readOnly=true)
    public List<GroupChoice> registryGroups(AppUserPrincipal actor,String search,int page) {
        authorize(actor,"VIEW");
        check(search!=null&&search.length()<=100,"query");page(page);
        return records.registryGroups(actor,search.strip().toLowerCase(Locale.ROOT),page);
    }
    @Transactional(readOnly=true)
    public Page<Client> clients(AppUserPrincipal a,String search,String state,int page,String sort) {
        authorize(a,"VIEW");check(search!=null&&search.length()<=100,"query");page(page);
        check(Set.of("","NOT_STARTED","DRAFT","RECORDED","SUBMITTED","VERIFY","RETURN","REJECT","REVOKE","EXPIRED","STALE").contains(state),"query");
        var order=clientOrder(sort,Map.of("number","member_no","name","full_name","state","state","due","review_due"));
        var rows=records.clients(a.getSaccoId(),a.getStationId(),search,state,page,order,today(),access.portfolioOfficer(a));
        return new Page<>(rows.stream().limit(25).toList(),page,rows.size()>25);
    }
    private static String clientOrder(String sort, Map<String,String> columns) {
        String value=sort==null||sort.isBlank()?"number_asc":sort;
        int split=value.lastIndexOf('_');check(split>0,"query");
        String column=columns.get(value.substring(0,split)),direction=value.substring(split+1);
        check(column!=null&&Set.of("asc","desc").contains(direction),"query");
        return column+" "+direction+" nulls last";
    }
    @Transactional(readOnly=true)
    public Page<Client> branchClients(com.sacco.mvp.branches.service.BranchService.ReadScope scope,String search,int page,String sort) {
        scope.require(com.sacco.mvp.domain.UserClaim.CLIENT_ONBOARDING_VIEW);
        page(page);
        check(search!=null && search.length()<=100,"search");
        String order=switch(sort) {
            case "number_desc" -> "member_no desc";
            case "name_asc" -> "full_name asc";
            case "name_desc" -> "full_name desc";
            case "status_asc" -> "state asc";
            case "status_desc" -> "state desc";
            case "number_asc" -> "member_no asc";
            default -> throw new IllegalArgumentException("branches.error.filter");
        };
        order+=ResourceTableSort.secondary("other-branch-records",Map.of("number","member_no","name","full_name","status","state"));
        var rows=records.clients(scope.institution(),scope.branch().id(),search,"",page,order,today(),scope.portfolioOfficer());
        return new Page<>(rows.stream().limit(25).toList(),page,rows.size()>25);
    }

    @Transactional(readOnly=true)
    public Client branchClient(com.sacco.mvp.branches.service.BranchService.ReadScope scope,UUID client) {
        scope.require(com.sacco.mvp.domain.UserClaim.CLIENT_ONBOARDING_VIEW);
        access.requirePortfolioClient(scope,client);
        return records.client(scope.institution(),scope.branch().id(),client,today());
    }

    @Transactional(readOnly=true) public Client client(AppUserPrincipal a,UUID client) {authorize(a,"VIEW");access.requirePortfolioClient(a,client);return records.client(a,client,today());}
    @Transactional(readOnly=true) public Optional<Revision> latest(AppUserPrincipal a,UUID client) {client(a,client);return records.latest(a,client);}
    @Transactional(readOnly=true) public Revision version(AppUserPrincipal a,UUID client,int sequence) {client(a,client);return records.version(a,client,sequence);}
    @Transactional(readOnly=true) public List<Document> versionDocuments(AppUserPrincipal a,UUID client,int sequence) {return records.attachments(version(a,client,sequence).id());}
    @Transactional(readOnly=true) public List<Document> documents(AppUserPrincipal a,UUID client) {var c=client(a,client);return c.revisionId()==null?List.of():records.attachments(c.revisionId());}
    @Transactional(readOnly=true)
    public ClientHistory history(AppUserPrincipal actor, UUID id, Integer sequence, int page) {
        UUID revision = sequence == null ? client(actor,id).revisionId() : version(actor,id,sequence).id();
        page(page);
        var decisions = revision == null ? List.<Decision>of() : records.decisions(revision);
        var rows = records.history(actor,id,page);
        return new ClientHistory(decisions,new Page<>(rows.stream().limit(25).toList(),page,rows.size()>25));
    }

    public UUID create(AppUserPrincipal a,CreateForm f) {
        authorize(a,"CREATE");var enrollment=f.getEnrollGroupId()!=null?f.getEnrollGroupId():f.getProfile()==null?null:f.getProfile().getGroupId();if(enrollment!=null)groups.authorize(a,"UPDATE");check(f.getDocuments()!=null&&f.getDocuments().size()<=DocumentForm.MAX_FILES,"uploadLimit");
        var documents=new ArrayList<PreparedCreationDocument>();long bytes=0;
        for(var document:f.getDocuments()) {
            check(document!=null,"file");if(document.getFile()==null||document.getFile().isEmpty())continue;
            check(DOCUMENT_CATEGORIES.contains(document.getCategory()),"category");
            check(!PHOTO_CATEGORIES.contains(document.getCategory())||document.getExpiresOn()==null,"photoExpiry");
            check(document.getExpiresOn()==null||!document.getExpiresOn().isBefore(today()),"documentExpiry");
            var content=prepare(document.getFile());bytes+=content.bytes().length;check(bytes<=DocumentForm.MAX_TOTAL_BYTES,"uploadLimit");
            var metadata=new DocumentForm();metadata.setRequestKey(UUID.nameUUIDFromBytes((f.getRequestKey()+"/document/"+documents.size()).getBytes(StandardCharsets.UTF_8)));metadata.setCategory(document.getCategory());metadata.setExpiresOn(document.getExpiresOn());
            documents.add(new PreparedCreationDocument(metadata,content,hash(content.bytes())));
        }
        var tx=new TransactionTemplate(transactions);tx.setTimeout(30);
        return tx.execute(status->create(a,f,documents));
    }
    private record PreparedCreationDocument(DocumentForm metadata,Download content,String checksum) {}
    private UUID create(AppUserPrincipal a,CreateForm f,List<PreparedCreationDocument> documents) {
        authorize(a,"CREATE");check(f.getProfile()!=null,"profile");text(f.getName(),255,"name",true);validateEmail(f.getEmail());
        check(f.getName().strip().split("\\s+").length>=2,"name");
        if(f.getEnrollGroupId()!=null){check(f.getProfile().getGroupId()==null||f.getEnrollGroupId().equals(f.getProfile().getGroupId()),"group");f.getProfile().setGroupId(f.getEnrollGroupId());}
        boolean structured=!f.getProfile().getFirstName().isBlank()||!f.getProfile().getLastName().isBlank();if(structured)names(f.getProfile());
        try {String phone=TanzaniaPhoneNumber.normalizeRequired(f.getPhone());f.setPhone(phone);if(structured)f.getProfile().setPhone(phone);}catch(IllegalStateException e){throw invalid("phone");}
        String hash=documents.isEmpty()?hash(f):hash(List.of(f,documents.stream().map(d->List.of(d.metadata().getCategory(),Objects.toString(d.metadata().getExpiresOn(),""),d.content().name(),d.checksum())).toList()));var old=retry(a,"client_onboarding_creation",f.getRequestKey(),hash);if(old.isPresent())return records.created(old.get());
        var form=new MemberRegistrationForm();form.setEmail(f.getEmail());form.setPhone(f.getPhone());form.setEmployeeNumber(f.getProfile().getEmployeeNumber());form.setSaccoId(a.getSaccoId());form.setStationId(a.getStationId());
        UUID client;
        try {client=registration.registerAssisted(form,f.getName(),a.getSaccoId(),a.getStationId()).getId();}catch(IllegalStateException e){throw new IllegalArgumentException("kyc.error.registration",e);}
        records.creation(a,client,UUID.randomUUID(),f.getRequestKey(),hash,clock.now());event(a,client,"CLIENT_ASSISTED_REGISTRATION");
        if(structured||!documents.isEmpty()){var profile=new ProfileForm();profile.setRequestKey(f.getRequestKey());profile.setAction("RECORDED");profile.setProfile(json.readValue(json.writeValueAsString(f.getProfile()),Profile.class));saveRevision(a,client,profile,hash(List.of(client,profile)));}
        if(!documents.isEmpty()) {
            var c=records.client(a,client,today());
            for(var document:documents) {
                UUID id=UUID.randomUUID();var content=document.content();var metadata=document.metadata();metadata.setRevisionId(c.revisionId());
                var upload=uploads.store(null,"CLIENT_KYC",id.toString(),metadata.getCategory(),content.name(),content.contentType(),content.bytes());
                records.document(a,client,c.revisionId(),id,upload.getId(),metadata,hash(List.of(client,metadata,document.checksum())),clock.now());event(a,client,"CLIENT_KYC_DOCUMENT");
            }
        }
        var groupId=f.getEnrollGroupId()!=null?f.getEnrollGroupId():f.getProfile().getGroupId();
        if(groupId!=null){var membership=new com.sacco.mvp.grouplending.dto.GroupLendingDtos.MemberForm();membership.setClientId(client);membership.setStartsOn(today());membership.setEvidence("Staff registration / "+f.getRequestKey());membership.setRequestKey(UUID.nameUUIDFromBytes((f.getRequestKey()+"/group").getBytes(StandardCharsets.UTF_8)));groups.addMember(a,groupId,membership);}
        return client;
    }
    @Transactional(readOnly=true) public ProfileForm profileForm(AppUserPrincipal a,UUID id) {
        authorize(a,"UPDATE");access.requirePortfolioClient(a,id);var c=records.client(a,id,today());var f=new ProfileForm();f.setExpectedSequence(c.sequence());var latest=records.latest(a,id);latest.ifPresent(r->f.setProfile(r.profile()));
        var profile=f.getProfile();
        profile.setSourceOfFunds(Objects.toString(fundsChoice(profile.getSourceOfFunds()),""));
        var sources=new LinkedHashSet<>(profile.getIncomeActivities());
        boolean businessAdded=Boolean.TRUE.equals(profile.getHasBusiness())&&sources.add("BUSINESS");
        boolean employmentAdded=profile.getEmployerName()!=null&&!profile.getEmployerName().isBlank()&&sources.add("EMPLOYMENT");
        if(businessAdded||employmentAdded)profile.setIncomeActivities(List.copyOf(sources));
        identityFields(profile,c);profile.setEmployeeNumber(registration.employeeNumber(a,id));return f;
    }

    @Transactional(readOnly=true) public List<GroupChoice> groups(AppUserPrincipal a,UUID client,String search,int page) {
        if(client==null)authorize(a,"CREATE");else client(a,client);
        text(search,100,"query",false);page(page);return records.groups(a,search,page);
    }
    @Transactional(timeout=20)
    public UUID save(AppUserPrincipal a,UUID client,ProfileForm f) {
        authorize(a,"UPDATE");access.requirePortfolioClient(a,client);records.client(a,client,today());
        check("RECORDED".equals(f.getAction()),"action");
        String hash=hash(List.of(client,f));var old=retry(a,"client_onboarding_revision",f.getRequestKey(),hash);if(old.isPresent())return old.get();
        var command=json.readValue(json.writeValueAsString(f),ProfileForm.class);
        check(command.getProfile()!=null,"profile");var p=command.getProfile();standardNotice(p,records.notice());p.setSelfService(false);
        records.latest(a,client).map(r->records.documents(r.id())).orElse(List.of()).stream()
            .filter(d->"CONSENT".equals(d.category())).findFirst().ifPresent(d->{
                p.setConsentReference("Client consent document / "+d.id());
                p.setConsentOn(d.recordedAt().atZoneSameInstant(ZoneId.of("Africa/Dar_es_Salaam")).toLocalDate());
            });
        return saveRevision(a,client,command,hash);
    }
    private UUID saveRevision(AppUserPrincipal a,UUID client,ProfileForm f,String hash) {
        records.client(a,client,today());var old=retry(a,"client_onboarding_revision",f.getRequestKey(),hash);if(old.isPresent())return old.get();
        records.lock(client);var c=records.client(a,client,today());

        check(c.sequence()==f.getExpectedSequence(),"changed");
        check(f.getProfile()!=null,"profile");var p=json.readValue(json.writeValueAsString(f.getProfile()),Profile.class);
        String funds=fundsChoice(p.getSourceOfFunds());check(funds!=null,"sourceOfFunds");
        if(funds.isEmpty()&&c.sequence()>0){
            funds=records.latest(a,client).map(r->r.profile().getSourceOfFunds())
                .filter(previous->fundsChoice(previous)==null).orElse("");
        }
        p.setSourceOfFunds(funds);
        if(!p.getFirstName().isBlank()||!p.getLastName().isBlank()) {
            names(p);String fullName=java.util.stream.Stream.of(p.getFirstName(),p.getMiddleName(),p.getLastName()).filter(v->!v.isBlank()).map(String::strip).collect(java.util.stream.Collectors.joining(" "));
            try{registration.correctProvisionalContact(a,client,fullName,p.getPhone(),p.getEmail());}catch(IllegalStateException e){throw invalid("registration");}
            c=records.client(a,client,today());
        }
        registration.employeeNumber(a,client,p.getEmployeeNumber());
        identityFields(p,c);p.setGroupName(p.getGroupId()==null?"":records.group(a,p.getGroupId()).orElseThrow(()->invalid("groupId")).label());
        p.setFullName(c.name());p.setPhone(c.phone());p.setEmail(c.email());p.setClientNumber(c.number());validate(p);
        check(c.phone()!=null&&c.phone().matches("255[0-9]{9}"),"phone");
        UUID id=UUID.randomUUID();records.revision(a,client,id,c.sequence()+1,f.getAction(),p,identity(p),f.getRequestKey(),hash,clock.now());records.copyDocuments(a,client,c.revisionId(),id);
        event(a,client,"CLIENT_KYC_"+f.getAction());return id;
    }
    public UUID attach(AppUserPrincipal a,UUID client,DocumentForm f,MultipartFile file) {
        authorize(a,"UPDATE");access.requirePortfolioClient(a,client);records.client(a,client,today());return attachStaff(a,client,f,file);
    }
    private UUID attachStaff(AppUserPrincipal a,UUID client,DocumentForm f,MultipartFile file) {
        records.client(a,client,today());check(f.getRevisionId()!=null&&f.getRequestKey()!=null,"request");check(DOCUMENT_CATEGORIES.contains(f.getCategory()),"category");
        boolean photo=PHOTO_CATEGORIES.contains(f.getCategory());check(!photo||f.getExpiresOn()==null,"photoExpiry");
        check(f.getExpiresOn()==null||!f.getExpiresOn().isBefore(today()),"documentExpiry");
        var content=prepare(file);String hash=hash(List.of(client,f,hash(content.bytes())));
        var tx=new TransactionTemplate(transactions);tx.setTimeout(20);
        return tx.execute(status->{
            authorize(a,"UPDATE");access.requirePortfolioClient(a,client);records.client(a,client,today());var old=retry(a,"client_onboarding_document",f.getRequestKey(),hash);if(old.isPresent())return old.get();
            var before=records.uploadUsage(a,client);check(before.files()<DocumentForm.MAX_FILES&&before.bytes()+content.bytes().length<=DocumentForm.MAX_TOTAL_BYTES,"uploadLimit");
            UUID id=UUID.randomUUID();var upload=uploads.store(null,"CLIENT_KYC",id.toString(),f.getCategory(),content.name(),content.contentType(),content.bytes());
            records.lock(client);var c=records.client(a,client,today());check((c.state().equals("DRAFT")||c.state().equals("RECORDED"))&&f.getRevisionId().equals(c.revisionId()),"changed");
            var usage=records.uploadUsage(a,client);check(usage.files()<DocumentForm.MAX_FILES&&usage.bytes()+content.bytes().length<=DocumentForm.MAX_TOTAL_BYTES,"uploadLimit");
            records.document(a,client,c.revisionId(),id,upload.getId(),f,hash,clock.now());event(a,client,"CLIENT_KYC_DOCUMENT");return id;
        });
    }
    @Transactional(timeout=15)
    public Download download(AppUserPrincipal a,UUID client,UUID document) {
        authorize(a,"DOCUMENTS");access.requirePortfolioClient(a,client);records.client(a,client,today());UUID uploadId=records.upload(a,client,document);
        var upload=uploads.load(uploadId,"CLIENT_KYC",document.toString());
        check(upload.getContent().length<=5*1024*1024&&uploads.verify(upload,upload.getContent()),"file");
        event(a,client,"CLIENT_KYC_DOCUMENT_READ");return new Download(upload.getContent(),upload.getContentType(),upload.getOriginalName());
    }
    @Transactional(timeout=15) public Download photo(AppUserPrincipal a,UUID client,UUID document) {
        authorize(a,"DOCUMENTS");access.requirePortfolioClient(a,client);records.client(a,client,today());check(records.photo(a,client,document),"photoFile");return download(a,client,document);
    }

    @Transactional(readOnly=true)
    public Notice staffNotice(AppUserPrincipal a) {authorize(a,"UPDATE");return records.notice();}

    @Transactional(readOnly=true) public DocumentForm documentForm(AppUserPrincipal a,UUID client) {authorize(a,"UPDATE");access.requirePortfolioClient(a,client);var c=records.client(a,client,today());check(Set.of("DRAFT","RECORDED").contains(c.state()),"state");return uploadForm(a,c);}
    private DocumentForm uploadForm(AppUserPrincipal a,Client c) {var usage=records.uploadUsage(a,c.id());var f=new DocumentForm();f.setRevisionId(c.revisionId());f.setRemainingFiles((int)Math.max(0,DocumentForm.MAX_FILES-usage.files()));f.setRemainingBytes(Math.max(0,DocumentForm.MAX_TOTAL_BYTES-usage.bytes()));return f;}

    private void standardNotice(Profile p,Notice n) {
        p.setNoticeId(n.id());p.setNoticeVersion(n.version());p.setNoticeEnglish(n.english());p.setNoticeKiswahili(n.kiswahili());p.setLawfulBasis("CONSENT");
        p.setRetentionReference("");p.setRetentionReviewOn(null);p.setConsentReference("");p.setConsentOn(null);
        p.setNoticeAcknowledged(false);p.setDeclarationAccepted(false);p.setAcknowledgedAt(null);
    }

    private void identityFields(ClientProfile p,Client c) {
        String[] parts=c.name().strip().split("\\s+");p.setFirstName(parts[0]);p.setLastName(parts.length>1?parts[parts.length-1]:"");
        p.setMiddleName(parts.length>2?String.join(" ",Arrays.copyOfRange(parts,1,parts.length-1)):"");p.setPhone(Objects.toString(c.phone(),""));p.setEmail(Objects.toString(c.email(),""));
    }
    private void names(ClientProfile p) {
        validateNamePart(p.getFirstName(),"firstName",true);
        validateNamePart(p.getLastName(),"lastName",true);
        validateNamePart(p.getMiddleName(),"middleName",false);
    }

    static void validateNamePart(String value,String field,boolean required) {
        text(value,80,field,required);
        check(value.isBlank() || value.strip().matches("\\S+"),"nameParts");
    }

    static void validateEmail(String value) {
        text(value,255,"email",false);
        check(value.isBlank() || value.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+"),"email");
    }
    private void validate(Profile p) {
        if(Boolean.FALSE.equals(p.getHasBusiness())) {
            p.setBusinessName("");p.setBusinessType("");p.setBusinessTin("");p.setBusinessLicence("");p.setBusinessLocation("");p.setBusinessWard("");p.setBusinessCity("");p.setDailySales(null);p.setDailyExpenditure(null);
        }
        if(Set.of("SINGLE","DIVORCED","WIDOWED").contains(p.getMaritalStatus())) {
            p.setSpouseName("");p.setSpouseRelationship("");p.setSpousePhone("");p.setSpouseWork("");p.setSpouseWorkLocation("");
        }
        text(p.getGender(),20,"gender",false);check(p.getGender().isBlank()||Set.of("MALE","FEMALE","OTHER","NOT_DISCLOSED").contains(p.getGender()),"gender");
        text(p.getMaritalStatus(),20,"maritalStatus",false);check(p.getMaritalStatus().isBlank()||Set.of("SINGLE","MARRIED","DIVORCED","SEPARATED","WIDOWED","NOT_DISCLOSED").contains(p.getMaritalStatus()),"maritalStatus");
        check(p.getDependants()==null||p.getDependants()>=0&&p.getDependants()<=100,"dependants");
        var fields=new LinkedHashMap<String,String>();fields.put("employerName",p.getEmployerName());fields.put("familiarName",p.getFamiliarName());fields.put("postalAddress",p.getPostalAddress());fields.put("city",p.getCity());fields.put("ward",p.getWard());fields.put("villageStreet",p.getVillageStreet());fields.put("nearbyPlace",p.getNearbyPlace());fields.put("businessName",p.getBusinessName());fields.put("businessType",p.getBusinessType());fields.put("businessLocation",p.getBusinessLocation());fields.put("businessWard",p.getBusinessWard());fields.put("businessCity",p.getBusinessCity());fields.put("spouseName",p.getSpouseName());fields.put("spouseRelationship",p.getSpouseRelationship());fields.put("spouseWork",p.getSpouseWork());fields.put("spouseWorkLocation",p.getSpouseWorkLocation());fields.put("bankName",p.getBankName());fields.put("bankAccountName",p.getBankAccountName());
        fields.forEach((field,value)->text(value,255,field,false));text(p.getBusinessTin(),50,"businessTin",false);text(p.getBusinessLicence(),100,"businessLicence",false);text(p.getOtherIncomeSources(),1000,"otherIncomeSources",false);
        text(p.getBankAccountNumber(),80,"bankAccountNumber",false);check(p.getBankAccountNumber().isBlank()||p.getBankAccountNumber().matches("[A-Za-z0-9 /._-]+"),"bankAccountNumber");
        money(p.getDailySales(),"dailySales");money(p.getDailyExpenditure(),"dailyExpenditure");money(p.getMonthlyIncome(),"monthlyIncome");text(p.getSpousePhone(),32,"spousePhone",false);
        if(!p.getSpousePhone().isBlank())try{p.setSpousePhone(TanzaniaPhoneNumber.normalizeRequired(p.getSpousePhone()));}catch(IllegalStateException e){throw invalid("spousePhone");}
        text(p.getIdentityType(),30,"identityType",false);check(p.getIdentityType().isEmpty()||IDENTITY_TYPES.contains(p.getIdentityType()),"identityType");
        text(p.getIssuingCountry(),2,"issuingCountry",false);check(p.getIssuingCountry().isEmpty()||Arrays.asList(Locale.getISOCountries()).contains(p.getIssuingCountry()),"issuingCountry");
        text(p.getIdentityNumber(),64,"identityNumber",false);check(p.getIdentityNumber().isEmpty()||p.getIdentityNumber().matches("[A-Za-z0-9 /-]{4,64}"),"identityNumber");
        check(p.getBirthDate()==null||!p.getBirthDate().isAfter(today())&&p.getBirthDate().getYear()>=1901,"birthDate");
        check(!(p.isIdentityNoExpiry()&&p.getIdentityExpiresOn()!=null),"identityExpiry");
        text(p.getAddress(),1000,"address",false);text(p.getActivity(),1000,"activity",false);text(p.getActivityAddress(),1000,"activityAddress",false);text(p.getSourceOfFunds(),1000,"sourceOfFunds",false);
        text(p.getNoticeVersion(),100,"noticeVersion",false);text(p.getConsentReference(),1000,"consentReference",false);text(p.getLawfulBasis(),30,"lawfulBasis",false);
        check(p.getLawfulBasis().isEmpty()||Set.of("CONSENT","CONTRACT","LEGAL_OBLIGATION").contains(p.getLawfulBasis()),"lawfulBasis");
        check(p.getConsentOn()==null||!p.getConsentOn().isAfter(today())&&p.getConsentOn().getYear()>=1901,"consentOn");
        text(p.getRetentionReference(),500,"retentionReference",false);text(p.getLegalHoldReference(),500,"legalHoldReference",false);
    }
    private void money(java.math.BigDecimal value,String field) {check(value==null||value.signum()>=0&&value.scale()<=2&&value.compareTo(new java.math.BigDecimal("9999999999999999.99"))<=0,field);}
    private static String fundsChoice(String value){
        if(value==null||value.isBlank())return "";
        return switch(value.strip().toLowerCase(Locale.ROOT)){
            case "salary"->"Salary";
            case "business"->"Business";
            case "allowance"->"Allowance";
            case "investment"->"Investment";
            default->null;
        };
    }
    private Download prepare(MultipartFile f) {
        check(f!=null&&!f.isEmpty()&&f.getSize()<=DocumentForm.MAX_FILE_BYTES,"file");
        try {
            byte[] bytes;try(var input=f.getInputStream()){bytes=input.readNBytes(DocumentForm.MAX_FILE_BYTES+1);}check(bytes.length>0&&bytes.length<=DocumentForm.MAX_FILE_BYTES,"file");
            String original=Objects.toString(f.getOriginalFilename(),"").replace('\\','/');original=original.substring(original.lastIndexOf('/')+1);text(original,255,"file",true);String name=original.toLowerCase(Locale.ROOT);
            boolean png=name.endsWith(".png"),jpg=name.endsWith(".jpg")||name.endsWith(".jpeg");check(png||jpg,"file");
            try(var in=ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
                var readers=ImageIO.getImageReaders(in);check(readers.hasNext(),"file");var reader=readers.next();
                try {reader.setInput(in);String format=reader.getFormatName();check((png&&format.equalsIgnoreCase("png"))||(jpg&&format.equalsIgnoreCase("JPEG")),"file");check((long)reader.getWidth(0)*reader.getHeight(0)<=9_000_000,"file");check(reader.read(0)!=null,"file");}finally{reader.dispose();}
            }
            return new Download(bytes,png?"image/png":"image/jpeg",original);
        } catch(IOException|RuntimeException e) {if(e instanceof IllegalArgumentException i&&Objects.toString(i.getMessage(),"").startsWith("kyc.error."))throw i;throw invalid("file");}
    }
    private Optional<UUID> retry(AppUserPrincipal a,String table,UUID key,String hash) {check(key!=null,"request");records.lock(table+"/"+a.getSaccoId()+"/"+a.getStationId()+"/"+key);return records.retry(a,table,key,hash);}
    private void event(AppUserPrincipal a,UUID client,String action) {audit.logEvent("CLIENT_KYC",client,action,a.getMemberId(),AuditEventStatus.SUCCESS,action,"CLIENT",client.toString(),a.getSaccoId(),a.getStationId(),Map.of());}
    private String identity(Profile p) {if(p.getIdentityType().isBlank()||p.getIssuingCountry().isBlank()||p.getIdentityNumber().isBlank())return "";return digest((p.getIdentityType()+"/"+p.getIssuingCountry()+"/"+p.getIdentityNumber().replaceAll("[ /-]","").toUpperCase(Locale.ROOT)).getBytes(StandardCharsets.UTF_8));}
    private String hash(Object value) {return digest(value instanceof byte[] b?b:json.writeValueAsString(value).getBytes(StandardCharsets.UTF_8));}
    private static String digest(byte[] bytes) {try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    private static void page(int n) {check(n>=0&&n<=10000,"query");}
    private static void text(String v,int max,String field,boolean required) {check(v!=null&&v.length()<=max&&(!required||!v.isBlank())&&v.codePoints().noneMatch(c->Character.isISOControl(c)&&c!='\n'&&c!='\r'&&c!='\t'),field);}
    private static void check(boolean condition,String key) {if(!condition)throw invalid(key);}
    private static IllegalArgumentException invalid(String key) {return new IllegalArgumentException("kyc.error."+key);}
}
