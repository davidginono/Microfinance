package com.sacco.mvp.accounting.service;

import com.sacco.mvp.accounting.dto.GeneralLedgerDtos.*;
import com.sacco.mvp.accounting.dto.AccountOnboardingForm;
import com.sacco.mvp.accounting.dto.AccountVersionDtos.*;
import com.sacco.mvp.accounting.repository.GeneralLedgerRepository;
import com.sacco.mvp.domain.AuditEventStatus;
import com.sacco.mvp.domain.UserClaim;
import com.sacco.mvp.domain.MemberStatus;
import com.sacco.mvp.domain.Position;
import com.sacco.mvp.domain.SaccoAccessStatus;
import com.sacco.mvp.domain.SaccoStation;
import com.sacco.mvp.service.SaccoRegistryService;
import com.sacco.mvp.service.UserClaimService;
import com.sacco.mvp.service.MemberDirectoryService;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.AccessControlService;
import com.sacco.mvp.service.ApplicationClock;
import com.sacco.mvp.service.AuditService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
@RequiredArgsConstructor
public class GeneralLedgerService {
    private final GeneralLedgerRepository books;
    private final AccessControlService access;
    private final AuditService audit;
    private final ApplicationClock clock;
    private final UserClaimService userClaims;
    private final MemberDirectoryService directory;
    private final SaccoRegistryService institutions;
    private static final Set<String> TYPES=Set.of("ASSET","LIABILITY","EQUITY","INCOME","EXPENSE");
    private static final Set<String> KINDS=Set.of("HEADING","POSTING","CONTROL");
    private static final Set<String> PURPOSES=Set.of("CASH","BANK","MOBILE_MONEY","CLEARING","SUSPENSE","LOAN_PRINCIPAL",
        "INTEREST_RECEIVABLE","FEE_RECEIVABLE","ALLOWANCE","PAYABLE","FUNDING","CAPITAL","INCOME","EXPENSE","FIXED_ASSET","PREPAYMENT","TAX","INTERNAL_TRANSFER","OTHER");
    private static final List<String> ROOT_TYPES=List.of("ASSET","LIABILITY","EQUITY","EXPENSE","INCOME");
    private static final List<String> ROOT_NAMES=List.of("Assets","Liabilities","Equity","Expenses","Income");
    private static final List<String> ROOT_NAMES_SW=List.of("Mali","Madeni","Mtaji","Gharama","Mapato");

    public static boolean mainGroup(Account account) {
        return account.parentId()==null && "HEADING".equals(account.kind()) && account.code().matches("[1-5]00000");
    }
    @Transactional(readOnly=true)
    public Page<AccountRow> chart(AppUserPrincipal actor,AccountFilter filter,int page) {
        return chart(actor,filter,page,25);
    }
    @Transactional(readOnly=true)
    public Page<AccountRow> chart(AppUserPrincipal actor,AccountFilter filter,int page,int size) {
        return chart(actor,filter,page,size,"code","asc");
    }
    @Transactional(readOnly=true)
    public Page<AccountRow> chart(AppUserPrincipal actor,AccountFilter filter,int page,int size,String sort,String direction) {
        requireActor(actor,"ACCOUNTING_ACCOUNTS_VIEW");int n=page(page);validateFilter(filter);
        require(java.util.Set.of(10,25,30,50).contains(size),"filter");
        require(java.util.Set.of("code","name","parent","type","kind","normalBalance","status").contains(sort) && java.util.Set.of("asc","desc").contains(direction),"filter");
        if(filter.parentId()!=null) require(books.account(actor.getSaccoId(),filter.parentId()).map(a->"HEADING".equals(a.kind())).orElse(false),"parent");
        var rows="code".equals(sort) && "asc".equals(direction)
            ? books.chart(actor.getSaccoId(),filter,n*size,size+1)
            : books.chart(actor.getSaccoId(),filter,n*size,size+1,sort,direction);
        return new Page<>(rows.stream().limit(size).toList(),n,rows.size()>size);
    }
    @Transactional(readOnly=true)
    public List<Account> chartPath(AppUserPrincipal actor,UUID id) {
        requireActor(actor,"ACCOUNTING_ACCOUNTS_VIEW");
        var path=books.chartPath(actor.getSaccoId(),id);
        require(!path.isEmpty() && path.size()<=16 && path.getFirst().parentId()==null &&
            path.stream().allMatch(a->"HEADING".equals(a.kind())) && path.stream().map(Account::id).distinct().count()==path.size(),"parent");
        return path;
    }
    @Transactional(readOnly=true)
    public Page<Account> chartParents(AppUserPrincipal actor,boolean groups,String search,int page) {
        requireActor(actor,"ACCOUNTING_ACCOUNTS_VIEW");int n=page(page);
        require(search!=null && search.length()<=100,"search");
        var rows=books.chartParents(actor.getSaccoId(),groups,search,n*25,26);
        return new Page<>(rows.stream().limit(25).toList(),n,rows.size()>25);
    }
    @Transactional(readOnly=true)
    public Account chartParent(AppUserPrincipal actor,UUID id,boolean groups) {
        requireActor(actor,"ACCOUNTING_ACCOUNTS_VIEW");return onboardingParent(actor,id,groups);
    }
    @Transactional(readOnly=true)
    public String suggestChartCode(AppUserPrincipal actor,UUID parentId,boolean groups) {
        requireActor(actor,"ACCOUNTING_ACCOUNTS_VIEW");var parent=onboardingParent(actor,parentId,groups);
        int step=groups?(mainGroup(parent)?10000:1000):1;
        int base=Integer.parseInt(parent.code());
        return books.availableChartCode(actor.getSaccoId(),base+step,base+(groups?9*step:999),step).orElse("");
    }
    /** Internal provisioning helper; not exposed by accountant onboarding routes. */
    @Transactional
    public void initializeChart(AppUserPrincipal actor) {
        requireActor(actor,"ACCOUNTING_ACCOUNTS_CREATE");books.lockAccounts(actor.getSaccoId());
        initializeChartDefaults(actor);
    }
    @Transactional(readOnly=true)
    public boolean chartDefaultsMissing(AppUserPrincipal actor) {
        requireActor(actor,"ACCOUNTING_ACCOUNTS_VIEW");
        var roots=books.chartRoots(actor.getSaccoId());
        roots.forEach(this::validateChartRoot);
        return roots.size()<ROOT_TYPES.size() || books.reportingDefaultsMissing(actor.getSaccoId());
    }
    /** Fixed non-posting defaults grant no permission to create institution-specific accounts. */
    @Transactional
    public void provisionChartDefaults(AppUserPrincipal actor) {
        if(chartDefaultsMissing(actor)) {
            books.lockAccounts(actor.getSaccoId());
            initializeChartDefaults(actor);
        }
    }
    private void validateChartRoot(Account account) {
        String type=ROOT_TYPES.get(Integer.parseInt(account.code().substring(0,1))-1);
        require(mainGroup(account) && account.active() && account.type().equals(type) && account.normalBalance().equals(normalBalance(type)),"mainGroupConflict");
    }
    private void initializeChartDefaults(AppUserPrincipal actor) {
        for(int index=0;index<ROOT_TYPES.size();index++) {
            String code=(index+1)+"00000",type=ROOT_TYPES.get(index);
            var existing=books.accountCode(actor.getSaccoId(),code);
            if(existing.isPresent()) {
                validateChartRoot(existing.get());
            } else {
                persistAccount(actor,new AccountCommand(code,ROOT_NAMES.get(index),type,normalBalance(type),"HEADING","OTHER",null,ROOT_NAMES_SW.get(index),null));
            }
        }
        String[] codes={"110000","120000","210000","220000"};
        String[] names={"Current assets","Non-current assets","Current liabilities","Non-current liabilities"};
        String[] sw={"Mali za muda mfupi","Mali za muda mrefu","Madeni ya muda mfupi","Madeni ya muda mrefu"};
        String[] roles={"CURRENT_ASSETS","NON_CURRENT_ASSETS","CURRENT_LIABILITIES","NON_CURRENT_LIABILITIES"};
        for(int i=0;i<codes.length;i++) {
            String type=i<2?"ASSET":"LIABILITY";var parent=books.accountCode(actor.getSaccoId(),i<2?"100000":"200000").orElseThrow();
            var account=books.accountCode(actor.getSaccoId(),codes[i]);
            if(account.isEmpty()) {
                require(!books.pendingCode(actor.getSaccoId(),codes[i]),"mainGroupConflict");
                UUID id=persistAccount(actor,new AccountCommand(codes[i],names[i],type,normalBalance(type),"HEADING","OTHER",parent.id(),sw[i],null));
                account=books.account(actor.getSaccoId(),id);
            }
            var a=account.orElseThrow();
            require(a.active() && a.kind().equals("HEADING") && a.type().equals(type) && Objects.equals(a.parentId(),parent.id()) && a.normalBalance().equals(normalBalance(type)),"mainGroupConflict");
            if(books.reportingRole(actor.getSaccoId(),a.id(),roles[i]))event(actor,a.id(),"REPORTING_SECTION_PROVISIONED",Map.of("section",roles[i]));
        }
        String institution=actor.getSaccoId();
        var cashAndBank=books.accountCode(institution,"111000");
        if(cashAndBank.isEmpty()) {
            require(!books.pendingCode(institution,"111000"),"mainGroupConflict");
            var currentAssets=books.accountCode(institution,"110000").orElseThrow();
            persistAccount(actor,new AccountCommand("111000","Cash and Bank","ASSET","DEBIT","HEADING","OTHER",
                currentAssets.id(),"Fedha taslimu na benki",null));
        }
        require(!books.reportingDefaultsMissing(institution),"mainGroupConflict");
    }
    @Transactional
    public UUID onboardAccount(AppUserPrincipal actor,AccountOnboardingForm form,boolean group) {
        if(trim(form.getReason()).isEmpty())form.setReason("Account creation");
        return books.version(actor.getSaccoId(),onboardVersion(actor,form,group,true)).orElseThrow().accountId();
    }
    @Transactional
    public UUID onboardVersion(AppUserPrincipal actor,AccountOnboardingForm form,boolean group,boolean complete) {
        requireActor(actor,"ACCOUNTING_ACCOUNTS_CREATE");books.lockAccounts(actor.getSaccoId());
        var parent=onboardingParent(actor,form.getParentId(),group);
        String code=trim(form.getCode());
        boolean validCode=group
            ? (mainGroup(parent)?code.matches(parent.code().substring(0,1)+"[1-9]0000"):code.matches(parent.code().substring(0,2)+"[1-9]000"))
            : code.matches(parent.code().substring(0,3)+"[0-9]{3}") && !code.endsWith("000");
        require(validCode,"chartCode");
        String kind=group?"HEADING":form.getKind(),purpose=group?"OTHER":form.getPurpose();
        require(group || "POSTING".equals(kind),"accountClassification");
        require(group || Set.of("DEBIT","CREDIT").contains(form.getNormalBalance()) && PURPOSES.contains(purpose),"accountClassification");
        var setup=reporting(parent.type(),kind,form.getCashSection(),form.getEquityComponent(),form.getNote(),form.getNoteText(),form.getIncomeTaxExpense());
        var command=new AccountCommand(code,trim(form.getName()),parent.type(),group?normalBalance(parent.type()):form.getNormalBalance(),kind,purpose,parent.id(),trim(form.getNameSw()),trim(form.getDescription()),setup);
        return createAccountVersion(actor,command,form.getRequestKey(),trim(form.getReason()),complete);
    }
    private Account onboardingParent(AppUserPrincipal actor,UUID id,boolean groups) {
        require(id!=null,"parent");
        var parent=books.account(actor.getSaccoId(),id).orElseThrow(()->invalid("parent"));
        require(parent.active() && "HEADING".equals(parent.kind()),"parent");
        require(groups?parent.code().matches("[1-5][0-9]0000"):parent.code().matches("[1-5][1-9][1-9]000"),"chartParent");
        // Verify the actual hierarchy, not just the readable code prefix.
        var node=parent;
        while(!mainGroup(node)) {
            require(node.parentId()!=null,"chartParent");
            var ancestor=books.account(actor.getSaccoId(),node.parentId()).orElseThrow(()->invalid("parent"));
            require(ancestor.active() && "HEADING".equals(ancestor.kind()) && ancestor.type().equals(parent.type()) &&
                (node.code().matches("[1-5][1-9]0000")?mainGroup(ancestor) && node.code().startsWith(ancestor.code().substring(0,1)):
                    ancestor.code().matches("[1-5][1-9]0000") && node.code().startsWith(ancestor.code().substring(0,2))),"chartParent");
            node=ancestor;
        }
        require(ROOT_TYPES.get(Integer.parseInt(node.code().substring(0,1))-1).equals(parent.type()),"chartParent");
        return parent;
    }
    private static Reporting reporting(String type,String kind,String cash,String equity,Integer note,String text,Boolean incomeTaxExpense) {
        cash=trim(cash);equity=trim(equity);text=trim(text);
        boolean cashAllowed=Set.of("","OPERATING","INVESTING","FINANCING","UNCLASSIFIED").contains(cash)
            || Reporting.CASH_EQUIVALENTS.equals(cash) && "ASSET".equals(type);
        require(cashAllowed && equity.length()<=100 && text.length()<=2000 && (note==null || note>=0 && note<=999),"reporting");
        require(equity.chars().noneMatch(Character::isISOControl) && text.chars().noneMatch(c->Character.isISOControl(c)&&c!='\n'&&c!='\r'),"reporting");
        boolean tax=Boolean.TRUE.equals(incomeTaxExpense);
        require(!tax || "EXPENSE".equals(type) && "POSTING".equals(kind),"incomeTaxExpense");
        return cash.isEmpty() && equity.isEmpty() && note==null && text.isEmpty() && !tax
            ? null : new Reporting(cash,equity,note,text,tax?Boolean.TRUE:null);
    }
    private static Reporting versionReporting(Account account,EditForm form) {
        var prior=account.reporting();
        boolean preserveNote=prior!=null && form.getNote()==null && form.getNoteText()==null;
        Boolean tax=form.getIncomeTaxExpense();
        if(tax==null && prior!=null)tax=prior.incomeTaxExpense();
        return reporting(account.type(),account.kind(),form.getCashSection(),form.getEquityComponent(),
            preserveNote?prior.note():form.getNote(),preserveNote?prior.noteText():form.getNoteText(),tax);
    }
    private static String normalBalance(String type) {return Set.of("ASSET","EXPENSE").contains(type)?"DEBIT":"CREDIT";}
    private static String trim(String value) {return value==null?"":value.strip();}
    private static void validateFilter(AccountFilter filter) {
        require(filter!=null && filter.search()!=null && filter.search().length()<=100,"search");
        require(filter.type()!=null && (filter.type().isEmpty() || TYPES.contains(filter.type())) && filter.kind()!=null &&
            (filter.kind().isEmpty() || KINDS.contains(filter.kind())) && Set.of("","ACTIVE","INACTIVE").contains(filter.state()),"accountClassification");
    }

    @Transactional(readOnly=true)
    public boolean hasInstitutionHistory(String institution) {return institution!=null && books.hasInstitutionHistory(institution);}
    @Transactional(readOnly=true)
    public boolean hasMemberHistory(UUID member) {return member!=null && books.hasMemberHistory(member);}
    @Transactional(readOnly=true)
    public Page<Account> accounts(AppUserPrincipal actor,int page) {
        requireActor(actor,"ACCOUNTING_ACCOUNTS_VIEW");
        int n=page(page); List<Account> rows=books.accounts(actor.getSaccoId(),n*25,26);
        return new Page<>(rows.stream().limit(25).toList(),n,rows.size()>25);
    }
    @Transactional
    public UUID createAccount(AppUserPrincipal actor,AccountCommand c) {
        requireActor(actor,"ACCOUNTING_ACCOUNTS_CREATE");
        require(c!=null && !("HEADING".equals(c.kind()) && c.parentId()==null),"parent");
        books.lockAccounts(actor.getSaccoId());
        UUID version=createAccountVersion(actor,c,UUID.randomUUID(),"Account creation",true);
        return books.version(actor.getSaccoId(),version).orElseThrow().accountId();
    }
    private UUID persistAccount(AppUserPrincipal actor,AccountCommand c) {
        validateAccount(actor,c);
        UUID id=UUID.randomUUID(); books.createAccount(actor.getSaccoId(),id,c,actor.getMemberId(),clock.now());
        event(actor,id,"ACCOUNT_PROVISIONED",Map.of("accountCode",c.code()));return id;
    }
    private void validateAccount(AppUserPrincipal actor,AccountCommand c) {
        require(c!=null && c.code()!=null && c.code().matches("[A-Z0-9][A-Z0-9_.-]{0,39}"),"accountCode");
        text(c.name(),160,"name");
        require(c.nameSw()==null || c.nameSw().length()<=160,"nameSw");
        require(c.description()==null || c.description().length()<=500,"description");
        if(c.reporting()!=null)require(Objects.equals(c.reporting(),reporting(c.type(),c.kind(),c.reporting().cashSection(),
            c.reporting().equityComponent(),c.reporting().note(),c.reporting().noteText(),c.reporting().incomeTaxExpense())),"reporting");
        require(TYPES.contains(c.type()) && Set.of("DEBIT","CREDIT").contains(c.normalBalance()) && KINDS.contains(c.kind()) && PURPOSES.contains(c.purpose()),"accountClassification");
        if(c.parentId()!=null) {
            Account parent=books.account(actor.getSaccoId(),c.parentId()).orElseThrow(()->invalid("parent"));
            require(parent.active() && "HEADING".equals(parent.kind()) && parent.type().equals(c.type()),"parent");
            int depth=0;
            while(parent.parentId()!=null) {
                require(++depth<20,"hierarchyDepth");
                parent=books.account(actor.getSaccoId(),parent.parentId()).orElseThrow(()->invalid("parent"));
            }
        }
    }
    @Transactional
    public void deactivateAccount(AppUserPrincipal actor,UUID id) {
        var v=accountCurrent(actor,id);var form=metadataForm(v.proposed());form.setReason("Account deactivation");
        proposeAccountVersion(actor,id,v.id(),"DEACTIVATE",UUID.randomUUID(),form,true);
    }
    @Transactional
    public void reactivateAccount(AppUserPrincipal actor,UUID id) {
        var v=accountCurrent(actor,id);var form=metadataForm(v.proposed());form.setReason("Account reactivation");
        proposeAccountVersion(actor,id,v.id(),"REACTIVATE",UUID.randomUUID(),form,true);
    }
    @Transactional(readOnly=true)
    public Version accountCurrent(AppUserPrincipal actor,UUID account) {
        requireActor(actor,"ACCOUNTING_ACCOUNTS_VIEW");return books.currentVersion(actor.getSaccoId(),account).orElseThrow(()->invalid("account"));
    }
    public static EditForm metadataForm(Account a) {
        var f=new EditForm();f.setName(a.name());f.setNameSw(a.nameSw());f.setDescription(a.description());
        if(a.reporting()!=null){f.setCashSection(a.reporting().cashSection());f.setEquityComponent(a.reporting().equityComponent());f.setNote(a.reporting().note());f.setNoteText(a.reporting().noteText());}
        f.setIncomeTaxExpense(a.reporting()!=null && Boolean.TRUE.equals(a.reporting().incomeTaxExpense()));
        return f;
    }
    @Transactional(readOnly=true)
    public Policy accountApprovalPolicy(AppUserPrincipal actor) {
        requireActor(actor,"ACCOUNTING_ACCOUNT_RULES_VIEW");return books.accountPolicy(actor.getSaccoId());
    }
    @Transactional
    public void configureAccountApproval(AppUserPrincipal actor,PolicyForm form) {
        requireActor(actor,"ACCOUNTING_ACCOUNT_RULES_VIEW");requireActor(actor,"ACCOUNTING_ACCOUNT_RULES_CONFIGURE");
        books.lockAccounts(actor.getSaccoId());var old=books.accountPolicy(actor.getSaccoId());require(form.getVersion()==old.version(),"versionStale");
        text(form.getReason(),500,"versionReason");
        var policy=new Policy(old.version()+1,form.isCreateAutomatic(),form.isUpdateAutomatic(),form.isDeactivateAutomatic(),form.isReactivateAutomatic());
        books.saveAccountPolicy(actor.getSaccoId(),policy,form.getReason().strip(),actor.getMemberId(),clock.now());
        audit.log("ACCOUNT_APPROVAL_POLICY",null,"ACCOUNT_POLICY_CHANGED",actor.getMemberId(),policyAudit(actor,old,form.getReason()),policyAudit(actor,policy,form.getReason()));
    }
    private Map<String,Object> policyAudit(AppUserPrincipal a,Policy p,String reason) {
        return Map.of("saccoId",a.getSaccoId(),"stationId",a.getStationId(),"policy",p,"reason",reason,"auditReferenceType","ACCOUNT_POLICY","auditReferenceValue",a.getSaccoId());
    }
    private UUID createAccountVersion(AppUserPrincipal actor,AccountCommand c,UUID key,String reason,boolean complete) {
        return createAccountVersion(actor,c,key,reason,complete,false);
    }
    private UUID createAccountVersion(AppUserPrincipal actor,AccountCommand c,UUID key,String reason,boolean complete,boolean productProvision) {
        require(key!=null,"versionInput");
        require(c!=null && Set.of("HEADING","POSTING").contains(c.kind()),"accountClassification");
        String hash=requestHash(List.of(c,reason,complete));
        var prior=books.versionRequest(actor.getSaccoId(),key);
        if(prior.isPresent()) {require(prior.get().creator().equals(actor.getMemberId()) && Objects.equals(prior.get().branch(),actor.getStationId()) && prior.get().requestHash().equals(hash),"versionRetry");return prior.get().id();}
        require(books.accountCode(actor.getSaccoId(),c.code()).isEmpty(),"duplicate");
        UUID account=UUID.randomUUID();var a=new Account(account,c.code(),c.name(),c.type(),c.normalBalance(),c.kind(),c.purpose(),c.parentId(),true,c.nameSw(),c.description(),c.reporting());
        var v=newDraft(actor,account,null,"CREATE",null,a,key,hash);
        books.createVersion(actor.getSaccoId(),v);
        return productProvision?saveVersionDraft(actor,v,versionForm(a,reason,0),complete):saveAccountVersion(actor,v.id(),versionForm(a,reason,0),complete);
    }
    @Transactional
    public UUID proposeAccountVersion(AppUserPrincipal actor,UUID account,UUID base,String operation,UUID key,EditForm form,boolean complete) {
        requireActor(actor,"ACCOUNTING_ACCOUNTS_UPDATE");books.lockAccounts(actor.getSaccoId());
        require(Set.of("UPDATE","DEACTIVATE","REACTIVATE").contains(operation) && key!=null,"versionInput");
        String hash=metadataRequestHash(form.getIncomeTaxExpense(),account,base,operation,form.getName(),form.getDescription(),form.getCashSection(),form.getEquityComponent(),form.getNote(),form.getNoteText(),form.getReason(),complete);
        var prior=books.versionRequest(actor.getSaccoId(),key);
        if(prior.isPresent()) {require(prior.get().creator().equals(actor.getMemberId()) && Objects.equals(prior.get().branch(),actor.getStationId()) && prior.get().requestHash().equals(hash),"versionRetry");return prior.get().id();}
        var current=books.currentVersion(actor.getSaccoId(),account).orElseThrow(()->invalid("account"));
        require(current.id().equals(base),"versionStale");require(!books.openVersion(actor.getSaccoId(),account),"versionOpen");
        var a=current.proposed();var proposed=new Account(a.id(),a.code(),a.name(),a.type(),a.normalBalance(),a.kind(),a.purpose(),a.parentId(),operation.equals("REACTIVATE") || !operation.equals("DEACTIVATE") && a.active(),a.nameSw(),a.description(),a.reporting());
        var v=newDraft(actor,account,base,operation,a,proposed,key,hash);books.createVersion(actor.getSaccoId(),v);
        return saveAccountVersion(actor,v.id(),versionForm(operation.equals("UPDATE")?new Account(a.id(),a.code(),form.getName(),a.type(),a.normalBalance(),a.kind(),a.purpose(),a.parentId(),a.active(),a.nameSw(),form.getDescription(),versionReporting(a,form)):proposed,form.getReason(),0),complete);
    }
    private Version newDraft(AppUserPrincipal actor,UUID account,UUID base,String op,Account before,Account proposed,UUID key,String hash) {
        return new Version(UUID.randomUUID(),account,books.nextVersion(actor.getSaccoId(),account),base,op,"DRAFT",before,proposed,actor.getMemberId(),"",actor.getStationId(),"",0,0,"DRAFT",null,null,"",clock.now(),null,null,key,hash);
    }
    @Transactional
    public UUID reviseAccountVersion(AppUserPrincipal actor,UUID id,UUID key,EditForm form,boolean complete) {
        requireActor(actor,"ACCOUNTING_ACCOUNTS_VIEW");books.lockAccounts(actor.getSaccoId());var old=findVersion(actor,id);
        require(owner(actor,old) && Set.of("REJECTED","WITHDRAWN").contains(old.state()),"versionTransition");
        requireActor(actor,old.operation().equals("CREATE")?"ACCOUNTING_ACCOUNTS_CREATE":"ACCOUNTING_ACCOUNTS_UPDATE");
        String hash=metadataRequestHash(form.getIncomeTaxExpense(),id,form.getName(),form.getDescription(),form.getCashSection(),form.getEquityComponent(),form.getNote(),form.getNoteText(),form.getReason(),complete);
        var prior=books.versionRequest(actor.getSaccoId(),key);if(prior.isPresent()){require(owner(actor,prior.get()) && prior.get().requestHash().equals(hash),"versionRetry");return prior.get().id();}
        require(key!=null && !books.openVersion(actor.getSaccoId(),old.accountId()),"versionOpen");
        var current=books.currentVersion(actor.getSaccoId(),old.accountId());var before=current.map(Version::proposed).orElse(null);
        require(old.operation().equals("CREATE")?current.isEmpty():current.isPresent(),"versionStale");
        var source=old.proposed();var a=before==null?source:before;
        if(before==null && (a.code().matches("LP-[A-F0-9]{32}-[PI]") || a.type().equals("ASSET") && a.code().matches("131[0-9]{3}")) && books.generatedLoanAccount(actor.getSaccoId(),a.id())) {
            var parent=loanAccountFamily(actor,a.type().equals("ASSET"));int base=Integer.parseInt(parent.code());
            String code=books.availableChartCode(actor.getSaccoId(),base+1,base+999,1).orElseThrow(()->invalid("chartCode"));
            a=new Account(a.id(),code,a.name(),a.type(),a.normalBalance(),a.kind(),a.purpose(),parent.id(),a.active(),a.nameSw(),a.description(),a.reporting());
        }
        var proposed=new Account(a.id(),a.code(),source.name(),a.type(),a.normalBalance(),a.kind(),a.purpose(),a.parentId(),old.operation().equals("REACTIVATE") || !old.operation().equals("DEACTIVATE") && a.active(),source.nameSw(),source.description(),source.reporting());
        var v=newDraft(actor,old.accountId(),current.map(Version::id).orElse(null),old.operation(),before,proposed,key,hash);books.createVersion(actor.getSaccoId(),v);
        form.setRevision(0);return saveAccountVersion(actor,v.id(),form,complete);
    }
    private static EditForm versionForm(Account a,String reason,int revision) {var f=metadataForm(a);f.setReason(reason);f.setRevision(revision);return f;}
    @Transactional
    public UUID saveAccountVersion(AppUserPrincipal actor,UUID id,EditForm form,boolean complete) {
        requireActor(actor,"ACCOUNTING_ACCOUNTS_VIEW");books.lockAccounts(actor.getSaccoId());var v=findVersion(actor,id);requireActor(actor,v.operation().equals("CREATE")?"ACCOUNTING_ACCOUNTS_CREATE":"ACCOUNTING_ACCOUNTS_UPDATE");
        return saveVersionDraft(actor,v,form,complete);
    }
    private UUID saveVersionDraft(AppUserPrincipal actor,Version v,EditForm form,boolean complete) {
        UUID id=v.id();
        require(owner(actor,v) && v.state().equals("DRAFT"),"versionTransition");require(v.revision()==form.getRevision(),"versionStale");
        require(form.getReason()!=null && form.getReason().length()<=500 && form.getName()!=null && form.getName().length()<=160 && (form.getDescription()==null || form.getDescription().length()<=500),"versionInput");
        var a=v.proposed();boolean metadata=Set.of("CREATE","UPDATE").contains(v.operation());
        var proposed=new Account(a.id(),a.code(),metadata?trim(form.getName()):a.name(),a.type(),a.normalBalance(),a.kind(),a.purpose(),a.parentId(),a.active(),a.nameSw(),metadata?trim(form.getDescription()):a.description(),metadata?versionReporting(a,form):a.reporting());
        books.saveVersionDraft(actor.getSaccoId(),v,proposed,trim(form.getReason()));v=books.version(actor.getSaccoId(),id).orElseThrow();
        versionEvent(actor,v,"DRAFT_SAVED",v.reason());
        if(complete) {
            text(v.reason(),500,"versionReason");validateVersion(actor,v);
            var p=books.accountPolicy(actor.getSaccoId());boolean automatic=p.automatic(v.operation());
            books.decideVersion(actor.getSaccoId(),v,automatic?"APPROVED":"PENDING",p.version(),automatic?"AUTOMATIC":"INDEPENDENT",null,"",clock.now());
            v=books.version(actor.getSaccoId(),id).orElseThrow();
            if(automatic)books.applyAccountVersion(actor.getSaccoId(),v);
            else pinReviewer(actor,"ACCOUNT_"+v.operation(),null,"",v.id());
            versionEvent(actor,v,automatic?"AUTOMATIC_APPROVAL":"SUBMITTED",v.reason());
        }
        return id;
    }
    /** Product creation delegates only its generated accounts; it grants no chart-management claims. */
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public ProductAccountVersions provisionLoanProductAccounts(String institution,UUID creator,UUID product,String productName) {
        var member=directory.find(creator).orElseThrow(()->new AccessDeniedException("Product creator unavailable"));
        var actor=new AppUserPrincipal(member,userClaims.effectiveClaims(member.getId(),member.getActiveStaffRolesResolved(),member.isMemberAccess()));
        require(Objects.equals(institution,actor.getSaccoId()),"account");requireActor(actor,"LOAN_PRODUCTS_CREATE");
        books.lockAccounts(institution);initializeChartDefaults(actor);
        String name=trim(productName);
        require(!name.isEmpty(),"name");if(name.length()>140)name=name.substring(0,140);
        var versions=new ArrayList<Version>();
        for(String component:List.of("PRINCIPAL","INTEREST")) {
            boolean principal=component.equals("PRINCIPAL");UUID key=UUID.nameUUIDFromBytes(("PRODUCT_ACCOUNT/"+product+"/"+component).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            var prior=books.versionRequest(institution,key);
            if(prior.isPresent()){versions.add(prior.get().state().equals("APPROVED")?prior.get():books.generatedAccountVersion(institution,prior.get().accountId()).orElseThrow());continue;}
            var parent=loanAccountFamily(actor,principal);
            int base=Integer.parseInt(parent.code());
            String code=books.availableChartCode(institution,base+1,base+999,1).orElseThrow(()->invalid("chartCode"));
            var command=new AccountCommand(code,name+(principal?" - Principal":" - Interest"),principal?"ASSET":"INCOME",principal?"DEBIT":"CREDIT","POSTING",principal?"OTHER":"INCOME",parent.id(),null,"Loan product "+product+" "+component.toLowerCase(Locale.ROOT));
            UUID version=createAccountVersion(actor,command,key,"Generated for loan product "+product,true,true);
            versions.add(books.version(institution,version).orElseThrow());
        }
        provisionLoanProductFeeAccounts(institution,creator,product,productName);
        return new ProductAccountVersions(versions.get(0),versions.get(1));
    }
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void provisionLoanProductFeeAccounts(String institution,UUID creator,UUID product,String productName) {
        var member=directory.find(creator).orElseThrow(()->new AccessDeniedException("Product creator unavailable"));
        var actor=new AppUserPrincipal(member,userClaims.effectiveClaims(member.getId(),member.getActiveStaffRolesResolved(),member.isMemberAccess()));
        require(Objects.equals(institution,actor.getSaccoId()),"account");
        String claim=access.has(actor,"LOAN_PRODUCTS_CONFIGURE")?"LOAN_PRODUCTS_CONFIGURE":access.has(actor,"LOAN_PRODUCTS_UPDATE")?"LOAN_PRODUCTS_UPDATE":"LOAN_PRODUCTS_CREATE";
        requireActor(actor,claim);
        books.lockAccounts(institution);initializeChartDefaults(actor);
        String name=trim(productName);require(!name.isEmpty(),"name");if(name.length()>130)name=name.substring(0,130);
        for(String component:List.of("APPLICATION","PROCESSING")) {
            if(books.productFeeAccount(institution,product,component))continue;
            var root=books.accountCode(institution,"500000").orElseThrow();
            var group=loanAccountGroup(actor,root,"510000","Loan income","Mapato ya mikopo");
            boolean application=component.equals("APPLICATION");
            var family=loanAccountGroup(actor,group,application?"512000":"513000",application?"Application fees":"Processing fees",application?"Ada za maombi":"Ada za uchakataji");
            int base=Integer.parseInt(family.code());
            String code=books.availableChartCode(institution,base+1,base+999,1).orElseThrow(()->invalid("chartCode"));
            UUID key=UUID.nameUUIDFromBytes(("PRODUCT_FEE_ACCOUNT/"+product+"/"+component).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            var command=new AccountCommand(code,name+(application?" - Application fee":" - Processing fee"),"INCOME","CREDIT","POSTING","INCOME",family.id(),null,"Loan product "+product+" "+component.toLowerCase(Locale.ROOT));
            UUID version=createAccountVersion(actor,command,key,"Generated for loan product "+product,true,true);
            books.registerProductFeeAccount(actor,product,component,books.version(institution,version).orElseThrow(),clock.now());
        }
    }
    private Account loanAccountFamily(AppUserPrincipal actor,boolean principal) {
        var root=books.accountCode(actor.getSaccoId(),principal?"110000":"500000").orElseThrow(()->invalid("parent"));
        if(principal)return loanAccountGroup(actor,root,"112000","Loan principal","Mtaji wa mkopo");
        var group=loanAccountGroup(actor,root,"510000","Loan income","Mapato ya mikopo");
        return loanAccountGroup(actor,group,"511000","Loan interest","Riba ya mkopo");
    }
    private Account loanAccountGroup(AppUserPrincipal actor,Account parent,String code,String name,String nameSw) {
        var group=books.accountCode(actor.getSaccoId(),code);
        if(group.isEmpty()) {
            require(!books.pendingCode(actor.getSaccoId(),code),"mainGroupConflict");
            UUID id=persistAccount(actor,new AccountCommand(code,name,parent.type(),normalBalance(parent.type()),"HEADING","OTHER",parent.id(),nameSw,null));
            group=books.account(actor.getSaccoId(),id);
        }
        var a=group.orElseThrow();
        require(a.active() && a.kind().equals("HEADING") && a.type().equals(parent.type()) && a.normalBalance().equals(normalBalance(parent.type())) && Objects.equals(a.parentId(),parent.id()),"mainGroupConflict");
        return a;
    }
    private void validateVersion(AppUserPrincipal actor,Version v) {
        var a=v.proposed();validateAccount(actor,new AccountCommand(a.code(),a.name(),a.type(),a.normalBalance(),a.kind(),a.purpose(),a.parentId(),a.nameSw(),a.description()));
        var current=books.currentVersion(actor.getSaccoId(),v.accountId());
        if(v.operation().equals("CREATE")) {
            require(current.isEmpty() && books.accountCode(actor.getSaccoId(),a.code()).isEmpty(),"duplicate");
            if(a.code().matches("[1-5][0-9]{5}"))onboardingParent(actor,a.parentId(),a.kind().equals("HEADING"));
        } else {
            require(current.isPresent() && current.get().id().equals(v.baseId()),"versionStale");
            if(v.operation().equals("DEACTIVATE")) {require(!mainGroup(a) && !books.standardReportingGroup(actor.getSaccoId(),a.id()),"mainGroupProtected");require(current.get().proposed().active(),"versionTransition");require(!books.activeChildren(actor.getSaccoId(),a.id()),"activeChildren");}
            if(v.operation().equals("REACTIVATE"))require(!current.get().proposed().active(),"versionTransition");
            if(v.operation().equals("UPDATE"))require(!trim(a.name()).equals(trim(v.before().name())) || !trim(a.nameSw()).equals(trim(v.before().nameSw())) || !trim(a.description()).equals(trim(v.before().description())) || !Objects.equals(a.reporting(),v.before().reporting()),"versionUnchanged");
        }
    }
    @Transactional
    public void accountVersionAction(AppUserPrincipal actor,UUID id,int revision,String action,String reason) {
        requireActor(actor,"ACCOUNTING_ACCOUNTS_VIEW");books.lockAccounts(actor.getSaccoId());var v=findVersion(actor,id);
        require(Set.of("APPROVE","REJECT","WITHDRAW").contains(action),"versionInput");
        String target=switch(action){case "APPROVE"->"APPROVED";case "REJECT"->"REJECTED";default->"WITHDRAWN";};
        if(action.equals("WITHDRAW"))requireActor(actor,v.operation().equals("CREATE")?"ACCOUNTING_ACCOUNTS_CREATE":"ACCOUNTING_ACCOUNTS_UPDATE");
        else {requireActor(actor,"ACCOUNTING_ACCOUNT_APPROVAL_VIEW");requireActor(actor,"ACCOUNTING_ACCOUNT_APPROVAL_"+action);require(!v.creator().equals(actor.getMemberId()),"versionSelfApproval");}
        if(v.state().equals(target) && v.revision()==revision+1 && (action.equals("WITHDRAW")?owner(actor,v):Objects.equals(v.reviewer(),actor.getMemberId())) && Objects.equals(v.decisionReason(),trim(reason)))return;
        require(v.revision()==revision,"versionStale");
        require(action.equals("WITHDRAW")?owner(actor,v) && Set.of("DRAFT","PENDING").contains(v.state()):v.state().equals("PENDING"),"versionTransition");
        text(reason,500,"versionReason");
        if(!action.equals("WITHDRAW"))requireReviewer(actor,"ACCOUNT_"+v.operation(),id);
        if(action.equals("APPROVE")){require(v.policyVersion()==books.accountPolicy(actor.getSaccoId()).version(),"versionPolicyChanged");validateVersion(actor,v);}
        books.decideVersion(actor.getSaccoId(),v,target,v.policyVersion(),v.mode(),action.equals("WITHDRAW")?null:actor.getMemberId(),reason.strip(),clock.now());
        v=books.version(actor.getSaccoId(),id).orElseThrow();if(action.equals("APPROVE"))books.applyAccountVersion(actor.getSaccoId(),v);
        versionEvent(actor,v,action,reason.strip());
    }
    @Transactional(readOnly=true)
    public Page<Version> accountVersionRegister(AppUserPrincipal actor,String state,String search,String sort,String direction,int page,int size) {
        requireActor(actor,"ACCOUNTING_ACCOUNTS_VIEW");page(page);require(Set.of(10,25,30,50).contains(size) && search!=null && search.length()<=100 && Set.of("","DRAFT","PENDING","APPROVED","REJECTED","WITHDRAWN").contains(state),"versionInput");
        boolean all=institutionReview(actor);var rows=books.versionRegister(actor.getSaccoId(),actor.getStationId(),actor.getMemberId(),all,state,search,sort,direction,page,size);
        return new Page<>(rows.stream().limit(size).toList(),page,rows.size()>size);
    }
    @Transactional(readOnly=true)
    public Details accountVersionDetails(AppUserPrincipal actor,UUID id,int historyPage,int eventPage) {
        page(historyPage);page(eventPage);var v=findVersion(actor,id);var actions=new LinkedHashSet<String>();
        if(owner(actor,v)) {
            String claim=v.operation().equals("CREATE")?"ACCOUNTING_ACCOUNTS_CREATE":"ACCOUNTING_ACCOUNTS_UPDATE";
            if(access.has(actor,claim)) {requireActor(actor,claim);if(v.state().equals("DRAFT"))actions.add("EDIT");if(Set.of("DRAFT","PENDING").contains(v.state()))actions.add("WITHDRAW");if(Set.of("REJECTED","WITHDRAWN").contains(v.state()))actions.add("REVISE");}
        }
        if(v.state().equals("PENDING") && !v.creator().equals(actor.getMemberId()) && institutionReview(actor) && books.reviewerAllowed(actor,"ACCOUNT_"+v.operation(),v.id())) {
            for(String act:List.of("APPROVE","REJECT"))if(access.has(actor,"ACCOUNTING_ACCOUNT_APPROVAL_"+act)){requireActor(actor,"ACCOUNTING_ACCOUNT_APPROVAL_"+act);actions.add(act);}
        }
        var history=books.accountVersions(actor.getSaccoId(),v.accountId(),historyPage,actor.getMemberId(),actor.getStationId(),institutionReview(actor));var events=books.accountVersionEvents(actor.getSaccoId(),id,eventPage);
        String parent=v.proposed().parentId()==null?"":books.account(actor.getSaccoId(),v.proposed().parentId()).map(a->a.code()+" · "+a.name()).orElse("");
        return new Details(v,books.currentVersion(actor.getSaccoId(),v.accountId()).map(Version::id).orElse(null),parent,Set.copyOf(actions),history.stream().limit(25).toList(),historyPage,history.size()>25,events.stream().limit(25).toList(),eventPage,events.size()>25);
    }
    private boolean owner(AppUserPrincipal actor,Version v) {return v.creator().equals(actor.getMemberId()) && Objects.equals(v.branch(),actor.getStationId());}
    private boolean institutionReview(AppUserPrincipal actor) {
        if(!access.has(actor,"ACCOUNTING_ACCOUNT_APPROVAL_VIEW"))return false;requireActor(actor,"ACCOUNTING_ACCOUNT_APPROVAL_VIEW");return true;
    }
    private Version findVersion(AppUserPrincipal actor,UUID id) {
        requireActor(actor,"ACCOUNTING_ACCOUNTS_VIEW");var v=books.version(actor.getSaccoId(),id).orElseThrow(()->new AccessDeniedException("Account version unavailable"));
        if(!Set.of("BASELINE","APPROVED").contains(v.state()) && !owner(actor,v))
            requireActor(actor,"ACCOUNTING_ACCOUNT_APPROVAL_VIEW");
        return v;
    }
    private void versionEvent(AppUserPrincipal actor,Version v,String action,String reason) {
        books.accountVersionEvent(actor.getSaccoId(),v,action,actor.getMemberId(),actor.getStationId(),reason,clock.now());
        var before=new LinkedHashMap<String,Object>();before.put("account",v.before());
        var after=new LinkedHashMap<String,Object>();after.put("account",v.proposed());after.put("versionId",v.id());after.put("version",v.number());after.put("state",v.state());after.put("mode",v.mode());after.put("policyVersion",v.policyVersion());after.put("reason",reason);
        after.put("saccoId",actor.getSaccoId());after.put("stationId",actor.getStationId());after.put("auditReferenceType","ACCOUNT");after.put("auditReferenceValue",v.proposed().code());
        audit.log("ACCOUNT",v.accountId(),"ACCOUNT_VERSION_"+action,actor.getMemberId(),before,after);
    }
    private static String metadataRequestHash(Boolean incomeTaxExpense,Object... fields) {
        var request=Arrays.asList(fields);
        return requestHash(incomeTaxExpense==null?request:List.of(request,incomeTaxExpense));
    }
    private static String requestHash(Object value) {
        try {return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(GeneralLedgerRepository.json(value).getBytes(java.nio.charset.StandardCharsets.UTF_8)));}
        catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }
    /** Called in the transaction that submits the underlying request. Older requests keep their original reviewers. */
    public void pinReviewer(AppUserPrincipal actor,String workflow,String branch,String context,UUID request) {
        books.pinReviewer(actor,workflow,branch,context,request);
    }

    public boolean reviewerAllowed(AppUserPrincipal actor,String workflow,UUID request) {
        return books.reviewerAllowed(actor,workflow,request);
    }

    public void requireReviewer(AppUserPrincipal actor,String workflow,UUID request) {
        if (!books.reviewerAllowed(actor,workflow,request)) throw new AccessDeniedException("Assigned workflow reviewer required");
    }

    public void requireActor(AppUserPrincipal actor,String claim) {
        requireScope(actor);
        if (!access.has(actor, claim)) {
            var claims = UserClaim.fromStoredName(claim).stream().sorted().toList();
            throw new com.sacco.mvp.security.MissingPermissionException(claims, claims.size() > 1);
        }
        if (!liveClaims(actor).contains(UserClaim.valueOf(claim))) {
            throw new com.sacco.mvp.security.MissingPermissionException(UserClaim.valueOf(claim));
        }
    }

    public Set<UserClaim> actorClaims(AppUserPrincipal actor) {
        requireScope(actor);
        var claims = EnumSet.noneOf(UserClaim.class);
        liveClaims(actor).stream().filter(claim -> actor.getClaims().contains(claim.name())).forEach(claims::add);
        return claims;
    }

    /** The caller's current portfolio, or the whole branch when explicitly authorized. */
    public UUID portfolioOfficer(AppUserPrincipal actor) {
        requireScope(actor);
        return actor.getClaims().contains(UserClaim.OTHER_OFFICER_PORTFOLIOS_VIEW.name())
            && liveClaims(actor).contains(UserClaim.OTHER_OFFICER_PORTFOLIOS_VIEW) ? null : actor.getMemberId();
    }

    public void requirePortfolioClient(AppUserPrincipal actor, UUID client) {
        requirePortfolioRecord(actor, client, false);
    }

    public void requirePortfolioLoan(AppUserPrincipal actor, UUID loan) {
        requirePortfolioRecord(actor, loan, true);
    }

    private void requirePortfolioRecord(AppUserPrincipal actor, UUID id, boolean loan) {
        UUID officer = portfolioOfficer(actor);
        requirePortfolioRecord(actor.getSaccoId(), actor.getStationId(), id, officer, loan);
    }

    public void requirePortfolioClient(com.sacco.mvp.branches.service.BranchService.ReadScope scope, UUID client) {
        requirePortfolioRecord(scope.institution(),scope.branch().id(),client,scope.portfolioOfficer(),false);
    }

    public void requirePortfolioLoan(com.sacco.mvp.branches.service.BranchService.ReadScope scope, UUID loan) {
        requirePortfolioRecord(scope.institution(),scope.branch().id(),loan,scope.portfolioOfficer(),true);
    }

    private void requirePortfolioRecord(String institution, String branch, UUID id, UUID officer, boolean loan) {
        var visible = books.portfolioVisibility(institution, branch, id, officer, loan);
        if (visible.isEmpty()) throw new AccessDeniedException("Record unavailable");
        if (!visible.get()) throw new com.sacco.mvp.security.MissingPermissionException(UserClaim.OTHER_OFFICER_PORTFOLIOS_VIEW);
    }

    private Set<UserClaim> liveClaims(AppUserPrincipal actor) {
        var current=directory.find(actor.getMemberId()).orElseThrow(()->new AccessDeniedException("Accounting access unavailable"));
        if(!current.isStaffAccessActive() || current.getStatus()!=MemberStatus.ACTIVE || current.getActiveStaffRolesResolved().contains(Position.ADMIN)
            || !Objects.equals(current.getSaccoId(),actor.getSaccoId()) || !Objects.equals(current.getStationId(),actor.getStationId())
            || institutions.findActiveSacco(actor.getSaccoId()).isEmpty()
            || institutions.findStation(actor.getSaccoId(),actor.getStationId()).filter(SaccoStation::isActive)
                .filter(station->station.getAccessStatus()==SaccoAccessStatus.ACTIVE).isEmpty())
            throw new AccessDeniedException("Accounting permission unavailable");
        return userClaims.effectiveClaims(current.getId(),current.getActiveStaffRolesResolved(),current.isMemberAccess());
    }
    private void requireScope(AppUserPrincipal actor) {
        if(actor==null || !actor.isStaffSession() || actor.isPlatformIdentity() || actor.getMemberId()==null || actor.getSaccoId()==null || actor.getSaccoId().isBlank() || actor.getStationId()==null || actor.getStationId().isBlank()) throw new AccessDeniedException("Institution and branch staff workspace required");
    }
    private void event(AppUserPrincipal actor,UUID id,String action,Map<String,Object> details) {
        audit.logEvent("ACCOUNT",id,action,actor.getMemberId(),AuditEventStatus.SUCCESS,action,"ACCOUNT",String.valueOf(details.getOrDefault("accountCode",id)),actor.getSaccoId(),actor.getStationId(),details);
    }
    private static int page(int page) {require(page>=0 && page<=10000,"page");return page;}
    private static void text(String value,int max,String key) {require(value!=null && !value.isBlank() && value.length()<=max && value.chars().noneMatch(c->c<32),key);}
    private static void require(boolean condition,String key) {if(!condition)throw invalid(key);}
    private static IllegalArgumentException invalid(String key) {return new IllegalArgumentException("accounting.error."+key);}
}
