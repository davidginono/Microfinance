package com.sacco.mvp.accounting.year.service;

import com.sacco.mvp.accounting.service.GeneralLedgerService;
import com.sacco.mvp.accounting.year.dto.FinancialYearModels.*;
import com.sacco.mvp.accounting.year.repository.FinancialYearRepository;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.ApplicationClock;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;

@Service
@RequiredArgsConstructor
public class FinancialYearService {
    private final FinancialYearRepository books;
    private final GeneralLedgerService access;
    private final ApplicationClock clock;
    private final ObjectMapper json;

    @Transactional(readOnly=true)
    public List<Year> years(AppUserPrincipal actor,int page) {
        viewAccess(actor);
        return books.years(actor.getSaccoId(),page(page));
    }

    @Transactional(readOnly=true)
    public Policy policy(AppUserPrincipal actor) {
        viewAccess(actor);
        return books.policy(actor.getSaccoId());
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Details details(AppUserPrincipal actor,int year,int page) {
        viewAccess(actor);
        String institution=actor.getSaccoId();
        var current=requiredYear(institution,year);
        var policy=books.policy(institution);
        boolean closed=current.state().equals("CLOSED");
        var branches=closed?readSnapshot(institution,year,current.reviewId()).branches()
            :books.branches(institution,year,policy.earningsAccount());
        var history=books.history(institution,year,page(page));
        return new Details(current,policy,branches.stream().limit(500).toList(),history.stream().limit(25).toList(),
            history.size()>25,ready(branches),closed&&!books.closedAfter(institution,year));
    }

    @Transactional(readOnly=true)
    public Snapshot reviewed(AppUserPrincipal actor,int year,UUID id) {
        viewAccess(actor);
        requiredYear(actor.getSaccoId(),year);
        return readSnapshot(actor.getSaccoId(),year,id);
    }

    @Transactional(readOnly=true)
    public byte[] document(AppUserPrincipal actor,int year,UUID id) {
        viewAccess(actor);
        var data=books.document(actor.getSaccoId(),year,id);
        if (data==null) throw new AccessDeniedException("Evidence unavailable");
        return data;
    }

    @Transactional
    public void change(AppUserPrincipal actor,int year,Command input) {
        viewAccess(actor);
        access.requireActor(actor,switch(input.action()) {
            case OPEN,PREPARE -> "FINANCIAL_YEARS_PREPARE";
            case CLOSE -> "FINANCIAL_YEARS_CLOSE";
            case REOPEN -> "FINANCIAL_YEARS_REOPEN";
        });
        var command=new Command(input.key(),input.expected(),input.action(),text(input.reason()),input.earningsAccount());
        String institution=actor.getSaccoId();
        books.lockManagement(institution);
        var policy=books.policy(institution);
        if (policy==null) books.lockPolicy(institution);
        books.lock(institution,year);
        var existing=books.event(institution,year,command.key());
        if (existing!=null) {
            if (!existing.actorId().equals(actor.getMemberId()) || !existing.action().equals(command.action().name())
                || !existing.reason().equals(command.reason())) throw invalid("changed");
            return;
        }
        var current=books.year(institution,year);
        if (command.action()==Action.OPEN) {
            if (year<1900 || year>clock.today().getYear()+1 || current!=null) throw invalid("changed");
            if (policy==null) {
                if (command.earningsAccount()!=null && !books.equityAccount(institution,command.earningsAccount())) throw invalid("equity");
                books.initialize(institution,year,command.reason(),command.earningsAccount(),actor.getMemberId());
            } else if (year<=policy.firstYear() || books.year(institution,year-1)==null) throw invalid("sequence");
            books.open(institution,year);
            books.log(institution,year,command,actor.getMemberId(),null,null,null);
            return;
        }
        if (current==null || !Objects.equals(current.revision(),command.expected())) throw invalid("changed");
        if (command.action()==Action.REOPEN) {
            if (!current.state().equals("CLOSED") || books.closedAfter(institution,year)) throw invalid("sequence");
            books.log(institution,year,command,actor.getMemberId(),current.reviewId(),null,null);
            books.transition(institution,year,"OPEN",null);
            return;
        }
        if (current.state().equals("CLOSED") || !clock.today().isAfter(java.time.LocalDate.of(year,12,31))) throw invalid("changed");
        if (year>policy.firstYear() && !"CLOSED".equals(requiredYear(institution,year-1).state())) throw invalid("sequence");
        if (command.action()==Action.CLOSE && !current.state().equals("IN_REVIEW")) throw invalid("changed");
        var snapshot=snapshot(institution,year,policy);
        String payload=json.writeValueAsString(snapshot), hash=hash(payload);
        if (command.action()==Action.PREPARE) {
            books.log(institution,year,command,actor.getMemberId(),current.reviewId(),payload,hash);
            books.transition(institution,year,"IN_REVIEW",command.key());
            return;
        }
        var review=books.event(institution,year,current.reviewId());
        if (actor.getMemberId().equals(review.actorId())) throw invalid("independent");
        if (!hash.equals(review.fingerprint())) throw invalid("stale");
        books.log(institution,year,command,actor.getMemberId(),review.id(),null,null);
        books.transition(institution,year,"CLOSED",review.id());
    }

    @Transactional
    public void evidence(AppUserPrincipal actor,int year,Evidence e) {
        viewAccess(actor);
        access.requireActor(actor,"FINANCIAL_YEARS_PREPARE");
        var value=new Evidence(e.key(),e.expected(),e.branch(),money(e.cash()),money(e.bank()),money(e.mobile()),
            money(e.principal()),text(e.reference()),e.document(),e.adjustment(),e.earnings());
        if (e.document()!=null && (e.document().length<5 || e.document().length>5242880 ||
            !new String(e.document(),0,5,UTF_8).equals("%PDF-"))) throw invalid("document");
        String institution=actor.getSaccoId();
        books.lock(institution,year);
        if (books.evidenceExists(institution,year,value,actor.getMemberId())) return;
        var current=requiredYear(institution,year);
        var policy=books.policy(institution);
        if (current.revision()!=e.expected() || current.state().equals("CLOSED")) throw invalid("changed");
        if (books.branches(institution,year,policy.earningsAccount()).stream().noneMatch(b->b.id().equals(e.branch())))
            throw new AccessDeniedException("Branch outside financial-year scope");
        if ((e.adjustment()!=null && !books.postedJournal(institution,e.branch(),year,e.adjustment()))
            || (e.earnings()!=null && !books.postedJournal(institution,e.branch(),year,e.earnings()))) throw invalid("journal");
        books.evidence(institution,year,value,actor.getMemberId());
    }

    private Snapshot snapshot(String institution,int year,Policy policy) {
        var branches=books.branches(institution,year,policy.earningsAccount());
        var trial=books.trial(institution,year);
        if (!ready(branches) || trial.size()>25000 || trial.stream().map(TrialLine::end).reduce(BigDecimal.ZERO,BigDecimal::add).signum()!=0)
            throw invalid("blocked");
        if (branches.stream().anyMatch(b->(b.adjustment()!=null && !books.postedJournal(institution,b.id(),year,b.adjustment()))
            || (b.earnings()!=null && !books.postedJournal(institution,b.id(),year,b.earnings())))) throw invalid("journal");
        return new Snapshot(trial,branches,books.ledgerVersion(institution,year),policy.reference());
    }

    private Snapshot readSnapshot(String institution,int year,UUID id) {
        var event=books.event(institution,year,id);
        if (event==null || event.snapshot()==null) throw new AccessDeniedException("Financial-year review unavailable");
        return json.readValue(event.snapshot(),Snapshot.class);
    }

    private Year requiredYear(String institution,int year) {
        var current=books.year(institution,year);
        if (current==null) throw new AccessDeniedException("Financial year unavailable");
        return current;
    }

    private void viewAccess(AppUserPrincipal actor) {
        access.requireActor(actor,"FINANCIAL_YEARS_VIEW");
    }

    private static boolean ready(List<Branch> branches) {
        return !branches.isEmpty() && branches.size()<=500 && branches.stream().allMatch(Branch::ready);
    }

    private static int page(int page) {
        if (page<0 || page>10000) throw invalid("changed");
        return page;
    }

    private static String text(String text) {
        if (text==null || text.isBlank() || text.strip().length()>500) throw invalid("reason");
        return text.strip();
    }

    private static BigDecimal money(BigDecimal value) {
        if (value==null || value.scale()>2 || value.abs().compareTo(new BigDecimal("10000000000000000"))>=0)
            throw invalid("amount");
        return value;
    }

    private static String hash(String payload) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload.getBytes(UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static IllegalArgumentException invalid(String key) {
        return new IllegalArgumentException("financialYear.error."+key);
    }
}
