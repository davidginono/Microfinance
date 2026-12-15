package com.sacco.mvp.accounting.statements.service;

import com.sacco.mvp.accounting.statements.dto.StatementModels.*;
import com.sacco.mvp.accounting.statements.repository.StatementRepository;
import com.sacco.mvp.accounting.service.GeneralLedgerService;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.security.MissingPermissionException;
import com.sacco.mvp.domain.UserClaim;
import com.sacco.mvp.branches.service.BranchService.ReadScope;
import static com.sacco.mvp.domain.UserClaim.*;
import java.util.function.Predicate;
import com.sacco.mvp.service.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.security.access.AccessDeniedException;
import tools.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import static com.sacco.mvp.accounting.statements.dto.StatementModels.*;

@Service @RequiredArgsConstructor
public class StatementService {
    private static final int SNAPSHOT_VERSION = 7;

    private final StatementRepository repository;
    private final com.sacco.mvp.accounting.statements.repository.StatementSetupRepository setupRepository;
    private final GeneralLedgerService access;
    private final ObjectMapper mapper;
    private final ApplicationClock clock;
    private final AuditService audit;
    private final PlatformTransactionManager transactionManager;
    private final ReportExportLimiter limiter;
    private static List<Kind> available(Predicate<UserClaim> permits, List<Kind> candidates) {
        var available = candidates.stream().filter(kind -> permits.test(kind.viewClaim)).toList();
        if (available.isEmpty() || !permits.test(FINANCIAL_REPORTS_VIEW)) {
            var options = candidates.stream()
                .map(kind -> List.of(FINANCIAL_REPORTS_VIEW, kind.viewClaim).stream().filter(permits.negate()).toList())
                .distinct().toList();
            if (options.contains(List.of(FINANCIAL_REPORTS_VIEW))) throw new MissingPermissionException(FINANCIAL_REPORTS_VIEW);
            throw new MissingPermissionException(options);
        }
        return available;
    }

    @Transactional(readOnly=true)
    public List<Kind> availableKinds(AppUserPrincipal actor, List<Kind> candidates) {
        return available(access.actorClaims(actor)::contains, candidates);
    }

    private static void requireReport(Set<UserClaim> grants, Kind kind, Kind source, boolean export, boolean wide) {
        var required = EnumSet.of(FINANCIAL_REPORTS_VIEW, kind.viewClaim);
        if (kind == Kind.TRIAL && source != null) required.add(source.viewClaim);
        if (export) required.add(FINANCIAL_REPORTS_EXPORT);
        if (wide) required.add(FINANCIAL_REPORTS_INSTITUTION);
        MissingPermissionException.requireAll(grants::contains, required.toArray(UserClaim[]::new));
    }

    @Transactional(isolation=Isolation.READ_COMMITTED,timeout=40)
    public UUID generate(AppUserPrincipal a,Parameters p,UUID key,Kind kind){
        require(Kind.STATEMENTS.contains(kind),"selection");
        return limiter.run(()->request(a,p,key,null,kind));
    }
    /** Called under the financial-year posting lock. The snapshot and close event commit together. */
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public UUID captureYearEnd(AppUserPrincipal actor,int year,UUID key) {
        requireReport(access.actorClaims(actor),Kind.POSITION,null,false,true);
        var period=new Parameters(LocalDate.of(year,1,1),LocalDate.of(year,12,31),true);
        require(period.through().isBefore(clock.today()),"dates");
        return limiter.run(()->{
            UUID id=capture(actor,period,key);
            repository.save(id,actor,clock.now());
            log(actor,id,"SAVE_SNAPSHOT");
            return id;
        });
    }

    @Transactional(readOnly=true)
    public List<LedgerAccount> ledgerAccounts(AppUserPrincipal actor,String search,int page,UUID selected){
        requireReport(access.actorClaims(actor), Kind.LEDGER, null, false, false);page(page);
        require(search!=null&&search.length()<=100,"filter");
        return repository.ledgerAccounts(actor.getSaccoId(),search.strip(),page*25,selected);
    }
    @Transactional(isolation=Isolation.READ_COMMITTED,timeout=40)
    public UUID generateLedger(AppUserPrincipal actor,LocalDate from,LocalDate through,UUID account,UUID key){
        return limiter.run(()->request(actor,new Parameters(from,through,false),key,account,Kind.LEDGER));
    }
    private UUID request(AppUserPrincipal a,Parameters p,UUID key,UUID account,Kind kind){
        require(p!=null&&p.from()!=null&&p.through()!=null&&key!=null,"dates");requireReport(access.actorClaims(a),kind,null,false,p.institutionWide());
        require(!p.through().isBefore(p.from())&&!p.through().isAfter(clock.today())&&!p.through().isAfter(p.from().plusDays(366))&&p.from().getYear()>=1901,"dates");
        if(account!=null)require(!repository.ledgerAccounts(a.getSaccoId(),"",0,account).isEmpty(),"selection");
        repository.lockRequest(a,key);var duplicate=repository.duplicate(a,key);
        if(duplicate.isPresent()){var old=duplicate.get();require(old.from().equals(p.from())&&old.through().equals(p.through())&&old.wide()==p.institutionWide(),"retry");return old.id();}
        // Take the coherent snapshot only after the retry lock is acquired. An RR snapshot taken
        // before waiting could miss the preceding request's commit and defeat concurrent retries.
        var capture=new TransactionTemplate(transactionManager);capture.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);capture.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);capture.setTimeout(30);
        return capture.execute(status->capture(a,p,key));
    }
    private UUID capture(AppUserPrincipal a,Parameters p,UUID key){
        UUID id=UUID.randomUUID();var now=clock.now();repository.create(id,a,p,now,key);
        require(repository.capture(id,a,p,now)<=100000,"limit");var balances=repository.balances(id,a.getSaccoId(),p);require(balances.size()<=2000,"limit");
        var cash=repository.cash(id,p,balances);require(cash.size()<=20000,"limit");var setup=setupRepository.latest(a.getSaccoId()).map(v->mapper.readValue(v.payload(),com.sacco.mvp.accounting.statements.dto.StatementSetupModels.Setup.class)).orElse(com.sacco.mvp.accounting.statements.dto.StatementSetupModels.Setup.empty());
        var accountIds=new HashSet<UUID>();balances.forEach(b->accountIds.add(b.id()));
        require(setup.components().stream().allMatch(c->accountIds.containsAll(c.accounts()))&&setup.notes().stream().allMatch(n->accountIds.containsAll(n.accounts())),"setupAccounts");
        var movements=setupRepository.movements(id,p);require(movements.size()<=32000,"limit");
        balances=notes(balances,setup);
        var calculated=StatementCalculator.calculate(EquityStatementCalculator.incomeWithoutClosings(balances,movements),cash,p,false);var identity=repository.identity(a);
        var equity=EquityStatementCalculator.calculate(balances,movements,setup);var checks=new ArrayList<>(calculated.checks());checks.removeIf(c->c.key().equals("equity"));checks.addAll(equity.checks());
        if(setup.notes().isEmpty())checks.add(new Check("notesSetup",null));
        else {var familyNotes=new HashMap<UUID,Set<Integer>>();for(var b:balances)if(b.mapping()!=null&&b.mapping().groupId()!=null)familyNotes.computeIfAbsent(b.mapping().groupId(),k->new HashSet<>()).add(b.mapping().note());if(familyNotes.values().stream().anyMatch(n->n.size()>1&&n.stream().anyMatch(i->i>0)))checks.add(new Check("notesLinks",null));}

        var openings=repository.openingSources(a,p,now);
        require(openings.size()<=2000,"limit");
        var snapshot=new Snapshot(SNAPSHOT_VERSION,id,p,now,a.getSaccoId(),a.getStationId(),identity[0],identity[1],balances,profitNote(calculated.position(),setup),calculated.income(),calculated.cash(),equity.columns(),equity.current(),List.copyOf(checks),setup,equity.previous(),List.copyOf(movements),openings);
        String payload=mapper.writeValueAsString(snapshot);require(payload.length()<=8*1024*1024,"limit");repository.payload(id,payload,sha(payload.getBytes(StandardCharsets.UTF_8)));
        log(a,id,"PREVIEW");return id;
    }
    private static List<Row> profitNote(List<Row> rows,com.sacco.mvp.accounting.statements.dto.StatementSetupModels.Setup setup){
        int note=setup.notes().stream().filter(n->n.includeProfit()).mapToInt(n->n.number()).findFirst().orElse(0);
        if(note==0)return rows;return rows.stream().map(r->r.key().equals("earnings")?new Row(r.key(),r.code(),r.label(),note,r.section(),r.accounts(),r.current(),r.previous(),r.total()):r).toList();
    }
    private static List<Balance> notes(List<Balance> balances,com.sacco.mvp.accounting.statements.dto.StatementSetupModels.Setup setup){
        if(!setup.hasLayoutNotes())return balances;var byAccount=new HashMap<UUID,Integer>();for(var n:setup.notes())for(UUID id:n.accounts())byAccount.put(id,n.number());
        return balances.stream().map(b->{var m=b.mapping();if(m==null)return b;var mapping=new Mapping(m.accountId(),m.line(),m.section(),m.cashSection(),m.equityComponent(),byAccount.getOrDefault(b.id(),0),"",m.groupId(),m.groupCode(),m.incomeTaxExpense());return new Balance(b.id(),b.code(),b.name(),b.type(),b.purpose(),mapping,b.opening(),b.debit(),b.credit(),b.closing(),b.previousOpening(),b.previousDebit(),b.previousCredit(),b.previousClosing());}).toList();
    }
    @Transactional(readOnly=true)
    public Run get(AppUserPrincipal actor, UUID id, Kind kind, Kind source, boolean export) {
        var grants = access.actorClaims(actor);
        requireReport(grants, kind, source, export, false);
        var stored = repository.find(id,actor).orElseThrow(() -> new AccessDeniedException("Statement unavailable"));
        if (stored.wide()) {
            MissingPermissionException.requireAll(grants::contains, FINANCIAL_REPORTS_INSTITUTION);
            if (kind == Kind.LEDGER) throw new AccessDeniedException("Branch ledger required");
        }
        return verifiedRun(id, stored);
    }

    public List<Kind> branchKinds(ReadScope scope) {
        scope.requireOpen();
        return available(scope::permits, Kind.STATEMENTS);
    }

    @Transactional(readOnly=true)
    public List<StatementRepository.Stored> branchSaved(ReadScope scope,int page) {
        branchKinds(scope);
        page(page);
        return repository.branchSaved(scope.institution(),scope.branch().id(),page);
    }

    @Transactional(readOnly=true)
    public Run branchSaved(ReadScope scope,UUID id,Kind kind) {
        scope.requireOpen();
        require(Kind.STATEMENTS.contains(kind),"selection");
        MissingPermissionException.requireAll(scope::permits, FINANCIAL_REPORTS_VIEW, kind.viewClaim);
        var stored=repository.branchSaved(scope.institution(),scope.branch().id(),id)
            .orElseThrow(()->new AccessDeniedException("Statement unavailable"));
        return verifiedRun(id,stored);
    }

    private Run verifiedRun(UUID id,StatementRepository.Stored stored) {
        if(stored.payload()==null||!sha(stored.payload().getBytes(StandardCharsets.UTF_8)).equals(stored.checksum()))throw new IllegalStateException("Statement integrity check failed");
        var snapshot=mapper.readValue(stored.payload(),Snapshot.class);require((snapshot.version()>=1&&snapshot.version()<=SNAPSHOT_VERSION)&&snapshot.id().equals(id),"snapshot");
        return new Run(id,stored.from(),stored.through(),stored.generated(),stored.wide(),stored.saved(),snapshot);
    }
    @Transactional(readOnly=true)
    public List<StatementRepository.Stored> history(AppUserPrincipal actor,int page,String sort) {
        var grants = access.actorClaims(actor);
        var kinds = available(grants::contains, List.of(Kind.values()));
        page(page);
        require(Set.of("newest","oldest","from","from_desc","through","through_desc","status","status_desc").contains(sort),"filter");
        boolean wide = grants.contains(FINANCIAL_REPORTS_INSTITUTION) && kinds.stream().anyMatch(Kind.STATEMENTS::contains);
        return repository.history(actor,page,sort,wide);
    }

    @Transactional public void save(AppUserPrincipal actor,UUID id,Kind kind,Kind source) {
        get(actor,id,kind,source,false);
        repository.save(id,actor,clock.now());
        log(actor,id,"SAVE_SNAPSHOT");
    }
    public List<Balance> selected(Snapshot s,Kind kind,String line){
        if(line==null||line.isBlank())return s.balances();
        List<Row> rows=switch(kind){case POSITION->s.position();case INCOME->s.income();case CASH_FLOW->s.cashFlow();default->throw new IllegalArgumentException("fs.error.selection");};
        var row=rows.stream().filter(r->r.key().equals(line)&&!r.accounts().isEmpty()).findFirst().orElseThrow(()->new IllegalArgumentException("fs.error.selection"));
        var ids=new HashSet<>(row.accounts());return s.balances().stream().filter(b->ids.contains(b.id())).toList();
    }
    @Transactional(readOnly=true) public List<Activity> activity(AppUserPrincipal a,UUID id,UUID account,int page){var run=get(a,id,Kind.LEDGER,null,false);branchActivity(run);page(page);require(run.snapshot().balances().stream().anyMatch(b->b.id().equals(account)),"selection");return repository.activity(id,account,run.snapshot().parameters(),page,31,access.actorClaims(a));}
    @Transactional(readOnly=true) public List<Activity> activityExport(AppUserPrincipal a,UUID id,UUID account){var run=get(a,id,Kind.LEDGER,null,true);branchActivity(run);require(run.snapshot().balances().stream().anyMatch(b->b.id().equals(account)),"selection");var rows=repository.activity(id,account,run.snapshot().parameters(),0,5001,Set.of());require(rows.size()<=5000,"limit");return rows;}
    @Transactional(readOnly=true)
    public List<LedgerRow> ledgerRows(AppUserPrincipal actor,Run run,UUID account,int page,String search) {
        var grants=access.actorClaims(actor);
        requireReport(grants, Kind.LEDGER, null, false, false);
        requireBranchRun(actor,run);
        page(page);
        return ledgerRows(run,account,page,31,search,grants);
    }

    @Transactional(readOnly=true)
    public List<LedgerRow> ledgerExport(AppUserPrincipal actor,Run run,UUID account) {
        requireReport(access.actorClaims(actor), Kind.LEDGER, null, true, false);
        requireBranchRun(actor,run);
        int emptyAccountAllowance=account==null?run.snapshot().balances().size():1;
        var rows=ledgerRows(run,account,0,5001+emptyAccountAllowance,"",Set.of());
        require(rows.stream().filter(row->row.activity()!=null).count()<=5000,"limit");
        return rows;
    }

    @Transactional(readOnly=true)
    public Set<UUID> matchingAccounts(Run run,String search) {
        String term=normalizeSearch(search);
        if(term.isEmpty())return Set.of();
        var references=run.institutionWide()?Set.<UUID>of():repository.accountsForVoucher(run.id(),term);
        var result=new HashSet<UUID>();
        for(var balance:run.snapshot().balances()){
            if(references.contains(balance.id()) || matchesAccount(balance,term))result.add(balance.id());
        }
        return result;
    }

    private static String normalizeSearch(String search) {
        require(search!=null && search.length()<=100 && search.chars().noneMatch(Character::isISOControl),"filter");
        return search.strip().toLowerCase(Locale.ROOT);
    }

    private static boolean matchesAccount(Balance balance,String term) {
        return balance.code().toLowerCase(Locale.ROOT).contains(term) || balance.name().toLowerCase(Locale.ROOT).contains(term);
    }

    private List<LedgerRow> ledgerRows(Run run,UUID account,int page,int limit,String search,Set<UserClaim> grants) {
        branchActivity(run);
        String term=normalizeSearch(search);
        var balances=run.snapshot().balances().stream().filter(row->account==null || row.id().equals(account)).toList();
        require(account==null || !balances.isEmpty(),"selection");
        var matches=new HashSet<UUID>();
        if(!term.isEmpty())for(var balance:balances)
            if(matchesAccount(balance,term))
                matches.add(balance.id());
        return repository.ledgerRows(run.id(),balances.stream().map(Balance::id).toList(),
            run.snapshot().parameters(),term,matches,page,limit,grants);
    }

    private static void requireBranchRun(AppUserPrincipal actor,Run run) {
        var snapshot=run.snapshot();
        if(!Objects.equals(actor.getSaccoId(),snapshot.institution()) || !Objects.equals(actor.getStationId(),snapshot.branch()))
            throw new AccessDeniedException("Statement unavailable");
    }

    private static void branchActivity(Run run){if(run.institutionWide())throw new AccessDeniedException("Institution aggregation does not authorize cross-branch transaction access");}
    @Transactional(readOnly=true) public Optional<byte[]> artifact(AppUserPrincipal a,UUID id,Kind kind,String format,String language){get(a,id,kind,null,true);return repository.artifact(id,kind,format,language).map(StatementService::verified);}
    @Transactional public byte[] retain(AppUserPrincipal a,UUID id,Kind kind,String format,String language,byte[] bytes){get(a,id,kind,null,true);require(bytes.length<=32*1024*1024,"limit");repository.artifact(id,kind,format,language,bytes,sha(bytes));log(a,id,"EXPORT_"+format);return verified(repository.artifact(id,kind,format,language).orElseThrow());}
    private static byte[] verified(StatementRepository.Artifact artifact){if(!sha(artifact.bytes()).equals(artifact.checksum()))throw new IllegalStateException("Statement artifact integrity check failed");return artifact.bytes();}
    public static String sha(byte[] bytes){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    private void log(AppUserPrincipal a,UUID id,String action){audit.log("STATEMENT",id,action,a.getMemberId(),null,Map.of("saccoId",a.getSaccoId(),"stationId",a.getStationId()));}
    private static void page(int page){require(page>=0&&page<=10000,"filter");}
    private static void require(boolean condition,String key){if(!condition)throw new IllegalArgumentException("fs.error."+key);}
}
