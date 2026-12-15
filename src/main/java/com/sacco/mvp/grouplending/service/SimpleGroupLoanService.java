package com.sacco.mvp.grouplending.service;

import com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.RecordForm;
import com.sacco.mvp.accounting.loans.service.LoanRecordingEvidenceService.FieldValidation;
import com.sacco.mvp.clients.applications.dto.ClientApplicationDtos.Guarantor;
import com.sacco.mvp.accounting.service.GeneralLedgerService;
import com.sacco.mvp.clients.onboarding.dto.OnboardingDtos.Profile;
import com.sacco.mvp.domain.*;
import com.sacco.mvp.grouplending.dto.SimpleGroupLoanDtos.*;
import com.sacco.mvp.grouplending.repository.SimpleGroupLoanRepository;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.ObjectMapper;
import java.math.*;
import java.time.*;
import java.util.*;

@Service @RequiredArgsConstructor
public class SimpleGroupLoanService {
    private final SimpleGroupLoanRepository records;
    private final GeneralLedgerService access;
    private final ApplicationClock clock;
    private final AuditService audit;
    private final ObjectMapper json;
    private final LoanQualificationPolicyService qualification;
    private final java.util.concurrent.Semaphore paperValidation=new java.util.concurrent.Semaphore(2);
    private void authorize(AppUserPrincipal a,String action){access.requireActor(a,"GROUP_LENDING_"+action);}
    @Transactional(readOnly=true) public Setup setup(AppUserPrincipal a,UUID group){authorize(a,"VIEW");return records.setup(a,group,false);}
    @Transactional
    public Setup memberLoanRoster(AppUserPrincipal a,UUID group,int version,boolean lock) {
        access.requireActor(a,"LOAN_RECORDING_CREATE");
        authorize(a,"VIEW");
        check(group!=null,"request");
        var setup=records.setup(a,group,lock);
        check(setup.version()==version,"changed");
        check(records.active(a,group),"inactive");
        check(setup.people().size()>=2 && setup.people().size()<=50
            && setup.people().size()==records.currentMemberCount(a,group),"members");
        return setup;
    }
    private String incomeDocument(Map<String,Object> row){return row.get("income_document")==null?"":"CLIENT_DOCUMENT:"+row.get("income_document");}
    @Transactional(readOnly=true) public boolean hasHistory(AppUserPrincipal a,UUID loan){access.requireActor(a,"LOAN_RECORDING_VIEW");access.requireActor(a,"LOAN_DOCUMENTS_VIEW");authorize(a,"VIEW");return records.hasHistory(a,loan);}
    @Transactional(readOnly=true) public com.sacco.mvp.grouplending.dto.GroupLendingDtos.Page<HistoricalDocument> history(AppUserPrincipal a,UUID loan,int page){access.requireActor(a,"LOAN_RECORDING_VIEW");access.requireActor(a,"LOAN_DOCUMENTS_VIEW");authorize(a,"VIEW");check(page>=0&&page<=10000,"request");boolean coverage=a.getClaims().contains("GROUP_COVERAGE_VIEW");if(coverage)access.requireActor(a,"GROUP_COVERAGE_VIEW");var rows=records.history(a,loan,page,coverage);return new com.sacco.mvp.grouplending.dto.GroupLendingDtos.Page<>(rows.stream().limit(25).toList(),page,rows.size()>25);}
    @Transactional public byte[] historicalDocument(AppUserPrincipal a,UUID loan,String kind,UUID id){access.requireActor(a,"LOAN_RECORDING_VIEW");access.requireActor(a,"LOAN_DOCUMENTS_VIEW");access.requireActor(a,"LOAN_DOCUMENTS_EXPORT");authorize(a,"VIEW");check(Set.of("PAPER","ORGANIZATION","SHARED","GUARANTEE","COVERAGE").contains(kind),"document");if(kind.equals("COVERAGE")){access.requireActor(a,"GROUP_COVERAGE_VIEW");access.requireActor(a,"GROUP_COVERAGE_EXPORT");}var bytes=records.historicalDocument(a,loan,kind,id);event(a,loan,"HISTORICAL_GROUP_DOCUMENT_EXPORTED");return bytes;}
    @Transactional(readOnly=true) public String fingerprint(AppUserPrincipal a,RecordForm f,List<String> files){access.requireActor(a,"LOAN_RECORDING_CREATE");return records.fingerprint(json.writeValueAsString(Arrays.asList(f,files)));}
    @Transactional public Optional<UUID> retry(AppUserPrincipal a,RecordForm f){access.requireActor(a,"LOAN_RECORDING_CREATE");authorize(a,"VIEW");check(f.getGroupApplication()!=null&&f.getGroupApplication().getGroupId()!=null,"request");records.setup(a,f.getGroupApplication().getGroupId(),true);return records.retry(a,f.getRequestKey(),f.getGroupRequestHash());}
    @Transactional(readOnly=true) public Optional<UUID> completedRetry(AppUserPrincipal a,RecordForm f){access.requireActor(a,"LOAN_RECORDING_CREATE");authorize(a,"VIEW");return records.retry(a,f.getRequestKey(),f.getGroupRequestHash());}
    private UUID persistDraft(AppUserPrincipal a,RecordForm f){access.requireActor(a,"LOAN_RECORDING_CREATE");authorize(a,"VIEW");check(f!=null&&"GROUP".equals(f.getLoanFor())&&f.getRequestKey()!=null&&f.getGroupApplication()!=null&&f.getGroupApplication().getGroupId()!=null,"request");validateDraft(f);records.setup(a,f.getGroupApplication().getGroupId(),true);check(records.active(a,f.getGroupApplication().getGroupId()),"inactive");return records.draft(a,f.getApplicationId(),f.getRequestKey(),f.getExpectedVersion(),f.getGroupApplication().getGroupId(),json.writeValueAsString(f),clock.now());}
    @Transactional public UUID saveDraft(AppUserPrincipal a,RecordForm f,List<MultipartFile> files,MultipartFile agreement){
        access.requireActor(a,"LOAN_RECORDING_CREATE");authorize(a,"VIEW");
        check(f!=null&&f.getGroupApplication()!=null&&f.getGroupApplication().getGroupId()!=null,"request");
        f.requireConfiguredMode();
        records.setup(a,f.getGroupApplication().getGroupId(),true);var stored=f.getApplicationId()==null?new ArrayList<DraftFile>():new ArrayList<>(Arrays.asList(json.readValue(records.draftFiles(a,f.getApplicationId()),DraftFile[].class)));
        if("MEMBER".equals(f.getGroupApplication().getLoanType())){
            retainMemberDraftFiles(f,stored);
            f.setGroupRequestHash(draftFileHash(stored));UUID id=persistDraft(a,f);
            records.draftFiles(a,id,json.writeValueAsString(stored));event(a,id,"GROUP_DRAFT_SAVED");return id;
        }
        stored.removeIf(file->file.clientId()!=null);
        if(f.getApplicationId()!=null&&!sameMaterial(readForm(records.draft(a,f.getApplicationId(),true).data()),f))stored.removeIf(x->x.agreement()||"GUARANTOR_CONSENT".equals(x.purpose()));
        if(f.getGroupApplication().isRemoveAgreement())stored.removeIf(DraftFile::agreement);
        appendFiles(stored,f,files,agreement);f.setGroupRequestHash(draftFileHash(stored));UUID id=persistDraft(a,f);records.draftFiles(a,id,json.writeValueAsString(stored));event(a,id,"GROUP_DRAFT_SAVED");return id;
    }
    private void retainMemberDraftFiles(RecordForm f,List<DraftFile> stored) {
        var amounts=f.getGroupApplication().getMembers();
        check(amounts!=null&&amounts.size()<=50,"members");
        var clients=new HashSet<UUID>();
        BigDecimal total=BigDecimal.ZERO;
        for(var member:amounts){
            check(member!=null&&member.getClientId()!=null&&clients.add(member.getClientId()),"members");
            if(member.getPrincipal()!=null){money(member.getPrincipal(),true);total=total.add(member.getPrincipal());}
            check(member.getFiles()!=null&&member.getFiles().size()<=10&&member.getDetails()!=null,"document");
            for(int slot=0;slot<member.getFiles().size();slot++){
                var file=member.getFiles().get(slot);
                if(file==null||file.isEmpty())continue;
                int index=slot;
                stored.removeIf(saved->member.getClientId().equals(saved.clientId())&&Objects.equals(index,saved.slot()));
                check(file.getSize()<=10*1024*1024,"document");
                var details=member.getDetails();
                try{stored.add(new DraftFile(file.getOriginalFilename(),file.getContentType(),file.getBytes(),
                    uploadLabel(details.getDocumentNames(),slot),uploadLabel(details.getDocumentTypes(),slot),
                    uploadLabel(details.getRequiredAttachmentIds(),slot),false,member.getClientId(),slot));}
                catch(java.io.IOException ex){throw new IllegalArgumentException("simpleGroup.error.document",ex);}
            }
        }
        stored.removeIf(file->file.clientId()==null||!clients.contains(file.clientId()));
        check(stored.stream().mapToLong(file->file.bytes().length).sum()<=30L*1024*1024,"document");
        f.setPrincipal(total.signum()==0?null:total);
    }

    @Transactional
    public void restoreMemberDraftFiles(AppUserPrincipal actor,RecordForm form) {
        access.requireActor(actor,"LOAN_RECORDING_CREATE");authorize(actor,"VIEW");
        if(form.getApplicationId()==null)return;
        var draft=records.draft(actor,form.getApplicationId(),true);
        var earlier=readForm(draft.data());
        check(draft.version()==form.getExpectedVersion() && Objects.equals(form.getProductId(),earlier.getProductId())
            && Objects.equals(form.getGroupApplication().getGroupId(),earlier.getGroupApplication().getGroupId())
            && "MEMBER".equals(earlier.getGroupApplication().getLoanType()),"changed");
        var uploads=Arrays.asList(json.readValue(records.draftFiles(actor,draft.id()),DraftFile[].class));
        for(var member:form.getGroupApplication().getMembers()) {
            var details=member.getDetails();
            for(var upload:uploads)if(member.getClientId().equals(upload.clientId()) && upload.slot()!=null){
                int index=upload.slot();
                if(!Objects.equals(upload.requirement(),uploadLabel(details.getRequiredAttachmentIds(),index)))continue;
                while(member.getFiles().size()<=index)member.getFiles().add(null);
                var current=member.getFiles().get(index);
                if(current==null||current.isEmpty())member.getFiles().set(index,new SavedFile(upload));
            }
        }
    }

    private static String uploadLabel(List<String> values,int index) {
        return values!=null&&index<values.size()?Objects.toString(values.get(index),""):"";
    }
    private String draftFileHash(List<DraftFile> files){try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(files)));}catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    private void appendFiles(List<DraftFile> stored,RecordForm f,List<MultipartFile> files,MultipartFile agreement){
        check(files!=null&&files.size()<=10,"document");var details=f.getApplicationDetails();
        try{for(int i=0;i<files.size();i++){var file=files.get(i);if(file==null||file.isEmpty())continue;check(file.getSize()<=10*1024*1024,"document");String title=details!=null&&i<details.getDocumentNames().size()?details.getDocumentNames().get(i):Objects.toString(file.getOriginalFilename(),"Document");String purpose=details!=null&&i<details.getDocumentTypes().size()?details.getDocumentTypes().get(i):"OTHER";String requirement=details!=null&&i<details.getRequiredAttachmentIds().size()?details.getRequiredAttachmentIds().get(i):"";var added=new DraftFile(file.getOriginalFilename(),file.getContentType(),file.getBytes(),title,purpose,requirement,false);if(stored.stream().noneMatch(x->!x.agreement()&&Objects.equals(x.filename(),added.filename())&&Objects.equals(x.purpose(),added.purpose())&&Objects.equals(x.title(),added.title())&&Objects.equals(x.requirement(),added.requirement())&&Arrays.equals(x.bytes(),added.bytes())))stored.add(added);}
            if(agreement!=null&&!agreement.isEmpty()){check(agreement.getSize()<=10*1024*1024,"document");stored.removeIf(DraftFile::agreement);stored.add(new DraftFile(agreement.getOriginalFilename(),"application/pdf",agreement.getBytes(),"","","",true));}
        }catch(java.io.IOException e){throw new IllegalArgumentException("simpleGroup.error.document",e);}
        check(stored.stream().filter(x->!x.agreement()).count()<=10&&stored.stream().mapToLong(x->x.bytes().length).sum()<=30L*1024*1024,"document");
    }
    @Transactional(readOnly=true) public DraftFiles draftFiles(AppUserPrincipal a,RecordForm f,List<MultipartFile> files,MultipartFile agreement){
        access.requireActor(a,"LOAN_RECORDING_CREATE");authorize(a,"VIEW");if(f.getApplicationId()==null)return new DraftFiles(files,agreement);
        var previous=records.draft(a,f.getApplicationId(),false);
        boolean changed=!sameMaterial(readForm(previous.data()),f);
        var stored=Arrays.asList(json.readValue(records.draftFiles(a,f.getApplicationId()),DraftFile[].class));var result=new ArrayList<MultipartFile>();var details=f.getApplicationDetails();
        if(details==null){details=new com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.ApplicationDetails();f.setApplicationDetails(details);}
        var names=new ArrayList<String>();var types=new ArrayList<String>();var requirements=new ArrayList<String>();
        for(var upload:stored)if(upload.agreement()){
            if(!f.getGroupApplication().isRemoveAgreement()&&(agreement==null||agreement.isEmpty())){
                check(!changed,"freshAgreement");agreement=new SavedFile(upload);
            }
        }else if(!changed||!"GUARANTOR_CONSENT".equals(upload.purpose())){
            result.add(new SavedFile(upload));names.add(upload.title());types.add(upload.purpose());requirements.add(upload.requirement());
        }
        result.addAll(files);names.addAll(details.getDocumentNames());types.addAll(details.getDocumentTypes());requirements.addAll(details.getRequiredAttachmentIds());details.setDocumentNames(names);details.setDocumentTypes(types);details.setRequiredAttachmentIds(requirements);
        check(result.size()<=10,"document");return new DraftFiles(result,agreement);
    }
    @Transactional(readOnly=true) public List<Map<String,Object>> draftDocuments(AppUserPrincipal a,UUID id){access.requireActor(a,"LOAN_RECORDING_CREATE");authorize(a,"VIEW");records.draft(a,id,false);return records.draftDocuments(a,id);}

    @Transactional(readOnly = true)
    public Optional<String> draftLoanType(AppUserPrincipal actor, UUID draftId, UUID requestKey) {
        access.requireActor(actor, "LOAN_RECORDING_CREATE");
        authorize(actor, "VIEW");
        if (draftId != null) {
            return Optional.of(records.draftLoanType(actor, draftId, false)
                .orElseThrow(() -> new org.springframework.security.access.AccessDeniedException("Draft unavailable")));
        }
        return requestKey == null ? Optional.empty() : records.draftLoanType(actor, requestKey, true);
    }
    @Transactional public DraftFile draftDocument(AppUserPrincipal a,UUID id,int index){access.requireActor(a,"LOAN_RECORDING_CREATE");access.requireActor(a,"LOAN_DOCUMENTS_VIEW");access.requireActor(a,"LOAN_DOCUMENTS_EXPORT");authorize(a,"VIEW");check(index>=0&&index<=10,"document");var file=records.draftFile(a,id,index,json);event(a,id,"GROUP_DRAFT_DOCUMENT_EXPORTED");return file;}
    private boolean sameMaterial(RecordForm first,RecordForm second){return material(first).equals(material(second));}
    private tools.jackson.databind.JsonNode material(RecordForm form){
        var tree=(tools.jackson.databind.node.ObjectNode)json.valueToTree(form);
        for(String key:List.of("applicationId","expectedVersion","requestKey","groupAgreementChecksum","groupRequestHash","notes"))tree.remove(key);
        if(tree.get("groupApplication") instanceof tools.jackson.databind.node.ObjectNode group){group.remove("checked");group.remove("removeAgreement");}
        if(tree.get("applicationDetails") instanceof tools.jackson.databind.node.ObjectNode details)for(String key:List.of("documentNames","documentTypes","requiredAttachmentIds"))details.remove(key);
        return tree;
    }
    private record SavedFile(DraftFile source) implements MultipartFile {
        public String getName(){return "attachments";}public String getOriginalFilename(){return source.filename();}public String getContentType(){return source.contentType();}public boolean isEmpty(){return source.bytes().length==0;}public long getSize(){return source.bytes().length;}public byte[] getBytes(){return source.bytes().clone();}public java.io.InputStream getInputStream(){return new java.io.ByteArrayInputStream(source.bytes());}public void transferTo(java.io.File target)throws java.io.IOException{java.nio.file.Files.write(target.toPath(),source.bytes());}
    }
    private RecordForm readForm(String data){
        var form=json.readValue(data,RecordForm.class);
        // Older drafts stored individual dates. Reuse one only when every date agrees.
        if(form.getGroupApplication().getSignedOn()==null){var signers=json.readTree(data).path("groupApplication").path("signers");var dates=new HashSet<String>();
            for(var signer:signers)dates.add(signer.path("signedOn").asString(""));
            if(dates.size()==1&&!dates.contains(""))form.getGroupApplication().setSignedOn(LocalDate.parse(dates.iterator().next()));}
        return form;
    }
    @Transactional(readOnly=true) public RecordForm draft(AppUserPrincipal a,UUID id){
        access.requireActor(a,"LOAN_RECORDING_CREATE");authorize(a,"VIEW");
        var d=records.draft(a,id,false);
        var f=readForm(d.data());
        f.clearRetiredTermsForEditing();
        f.setApplicationId(id);f.setExpectedVersion(d.version());
        f.getGroupApplication().setChecked(false);f.getGroupApplication().setRemoveAgreement(false);
        if(f.getApplicationDetails()!=null){f.getApplicationDetails().setDocumentNames(new ArrayList<>());f.getApplicationDetails().setDocumentTypes(new ArrayList<>());f.getApplicationDetails().setRequiredAttachmentIds(new ArrayList<>());}
        return f;
    }
    @Transactional(readOnly=true) public com.sacco.mvp.grouplending.dto.GroupLendingDtos.Page<DraftSummary> drafts(AppUserPrincipal a,UUID group,int page){access.requireActor(a,"LOAN_RECORDING_CREATE");authorize(a,"VIEW");check(page>=0&&page<=10000,"request");records.setup(a,group,false);var rows=records.drafts(a,group,page);return new com.sacco.mvp.grouplending.dto.GroupLendingDtos.Page<>(rows.stream().limit(25).toList(),page,rows.size()>25);}
    @Transactional public void consumeDraft(AppUserPrincipal a,RecordForm f){if(f.getApplicationId()!=null)records.consumeDraft(a,f.getApplicationId(),f.getExpectedVersion());}
    @Transactional public void configure(AppUserPrincipal a,UUID group,SetupForm f){
        authorize(a,"UPDATE");var s=records.setup(a,group,true);
        check(f!=null&&f.getLeaderId()!=null&&s.people().stream().anyMatch(p->p.id().equals(f.getLeaderId())),"leader");
        check(f.isChecked()&&Set.of("BANK_ACCOUNT","MOBILE_MONEY").contains(f.getDestinationType()),"destination");
        text(f.getProvider(),120);text(f.getHolder(),160);text(f.getIdentifier(),160);text(f.getEvidence(),500);
        if(Objects.equals(f.getLeaderId(),s.leaderId())&&Objects.equals(f.getDestinationType(),s.destinationType())&&Objects.equals(f.getProvider().strip(),s.provider())&&Objects.equals(f.getHolder().strip(),s.holder())&&Objects.equals(f.getIdentifier().strip(),s.identifier())&&Objects.equals(f.getEvidence().strip(),s.evidence()))return;
        check(f.getExpectedVersion()==s.version(),"changed");check(records.saveSetup(a,group,f),"changed");audit.logEvent("GROUP_LENDING",group,"GROUP_PAYMENT_DETAILS_SAVED",a.getMemberId(),AuditEventStatus.SUCCESS,"Group leader and checked payment account recorded","LENDING_GROUP",group.toString(),a.getSaccoId(),a.getStationId(),Map.of("previousVersion",s.version(),"version",s.version()+1,"leader",f.getLeaderId(),"evidence",f.getEvidence().strip(),"accountFingerprint",records.fingerprint(json.writeValueAsString(List.of(f.getDestinationType(),f.getProvider().strip(),f.getHolder().strip(),f.getIdentifier().strip())))));
    }
    @Transactional(readOnly=true) public List<com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.Choice> choices(AppUserPrincipal a,String search,int page){
        authorize(a,"VIEW");access.requireActor(a,"LOAN_RECORDING_CREATE");check(search!=null&&search.length()<=100&&page>=0&&page<=10000,"request");return records.choices(a,search,page);
    }
    @Transactional public Prepared prepare(AppUserPrincipal a,RecordForm f,LoanProductSetting product,boolean submitting){
        return prepare(a,f,product,submitting,null);
    }
    @Transactional public Prepared prepare(AppUserPrincipal a,RecordForm f,LoanProductSetting product,boolean submitting,UUID replacing){
        authorize(a,"VIEW");access.requireActor(a,"LOAN_RECORDING_CREATE");
        var g=f.getGroupApplication();check(g!=null&&g.getGroupId()!=null&&f.getClientId()==null&&f.getTopUpSourceLoanId()==null,"request");
        var s=records.setup(a,g.getGroupId(),submitting);check(s.version()==g.getExpectedVersion(),"changed");
        check(records.active(a,s.groupId()),"inactive");
        check(s.people().size()>=2&&s.people().size()<=50&&s.leaderId()!=null&&s.people().stream().anyMatch(p->p.id().equals(s.leaderId())),"leader");
        check(s.destinationType()!=null&&s.provider()!=null&&s.holder()!=null&&s.identifier()!=null&&s.evidence()!=null,"destination");
        if(f.getApplicationDetails()==null)f.setApplicationDetails(new com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.ApplicationDetails());
        var memberIds=s.people().stream().map(Person::id).toList();
        if(submitting){
            var guarantees=resolveGuarantors(a,f,memberIds);
            if(!product.isMonthlyMinimum())guarantees.forEach(guarantor->guarantor.setSignedAmountCap(null));
            var locks=new HashSet<UUID>(memberIds);guarantees.forEach(x->locks.add(x.getClientId()));records.lockClients(a,locks.stream().sorted().toList());
        }
        var rows=records.profiles(a,s.groupId(),clock.today());check(rows.size()==s.people().size(),"members");
        if(submitting)validateSigningDate(f);
        var assessments=new ArrayList<Assessment>();
        f.getApplicationDetails().getGroupClientValues().clear();
        var exposures=records.exposures(a,memberIds,replacing);
        var policy=qualification.groupPolicy(a.getSaccoId(),a.getStationId());
        var missingHistory=new ArrayList<String>();
        boolean hasOpenApplication=false;
        var restrictedHistory=new ArrayList<String>();
        for(var row:rows){
            if(row.get("kyc")!=null)throw new IllegalArgumentException(row.get("kyc").toString());
            var exposure=exposures.get((UUID)row.get("id"));
            var client=Objects.toString(row.get("full_name"));
            if(exposure==null || exposure.missingHistory()>0)missingHistory.add(client);
            if(exposure==null)continue;
            if(exposure.pendingApplications()>0)hasOpenApplication=true;
            if(policy.applicantDefaultLimit()!=null && exposure.riskLoans()>=policy.applicantDefaultLimit())restrictedHistory.add(client);
        }
        if(!missingHistory.isEmpty() || hasOpenApplication || !restrictedHistory.isEmpty())
            throw new GroupCreditHistoryException(missingHistory,hasOpenApplication,restrictedHistory);
        for(var row:rows){
            UUID id=(UUID)row.get("id");
            UUID revision=(UUID)row.get("revision");
            var profile=revision==null || row.get("profile")==null ? new Profile() : json.readValue(row.get("profile").toString(),Profile.class);
            var e=exposures.get(id);
            check(e.activeLoans()==0||(product.isApplicationWithActiveLoanAllowed()&&(product.getMaximumActiveLoans()==null||e.activeLoans()<product.getMaximumActiveLoans())),"activeLoans");
            BigDecimal income=profile.getMonthlyIncome();
            BigDecimal internal=e.monthlyDebt().setScale(2,RoundingMode.UP);
            var values=new LinkedHashMap<String,String>();
            values.put("businessOrEmploymentType",profile.getActivity());
            values.put("businessOrEmployerName","Employment".equals(profile.getActivity())?profile.getEmployerName():profile.getBusinessName());
            values.put("incomeSource",profile.getSourceOfFunds());
            f.getApplicationDetails().getGroupClientValues().add(values);
            String document=incomeDocument(row);
            String evidence=document.isBlank() ? (revision==null ? "UNAVAILABLE" : "CLIENT_PROFILE:"+revision) : document;
            var savedProfile=json.readTree(Objects.toString(row.get("profile"),"{}"));
            assessments.add(new Assessment(id,revision,Objects.toString(row.get("member_no")),Objects.toString(row.get("full_name")),
                income,internal,internal,"CLIENT:"+id,evidence,savedAmount(savedProfile,"monthlyExpenses"),savedAmount(savedProfile,"monthlyDebtRepayments")));
        }
        var internalDebt=records.monthlyDebt(a,s.groupId()).setScale(2,RoundingMode.UP);
        if(submitting)check(g.isChecked(),"signatures");
        f.setIncome(assessments.stream().allMatch(person->person.income()!=null)
            ? assessments.stream().map(Assessment::income).reduce(BigDecimal.ZERO,BigDecimal::add) : null);
        f.setOtherDebt(internalDebt);
        f.setBusiness(s.name());
        f.setInformationSource(assessments.stream().allMatch(person->person.income()==null)?"UNAVAILABLE":"DECLARED");
        String destination=json.writeValueAsString(Map.of("available",true,"destinationType",s.destinationType(),"provider",s.provider(),"accountHolderName",s.holder(),"accountIdentifier",s.identifier(),"sourceLabel","SIGNED_GROUP_INSTRUCTION"));
        return new Prepared(submitting?records.party(a,s.groupId()):null,s,assessments,internalDebt,destination);
    }
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED) public SignedPaper validatePaper(AppUserPrincipal a,MultipartFile file){
        access.requireActor(a,"LOAN_RECORDING_CREATE");authorize(a,"VIEW");if(file==null||file.isEmpty())return null;
        check(file.getSize()<=10*1024*1024,"document");check(paperValidation.tryAcquire(),"documentBusy");
        try{byte[] body=file.getBytes();check(body.length>=5&&new String(body,0,5,java.nio.charset.StandardCharsets.US_ASCII).equals("%PDF-"),"document");GroupAgreementDocumentValidation.pages(body);String filename=Objects.toString(file.getOriginalFilename(),"group-agreement.pdf").replace('\\','/');filename=filename.substring(filename.lastIndexOf('/')+1);text(filename,200);return new SignedPaper(filename,body,HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(body)));}
        catch(java.io.IOException|java.security.NoSuchAlgorithmException|IllegalArgumentException e){throw new IllegalArgumentException("simpleGroup.error.document",e);}finally{paperValidation.release();}
    }
    @Transactional public void record(AppUserPrincipal a,UUID loan,Prepared p,RecordForm f,SignedPaper paper){
        access.requireActor(a,"LOAN_RECORDING_CREATE");byte[] body=paper==null?null:paper.body();String filename=paper==null?null:paper.filename();
        String snapshot=contractSnapshot(p);
        if(records.simple(a,loan)){check(records.sameContract(a,loan,snapshot,body),"changed");return;}
        records.contract(a,loan,p,f.getGroupApplication(),f.getGroupRequestHash(),snapshot,body,filename,clock.now());event(a,loan,"GROUP_LOAN_RECORDED");
    }
    @Transactional public void revise(AppUserPrincipal a,UUID loan,Prepared p,RecordForm f,SignedPaper paper,boolean keepAgreement,boolean keepConsent){
        access.requireActor(a,"LOAN_RECORDING_CREATE");
        String snapshot=contractSnapshot(p);
        if((keepAgreement || keepConsent) && !records.signedEvidenceStillMatches(a,loan,snapshot)){
            if(keepAgreement)throw new IllegalArgumentException("simpleGroup.error.freshAgreement");
            throw new IllegalArgumentException("recording.error.guarantorConsentAttachment");
        }
        records.reviseContract(a,loan,p,f.getGroupApplication(),snapshot,paper,keepAgreement,clock.now());
        recordGuarantors(a,loan,f);
        event(a,loan,"GROUP_LOAN_REVISED");
    }
    private String contractSnapshot(Prepared p){
        return json.writeValueAsString(Map.of("version","STAFF_GROUP_V3","debtBasis","MANUAL_REVIEW","internalDebt",p.internalDebt(),
            "setup",p.setup(),"assessments",p.assessments(),"destination",p.destination()));
    }
    @Transactional(readOnly=true) public boolean partyContract(AppUserPrincipal a,UUID party){access.requireActor(a,"LOAN_RECORDING_VIEW");return records.partyContract(a,party);}
    @Transactional(readOnly=true) public boolean simple(AppUserPrincipal a,UUID loan){access.requireActor(a,"LOAN_RECORDING_VIEW");return records.simple(a,loan);}
    @Transactional(readOnly=true) public boolean simpleForFunding(AppUserPrincipal a,UUID loan){access.requireActor(a,"DISBURSEMENT_QUEUE_DISBURSE");return records.simple(a,loan);}
    @Transactional(readOnly=true) public Optional<Contract> contract(AppUserPrincipal a,UUID loan){
        access.requireActor(a,"LOAN_RECORDING_VIEW");return readContract(a,loan);
    }
    @Transactional(readOnly=true) public Optional<Contract> fundingContract(AppUserPrincipal a,UUID loan){access.requireActor(a,"DISBURSEMENT_QUEUE_VIEW");return readContract(a,loan);}
    private Optional<Contract> readContract(AppUserPrincipal a,UUID loan){return records.contract(a,loan).map(c->{var tree=json.readTree(c.name());var s=json.treeToValue(tree.get("setup"),Setup.class);return new Contract(loan,c.groupId(),s.name(),s.leader(),s.holder()+" · "+s.provider()+" · "+s.identifier(),c.reference(),c.language(),c.agreementAvailable(),records.borrowers(a,loan));});}
    @Transactional public byte[] document(AppUserPrincipal a,UUID loan){access.requireActor(a,"LOAN_DOCUMENTS_VIEW");access.requireActor(a,"LOAN_DOCUMENTS_EXPORT");access.requireActor(a,"LOAN_RECORDING_VIEW");var body=records.document(a,loan);event(a,loan,"GROUP_AGREEMENT_EXPORTED");return body;}
    @Transactional public byte[] fundingDocument(AppUserPrincipal a,UUID loan){access.requireActor(a,"LOAN_DOCUMENTS_VIEW");access.requireActor(a,"LOAN_DOCUMENTS_EXPORT");access.requireActor(a,"DISBURSEMENT_QUEUE_VIEW");var body=records.document(a,loan);event(a,loan,"GROUP_AGREEMENT_EXPORTED");return body;}
    @Transactional public boolean fund(AppUserPrincipal a,UUID loan,UUID posting,UUID journal,LocalDate day){
        access.requireActor(a,"DISBURSEMENT_QUEUE_DISBURSE");if(!records.simple(a,loan))return false;access.requireActor(a,"GROUP_LENDING_EXECUTE");check(!records.related(a,loan),"independent");check(records.mayFund(a,loan,day),"funding");records.funding(a,loan,posting,journal,clock.now());return true;
    }
    @Transactional(readOnly=true) public void payment(AppUserPrincipal a,UUID loan,String payer){if(records.jointCollection(a,loan)){access.requireActor(a,"GROUP_LENDING_POST");text(payer,160);}}
    @Transactional(readOnly=true) public void correction(AppUserPrincipal a,UUID loan){if(records.jointCollection(a,loan))access.requireActor(a,"GROUP_LENDING_REVERSE");}
    @Transactional public void recordGuarantors(AppUserPrincipal a,UUID loan,RecordForm f){
        access.requireActor(a,"LOAN_RECORDING_CREATE");var people=f.getApplicationDetails().getGuarantors();
        if(people.isEmpty())return;
        var ids=people.stream().map(Guarantor::getClientId).toList();
        ids.stream().sorted().forEach(id->records.lockGuarantor(a,id));
        var cap=records.totalPayable(loan);
        validateGuarantorCapacity(a,f,people,cap,loan);
        people.forEach(g->records.guarantor(loan,g,cap==null?g.getSignedAmountCap():cap));
    }

    public void validateSigningDate(RecordForm f) {
        if(!validSigningDate(f.getGroupApplication().getSignedOn(),f.getApplicationDate()))
            throw new FieldValidation("groupApplication.signedOn","simpleGroup.error.signatures");
    }

    @Transactional(readOnly=true)
    public void validateGuarantors(AppUserPrincipal a,RecordForm f,BigDecimal cap,UUID replacing) {
        if(f.getApplicationDetails().getGuarantors().isEmpty())return;
        var s=setup(a,f.getGroupApplication().getGroupId());
        var people=resolveGuarantors(a,f,s.people().stream().map(Person::id).toList());
        validateGuarantorCapacity(a,f,people,cap,replacing);
    }

    private List<Guarantor> resolveGuarantors(AppUserPrincipal a,RecordForm f,List<UUID> members) {
        var people=f.getApplicationDetails().getGuarantors();
        check(people!=null&&people.size()<=20,"guarantee");
        if(people.isEmpty())return people;
        var references=people.stream().map(g->g.getClientId()==null?Objects.toString(g.getClientNumber(),"").strip():g.getClientId().toString()).toList();
        var candidates=records.guarantorPeople(a,references);
        var selected=new HashSet<UUID>();
        for(int index=0;index<people.size();index++){
            var person=candidates.get(references.get(index));
            if(person==null || members.contains(person.id()) || !selected.add(person.id()))
                throw new FieldValidation(guarantorField(index,"clientNumber"),"recording.validation.guarantorClient");
            var guarantor=people.get(index);
            guarantor.setClientId(person.id());guarantor.setFullName(person.name());guarantor.setClientNumber(person.number());
        }
        return people;
    }

    private void validateGuarantorCapacity(AppUserPrincipal a,RecordForm f,List<Guarantor> people,BigDecimal cap,UUID replacing) {
        var exposures=records.exposures(a,people.stream().map(Guarantor::getClientId).toList(),replacing);
        var policy=qualification.groupPolicy(a.getSaccoId(),a.getStationId());
        for(int index=0;index<people.size();index++){
            var g=people.get(index);
            if(!validMoney(g.getGuaranteeBudget(),true))throw new FieldValidation(guarantorField(index,"guaranteeBudget"),"recording.error.amount");
            if(!validText(g.getGuaranteeEvidence(),500))throw new FieldValidation(guarantorField(index,"guaranteeEvidence"),"recording.validation.guaranteeEvidence");
            if(!validSigningDate(g.getSignedOn(),f.getApplicationDate()))throw new FieldValidation(guarantorField(index,"signedOn"),"recording.validation.signedOn");
            var e=exposures.get(g.getClientId());
            if(e==null || e.missingHistory()!=0 || (!policy.guarantorActiveLoanAllowed() && e.activeLoans()!=0)
                || (policy.guarantorDefaultLimit()!=null && e.riskLoans()>=policy.guarantorDefaultLimit())
                || (policy.guaranteeCountLimit()!=null && e.guaranteeCount()>=policy.guaranteeCountLimit()))
                throw new FieldValidation(guarantorField(index,"clientNumber"),"recording.validation.guarantorEligibility");
            var liability=cap;
            if(liability==null) {
                check(f.getMonthlyPrincipalMinimum()!=null,"guarantee");
                liability=g.getSignedAmountCap();
                if(!validMoney(liability,true))throw new FieldValidation(guarantorField(index,"signedAmountCap"),"recording.error.amount");
            }
            if(e.reserved().add(liability).compareTo(g.getGuaranteeBudget())>0)
                throw new FieldValidation(guarantorField(index,"guaranteeBudget"),"recording.validation.guaranteeCapacity");
        }
    }

    private boolean validSigningDate(LocalDate date,LocalDate applicationDate) {
        return date!=null && applicationDate!=null && !date.isAfter(clock.today()) && !date.isBefore(applicationDate);
    }

    private static String guarantorField(int index,String name) {return "applicationDetails.guarantors["+index+"]."+name;}
    @Transactional(readOnly=true) public boolean guaranteesReady(AppUserPrincipal a,UUID loan){access.requireActor(a,"LOAN_RECORDING_VIEW");return records.guaranteesReady(a,loan);}
    private void event(AppUserPrincipal a,UUID id,String action){audit.logEvent("GROUP_LENDING",id,action,a.getMemberId(),AuditEventStatus.SUCCESS,action,"GROUP",id.toString(),a.getSaccoId(),a.getStationId(),Map.of());}
    public static final class GroupCreditHistoryException extends IllegalArgumentException {
        private final List<String> missingHistory;
        private final boolean hasOpenApplication;
        private final List<String> restrictedHistory;

        public GroupCreditHistoryException(List<String> missingHistory,boolean hasOpenApplication,List<String> restrictedHistory){
            super("simpleGroup.error.history");
            this.missingHistory=List.copyOf(missingHistory);
            this.hasOpenApplication=hasOpenApplication;
            this.restrictedHistory=List.copyOf(restrictedHistory);
        }

        public List<String> missingHistory(){return missingHistory;}
        public boolean hasOpenApplication(){return hasOpenApplication;}
        public List<String> restrictedHistory(){return restrictedHistory;}
    }
    private static BigDecimal savedAmount(tools.jackson.databind.JsonNode profile,String field){
        var value=profile.get(field);
        return value!=null&&value.isNumber()?value.decimalValue():null;
    }
    private static boolean validMoney(BigDecimal n,boolean positive){return n!=null&&n.scale()<=2&&n.precision()-n.scale()<=16&&(positive?n.signum()>0:n.signum()>=0);}
    private static void money(BigDecimal n,boolean positive){check(validMoney(n,positive),"budget");}
    private static void validateDraft(RecordForm f){
        f.setFirstPaymentDate(null);
        check(f.getPurpose()!=null&&f.getPurpose().length()<=500&&f.getNotes()!=null&&f.getNotes().length()<=500,"request");
        if(f.getPrincipal()!=null)money(f.getPrincipal(),true);
        var details=f.getApplicationDetails();if(details!=null){check(details.getFields()!=null&&details.getFields().size()<=100&&details.getGuarantors()!=null&&details.getGuarantors().size()<=20&&details.getCollateral()!=null&&details.getCollateral().size()<=20,"request");check(details.getFields().values().stream().allMatch(v->v!=null&&v.length()<=1000),"request");}
    }
    private static boolean validText(String s,int max){return s!=null&&!s.isBlank()&&s.length()<=max&&s.codePoints().noneMatch(Character::isISOControl);}
    private static void text(String s,int max){check(validText(s,max),"request");}
    private static void check(boolean ok,String error){if(!ok)throw new IllegalArgumentException("simpleGroup.error."+error);}
}
