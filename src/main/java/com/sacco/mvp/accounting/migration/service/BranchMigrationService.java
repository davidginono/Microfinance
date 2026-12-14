package com.sacco.mvp.accounting.migration.service;

import com.sacco.mvp.accounting.dto.OpeningBalanceDtos.Form;
import com.sacco.mvp.accounting.migration.dto.MigrationData.*;
import com.sacco.mvp.accounting.migration.repository.BranchMigrationRepository;
import com.sacco.mvp.accounting.migration.repository.BranchMigrationRepository.Stored;
import com.sacco.mvp.accounting.service.GeneralLedgerService;
import com.sacco.mvp.accounting.service.OpeningBalanceService;
import com.sacco.mvp.domain.UserClaim;
import com.sacco.mvp.security.*;
import com.sacco.mvp.service.ApplicationClock;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import tools.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.security.MessageDigest;
import java.util.*;
import static com.sacco.mvp.domain.UserClaim.*;

@Service
@RequiredArgsConstructor
public class BranchMigrationService {
    private final BranchMigrationRepository repo;
    private final BranchMigrationReader reader;
    private final GeneralLedgerService ledger;
    private final OpeningBalanceService openings;
    private final ApplicationClock clock;
    private final ObjectMapper json;
    public record Download(UUID ticket,LocalDate cutoff,Catalog catalog) {}
    public record Screen(UUID id,LocalDate cutoff,int revision,String state,boolean review,Preview preview,boolean canRevise) {}

    public void authorize(AppUserPrincipal a, boolean review){
        var live=ledger.actorClaims(a);
        MissingPermissionException.requireAll(live::contains,review?BRANCH_MIGRATION_APPROVE:BRANCH_MIGRATION_CREATE,
            ACCOUNTING_OPENING_BALANCES_VIEW,review?ACCOUNTING_OPENING_BALANCES_APPROVE:ACCOUNTING_OPENING_BALANCES_CREATE,
            CLIENT_ONBOARDING_VIEW,LOAN_RECORDING_VIEW,GROUP_LENDING_VIEW,LOAN_PRODUCTS_VIEW,ACCOUNTING_ACCOUNTS_VIEW);
    }
    private void publicationClaims(AppUserPrincipal a,Preview p){
        var claims=EnumSet.noneOf(UserClaim.class);
        if(!p.loans().isEmpty())claims.add(LOAN_RECORDING_CREATE);
        if(p.loans().stream().anyMatch(l->l.group()!=null))claims.add(GROUP_LENDING_CREATE);
        if(p.vouchers().stream().anyMatch(v->v.type().equals("JOURNAL")))claims.add(ACCOUNTING_JOURNALS_CREATE);
        if(p.vouchers().stream().anyMatch(v->!v.type().equals("JOURNAL")))claims.add(ACCOUNTING_BUSINESS_CREATE);
        var live=ledger.actorClaims(a);MissingPermissionException.requireAll(live::contains,claims.toArray(UserClaim[]::new));
    }
    @Transactional(readOnly=true)
    public List<Recent> recent(AppUserPrincipal a){authorize(a,false);return repo.recent(a);}
    @Transactional(isolation=Isolation.REPEATABLE_READ)
    public Download issue(AppUserPrincipal a,LocalDate cutoff) {
        authorize(a,false);
        if(cutoff==null||cutoff.isAfter(clock.today()))throw new IllegalArgumentException("migration.error.date");
        if(openings.baseline(a).isPresent())throw new IllegalArgumentException("migration.alreadyOpened");
        var catalog=catalog(a,cutoff);UUID id=UUID.randomUUID();
        repo.issue(a,id,cutoff,hash(catalog));
        return new Download(id,cutoff,catalog);
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Download download(AppUserPrincipal a,UUID id){
        authorize(a,false);var d=owned(a,id);var c=catalog(a,d.cutoff());unchanged(d,c);return new Download(d.workbookKey(),d.cutoff(),c);
    }
    @Transactional
    public UUID revise(AppUserPrincipal a,UUID id){
        authorize(a,false);var d=owned(a,id);
        if(!d.state().equals("RETURNED")||openings.baseline(a).isPresent())throw new IllegalArgumentException("migration.changed");
        return repo.revise(a,d,hash(catalog(a,d.cutoff())));
    }
    @Transactional(readOnly=true)
    public Screen screen(AppUserPrincipal a,UUID id){
        var live=ledger.actorClaims(a);
        if(!live.contains(BRANCH_MIGRATION_CREATE) && !live.contains(BRANCH_MIGRATION_APPROVE))
            throw new MissingPermissionException(List.of(BRANCH_MIGRATION_CREATE,BRANCH_MIGRATION_APPROVE),true);
        var d=scoped(a,id,false);
        if(d.maker().equals(a.getMemberId()))authorize(a,false);
        else {authorize(a,true);if(d.state().equals("DRAFT"))throw new AccessDeniedException("Draft owner required");
            if(d.state().equals("FROZEN"))ledger.requireReviewer(a,"OPENING",id);}
        var preview=decode(d);
        if(preview!=null)checkVisible(a,preview,catalog(a,d.cutoff()));
        return new Screen(id,d.cutoff(),d.revision(),d.state(),d.review()==null?openings.approvalRequired(a):d.review(),preview,
            d.state().equals("RETURNED")&&d.maker().equals(a.getMemberId()));
    }
    public void preview(AppUserPrincipal a,UUID id,int revision,byte[] bytes){
        authorize(a,false);var d=owned(a,id);
        if(!d.state().equals("DRAFT")||revision!=d.revision())throw new IllegalArgumentException("migration.changed");
        var c=catalog(a,d.cutoff());unchanged(d,c);
        var preview=reader.read(bytes,c,d.workbookKey(),d.cutoff());String data=json.writeValueAsString(preview);
        if(!repo.membershipsAgree(a,data))throw new IllegalArgumentException("migration.membership");
        repo.stage(a,id,revision,data);
    }
    @Transactional(timeout=60)
    public UUID confirm(AppUserPrincipal a,UUID id,int revision,boolean approval) {
        authorize(a,false);
        var d=scoped(a,id,true);
        if(!d.maker().equals(a.getMemberId()))throw new AccessDeniedException("Draft owner required");
        if(d.revision()!=revision || d.data()==null)throw new IllegalArgumentException("migration.changed");
        if(d.state().equals("POSTED")||d.state().equals("FROZEN"))return id;
        if(!d.state().equals("DRAFT")||openings.approvalRequired(a)!=approval)throw new IllegalArgumentException("migration.changed");
        var p=decode(d);var c=catalog(a,d.cutoff());unchanged(d,c);publicationClaims(a,p);
        if(!repo.membershipsAgree(a,d.data()))throw new IllegalArgumentException("migration.membership");
        repo.freeze(a,id,revision,approval);
        var f=new Form();f.setRequestKey(id);f.setDate(d.cutoff());f.setRows(p.openings());f.setApprovalRequired(approval);
        return openings.submit(a,f);
    }
    private Stored owned(AppUserPrincipal a,UUID id){var d=scoped(a,id,false);if(!d.maker().equals(a.getMemberId()))throw new AccessDeniedException("Draft owner required");return d;}
    private Stored scoped(AppUserPrincipal a,UUID id,boolean lock){return repo.find(a,id,lock).orElseThrow(()->new AccessDeniedException("Migration outside branch"));}
    private Catalog catalog(AppUserPrincipal a,LocalDate cutoff){return repo.catalog(a,cutoff,ledger.portfolioOfficer(a));}
    private Preview decode(Stored d){return d.data()==null?null:json.readValue(d.data(),Preview.class);}
    static void checkVisible(AppUserPrincipal a,Preview p,Catalog catalog){
        var parties=new HashSet<UUID>();catalog.clients().forEach(c->parties.add(c.id()));catalog.groups().forEach(g->parties.add(g.id()));
        if(p.loans().stream().anyMatch(l->l.client()!=null&&!parties.contains(l.client())||l.group()!=null&&!parties.contains(l.group()))
            ||p.vouchers().stream().anyMatch(v->v.party()!=null&&!parties.contains(v.party())))throw new AccessDeniedException("Migration records outside portfolio");
    }
    private void unchanged(Stored d,Catalog c){if(!hash(c).equals(d.hash()))throw new IllegalArgumentException("migration.catalogChanged");}
    private String hash(Catalog c){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(c)));}
        catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
}
