package com.sacco.mvp.accounting.year.service;

import com.sacco.mvp.accounting.approval.service.VoucherApprovalGate;
import com.sacco.mvp.accounting.approval.service.VoucherWorkflowService;
import com.sacco.mvp.accounting.dto.VoucherDtos.EntryForm;
import com.sacco.mvp.accounting.dto.VoucherDtos.Form;
import com.sacco.mvp.accounting.dto.VoucherDtos.RowForm;
import com.sacco.mvp.accounting.dto.VoucherDtos.Type;
import com.sacco.mvp.accounting.service.GeneralLedgerService;
import com.sacco.mvp.accounting.service.VoucherService;
import com.sacco.mvp.accounting.statements.dto.StatementSetupModels.Category;
import com.sacco.mvp.accounting.statements.service.StatementService;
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
import java.time.LocalDate;
import java.util.ArrayList;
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
    private final VoucherService vouchers;
    private final VoucherApprovalGate gate;
    private final VoucherWorkflowService workflows;
    private final StatementService statements;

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
        var reviewed=current.reviewId()==null?null:readSnapshot(institution,year,current.reviewId());
        var branches=closed?reviewed.branches()
            :books.branches(institution,year,current.earningsAccount());
        var history=books.history(institution,year,page(page));
        boolean assigned=current.state().equals("IN_REVIEW") && access.reviewerAllowed(actor,"YEAR_CLOSE",current.reviewId());
        boolean independent=assigned && !books.event(institution,year,current.reviewId()).actorId().equals(actor.getMemberId());
        return new Details(current,policy,branches.stream().limit(500).toList(),history.stream().limit(25).toList(),
            history.size()>25,ready(branches),closed&&!books.closedAfter(institution,year),clock.today().isAfter(LocalDate.of(year,12,31)),
            reviewed==null?null:reviewed.statementId(),assigned,independent);
    }

    @Transactional(readOnly=true)
    public Snapshot reviewed(AppUserPrincipal actor,int year,UUID id) {
        viewAccess(actor);
        requiredYear(actor.getSaccoId(),year);
        return readSnapshot(actor.getSaccoId(),year,id);
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Snapshot carried(AppUserPrincipal actor,int year) {
        viewAccess(actor);
        var current=requiredYear(actor.getSaccoId(),year);
        if (!current.state().equals("CLOSED")) throw new AccessDeniedException("Closed year required");
        return readSnapshot(actor.getSaccoId(),year,current.reviewId());
    }

    @Transactional(readOnly=true)
    public byte[] document(AppUserPrincipal actor,int year,UUID id) {
        viewAccess(actor);
        var data=books.document(actor.getSaccoId(),year,id);
        if (data==null) throw new AccessDeniedException("Evidence unavailable");
        return data;
    }

    @Transactional
    public void updateBookSettings(AppUserPrincipal actor,int year,UUID key,int expected,String reason,UUID earnings,boolean bankPdf) {
        viewAccess(actor);
        var current=requiredYear(actor.getSaccoId(),year);
        change(actor,year,new Command(key,expected,Action.CONFIGURE,reason,earnings,current.reviewRequired(),bankPdf));
    }

    @Transactional
    public void change(AppUserPrincipal actor,int year,Command input) {
        viewAccess(actor);
        access.requireActor(actor,switch(input.action()) {
            case OPEN,PREPARE -> "FINANCIAL_YEARS_PREPARE";
            case CONFIGURE -> "FINANCIAL_YEARS_CONFIGURE";
            case RETURN,CLOSE -> "FINANCIAL_YEARS_CLOSE";
            case REOPEN -> "FINANCIAL_YEARS_REOPEN";
        });
        var command=new Command(input.key(),input.expected(),input.action(),text(input.reason()),input.earningsAccount(),input.reviewRequired(),input.bankPdfRequired());
        String institution=actor.getSaccoId();
        books.lockManagement(institution);
        var policy=books.policy(institution);
        if (policy==null) books.lockPolicy(institution);
        books.lock(institution,year);
        var existing=books.event(institution,year,command.key());
        if (existing!=null) {
            if (!existing.actorId().equals(actor.getMemberId()) || !existing.action().equals(command.action().name())
                || !existing.reason().equals(command.reason())
                || (command.action()==Action.CONFIGURE && !books.settingsMatch(institution,year,command))) throw invalid("changed");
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
            books.inheritReviewer(institution,year,actor.getMemberId());
            books.log(institution,year,command,actor.getMemberId(),null,null,null);
            return;
        }
        if (current==null || !Objects.equals(current.revision(),command.expected())) throw invalid("changed");
        if (command.action()==Action.CONFIGURE) {
            if (!current.state().equals("OPEN") || command.reviewRequired()==null)
                throw invalid("changed");
            if (command.earningsAccount()!=null && !books.equityAccount(institution,command.earningsAccount())) throw invalid("equity");
            books.configure(institution,year,command.earningsAccount(),command.reviewRequired(),command.bankPdfRequired());
            books.log(institution,year,command,actor.getMemberId(),null,null,null);
            return;
        }
        if (command.action()==Action.REOPEN) {
            if (!current.state().equals("CLOSED") || books.closedAfter(institution,year)) throw invalid("sequence");
            books.log(institution,year,command,actor.getMemberId(),current.reviewId(),null,null);
            books.transition(institution,year,"OPEN",null);
            return;
        }
        if (current.state().equals("CLOSED") || !clock.today().isAfter(java.time.LocalDate.of(year,12,31))) throw invalid("changed");
        if (year>policy.firstYear() && !"CLOSED".equals(requiredYear(institution,year-1).state())) throw invalid("sequence");
        boolean direct=!current.reviewRequired();
        if (command.action()==Action.RETURN) {
            if (!current.state().equals("IN_REVIEW")) throw invalid("changed");
            access.requireReviewer(actor,"YEAR_CLOSE",current.reviewId());
            books.log(institution,year,command,actor.getMemberId(),current.reviewId(),null,null);
            books.transition(institution,year,"OPEN",null);
            return;
        }
        boolean approval=command.action()==Action.CLOSE && !direct;
        if ((approval && !current.state().equals("IN_REVIEW")) || (direct && command.action()==Action.PREPARE)) throw invalid("changed");
        var branches=books.branches(institution,year,current.earningsAccount());
        var trial=books.trial(institution,year);
        if (!ready(branches) || trial.size()>25000 || trial.stream().map(TrialLine::end).reduce(BigDecimal.ZERO,BigDecimal::add).signum()!=0)
            throw invalid("blocked");
        Event review=approval?books.event(institution,year,current.reviewId()):null;
        if (approval && actor.getMemberId().equals(review.actorId())) throw invalid("independent");
        if(approval) access.requireReviewer(actor,"YEAR_CLOSE",current.reviewId());
        if(command.action()==Action.PREPARE) access.pinReviewer(actor,"YEAR_CLOSE",null,String.valueOf(year),command.key());
        UUID statement;
        if (approval) {
            statement=readSnapshot(institution,year,review.id()).statementId();
            if (statement==null) throw invalid("stale");
        } else {
            statement=statements.captureYearEnd(actor,year,command.key());
        }
        var snapshot=new Snapshot(trial,branches,books.ledgerVersion(institution,year),policy.reference(),statement);
        String payload=json.writeValueAsString(snapshot),fingerprint=hash(payload);
        if (approval && !fingerprint.equals(review.fingerprint())) throw invalid("stale");
        books.log(institution,year,command,actor.getMemberId(),current.reviewId(),approval?null:payload,approval?null:fingerprint);
        books.transition(institution,year,command.action()==Action.PREPARE?"IN_REVIEW":"CLOSED",approval?review.id():command.key());
    }

    @Transactional
    public void evidence(AppUserPrincipal actor,int year,Evidence e) {
        viewAccess(actor);
        access.requireActor(actor,"FINANCIAL_YEARS_PREPARE");
        if (!actor.getStationId().equals(e.branch())) throw new AccessDeniedException("Branch outside posting scope");
        if (!e.confirmed()) throw invalid("confirm");
        var value=new Evidence(e.key(),e.expected(),e.branch(),e.bankPostings(),true,text(e.reference()),e.document());
        if (e.document()!=null && (e.document().length<5 || e.document().length>5242880 ||
            !new String(e.document(),0,5,UTF_8).equals("%PDF-"))) throw invalid("document");
        String institution=actor.getSaccoId();
        books.lock(institution,year);
        if (books.evidenceExists(institution,year,value,actor.getMemberId())) return;
        var current=editable(institution,year,e.expected());
        if (current.bankPdfRequired() && e.document()==null) throw invalid("paperRequired");
        var branch=books.branches(institution,year,current.earningsAccount()).stream().filter(b->b.id().equals(e.branch())).findFirst()
            .orElseThrow(()->new AccessDeniedException("Branch outside year scope"));
        if (branch.bankPostings()!=e.bankPostings()) throw invalid("bankChanged");
        books.evidence(institution,year,value,branch,actor.getMemberId());
    }

    @Transactional(readOnly=true)
    public List<Account> equityAccounts(AppUserPrincipal actor) {
        viewAccess(actor);
        var choices=books.equityAccounts(actor.getSaccoId());
        if (choices.size()>2000) throw invalid("limit");
        return choices;
    }

    private Year editable(String institution,int year,int expected) {
        var current=requiredYear(institution,year);
        if (current.revision()!=expected || current.state().equals("CLOSED") || !clock.today().isAfter(LocalDate.of(year,12,31)))
            throw invalid("changed");
        return current;
    }

    @Transactional(readOnly=true)
    public TransferPlan plan(AppUserPrincipal actor,int year) {
        viewAccess(actor);
        var current=requiredYear(actor.getSaccoId(),year);
        var lines=books.closingLines(actor.getSaccoId(),actor.getStationId(),year);
        var profit=lines.stream().map(ClosingLine::amount).reduce(BigDecimal.ZERO,BigDecimal::add);
        return new TransferPlan(lines,profit,hash(json.writeValueAsString(java.util.Arrays.asList(actor.getSaccoId(),
            actor.getStationId(),year,current.earningsAccount(),lines))));
    }

    @Transactional
    public void transfer(AppUserPrincipal actor,int year,int revision,UUID key,String fingerprint) {
        viewAccess(actor);
        access.requireActor(actor,"FINANCIAL_YEARS_PREPARE");
        String institution=actor.getSaccoId(),branch=actor.getStationId();
        books.lock(institution,year);
        if (books.transferExists(institution,branch,year,key,actor.getMemberId(),fingerprint)) return;
        var current=editable(institution,year,revision);
        var plan=plan(actor,year);
        if (!plan.fingerprint().equals(fingerprint) || plan.lines().isEmpty()) throw invalid("transferStale");
        var equity=current.earningsAccount();
        if (equity==null || !books.equityAccount(institution,equity)) throw invalid("equity");
        if (books.hasPendingPlan(institution,branch,year,fingerprint)) throw invalid("pendingTransfer");
        var form=closingVoucher(year,key,equity,plan);
        books.registerTransfer(institution,branch,year,key,equity,actor.getMemberId(),fingerprint,
            gate.formHash(Type.JOURNAL,gate.canonical(form,key)));
        if (gate.required(actor,Type.JOURNAL)) workflows.captureForApproval(actor,Type.JOURNAL,form);
        else vouchers.post(actor,Type.JOURNAL,form);
    }

    private static Form closingVoucher(int year,UUID key,UUID equity,TransferPlan plan) {
        var form=new Form();
        form.setRequestKey(key);
        form.setEffectiveDate(LocalDate.of(year,12,31));
        form.setReference("FY-"+year);
        form.setDescription("FY "+year);
        form.setEquity(true);
        form.setEquityMovement(Category.EARNINGS_TRANSFER);
        form.setEquityReason(form.getDescription());
        var rows=new ArrayList<RowForm>();
        // Group large charts within the existing voucher line limit. Even a break-even year clears each nominal account.
        if (plan.lines().size()<50 && plan.profit().signum()!=0) {
            rows.add(closingRow(plan.lines(),equity,form.getDescription()));
        } else {
            for (int sign:List.of(1,-1)) {
                var side=plan.lines().stream().filter(l->l.amount().signum()==sign).toList();
                for (int i=0;i<side.size();i+=49)
                    rows.add(closingRow(side.subList(i,Math.min(i+49,side.size())),equity,form.getDescription()));
            }
        }
        if (rows.stream().mapToInt(r->r.getEntries().size()).sum()>500) throw invalid("limit");
        form.setRows(rows);
        return form;
    }

    private static RowForm closingRow(List<ClosingLine> lines,UUID equity,String description) {
        var entries=new ArrayList<EntryForm>();
        BigDecimal net=BigDecimal.ZERO;
        for (var line:lines) {
            entries.add(entry(line.account(),line.amount()));
            net=net.add(line.amount());
        }
        entries.add(entry(equity,net.negate()));
        var row=new RowForm();
        row.setDescription(description);
        row.setEntries(entries);
        row.setAmount(entries.stream().filter(e->e.getSide().equals("DEBIT")).map(EntryForm::getAmount).reduce(BigDecimal.ZERO,BigDecimal::add));
        return row;
    }

    private static EntryForm entry(UUID id,BigDecimal debit) {
        var entry=new EntryForm();
        entry.setAccountId(id);
        entry.setSide(debit.signum()>0?"DEBIT":"CREDIT");
        entry.setAmount(debit.abs());
        return entry;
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
