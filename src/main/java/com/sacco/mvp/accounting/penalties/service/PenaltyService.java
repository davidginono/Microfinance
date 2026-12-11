package com.sacco.mvp.accounting.penalties.service;

import com.sacco.mvp.accounting.charges.service.LoanChargeService;
import com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.GroupStep;
import com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.StageAction;
import com.sacco.mvp.accounting.loans.service.LoanGroupApprovalService;
import com.sacco.mvp.accounting.penalties.dto.Penalties.*;
import com.sacco.mvp.accounting.penalties.repository.*;
import com.sacco.mvp.accounting.service.GeneralLedgerService;
import com.sacco.mvp.domain.AuditEventStatus;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.security.MissingPermissionException;
import com.sacco.mvp.service.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.LocalDate;
import java.util.*;
import static com.sacco.mvp.accounting.penalties.dto.Penalties.require;
import static com.sacco.mvp.domain.UserClaim.*;

@Service
@RequiredArgsConstructor
public class PenaltyService {
    private final PenaltyRepository records;
    private final PenaltyPolicyRepository policies;
    private final LoanChargeService charges;
    private final GeneralLedgerService access;
    private final ApplicationClock clock;
    private final AuditService audit;

    public enum Action { POST, STOP, RESUME, VERIFY, REJECT, REVERSE }
    public record Detail(Loan loan,Proposal preview,Request request,Page<Event> history,String fingerprint,boolean reviewer,boolean reversible) {}

    @Transactional(readOnly=true)
    public Page<Row> list(AppUserPrincipal actor,Tab tab,String search,int page) {
        access.requireActor(actor,"LOAN_PENALTIES_VIEW");
        require(page>=0 && page<=10000 && search.length()<=100,"input");
        return records.list(actor,tab,search.strip(),page,clock.today(),access.portfolioOfficer(actor));
    }
    @Transactional(readOnly=true)
    public Detail detail(AppUserPrincipal actor,UUID id,UUID selected,int page) {
        access.requireActor(actor,"LOAN_PENALTIES_VIEW");
        require(page>=0 && page<=10000,"input");
        access.requirePortfolioLoan(actor,id);
        Loan loan=records.loan(actor,id,false);
        UUID current=selected==null?loan.pending():selected;
        Request request=current==null?null:records.request(id,current);
        var preview=request!=null?request.proposal():preview(loan,clock.today());
        boolean reviewer=request!=null && current.equals(loan.pending()) && eligible(actor,request);
        boolean reversible=request!=null && request.journal()!=null && !request.reversed() && !request.maker().equals(actor.getMemberId())
            && !records.collected(request.journal()) && !records.decided(request.id(),actor.getMemberId());
        return new Detail(loan,preview,request,records.history(id,page),hash(preview),reviewer,reversible);
    }

    private Proposal preview(Loan loan,LocalDate through) {
        if(!loan.active() || loan.stopped()!=null)return new Proposal(through,loan.sequence(),loan.charges(),loan.events(),List.of());
        var schedule=records.schedule(loan.id(),through);
        var changes=records.changes(loan.id(),through);
        var charged=records.charged(loan.id());
        require(!schedule.isEmpty() && schedule.size()<=600 && changes.size()<=20000 && charged.size()<=20000,"history");
        return PenaltyCalculator.calculate(loan,schedule,changes,charged,through);
    }

    private String reviewClaim(Operation op) {
        return op==Operation.POST?"LOAN_PENALTIES_VERIFY":"LOAN_PENALTIES_RESUME_VERIFY";
    }
    private boolean eligible(AppUserPrincipal actor,Request request) {
        return !request.maker().equals(actor.getMemberId()) && request.current()!=null &&
            !records.candidates(actor,request.loan(),request.maker(),request.id(),List.of(request.current()),
                reviewClaim(request.operation()),actor.getMemberId()).isEmpty();
    }
    private void staffed(AppUserPrincipal actor,UUID loan,Operation op,List<Step> steps) {
        var staff=records.candidates(actor,loan,actor.getMemberId(),null,steps,reviewClaim(op),null);
        var plan=steps.stream().map(s->new GroupStep(s.group(),s.count(),StageAction.VERIFICATION)).toList();
        var staffing=LoanGroupApprovalService.staffing(plan,Map.of(StageAction.VERIFICATION,staff));
        require(staffing.available()==staffing.needed(),"staff");
    }

    @Transactional
    public void act(AppUserPrincipal actor,UUID id,UUID selected,Action action,Command c) {
        access.requireActor(actor,"LOAN_PENALTIES_VIEW");
        access.requirePortfolioLoan(actor,id);
        Loan loan=records.loan(actor,id,true);
        boolean decision=action==Action.VERIFY || action==Action.REJECT;
        require((decision || action==Action.REVERSE)==(selected!=null) && c.getKey()!=null,"input");
        Request request=selected==null?null:records.request(id,selected);
        String claim=decision?reviewClaim(request.operation()):"LOAN_PENALTIES_"+(action==Action.POST?"CREATE":action.name());
        access.requireActor(actor,claim);
        require(valid(c.getReason()) && valid(c.getEvidence()) && (action==Action.VERIFY ||
            c.getReason()!=null && !c.getReason().isBlank()),"reason");
        String hash=hash(Arrays.asList(id,selected,action,c.isChecked(),hash(Objects.toString(c.getReason(),"")),
            hash(Objects.toString(c.getEvidence(),"")),c.getFingerprint()));
        if(records.retry(actor,id,c.getKey(),hash))return;
        var now=clock.now();
        var today=now.toLocalDate();
        require(loan.active(),"loan");
        UUID journal=null;
        String kind=action.name();
        if(action==Action.STOP) {
            require(loan.stopped()==null,"stale");
            if(loan.pending()!=null)records.event(actor,id,loan.pending(),"CANCELLED",new Command(),hash,null,now);
        } else if(action==Action.POST || action==Action.RESUME) {
            require(loan.pending()==null && (action==Action.RESUME)==(loan.stopped()!=null),"stale");
            var op=Operation.valueOf(kind);
            var proposal=preview(loan,today);
            require(hash(proposal).equals(c.getFingerprint()),"stale");
            if(op==Operation.POST) {
                require(c.isChecked(),"cause");
                require(proposal.total().signum()>0 && proposal.total().precision()<=18,"amount");
            }
            var settings=policies.settings(actor,loan.product(),true);
            require(settings.workflow()!=null,"steps");
            staffed(actor,id,op,settings.workflow().forOperation(op));
            records.submit(actor,id,op,settings.revision(),proposal,c,now);
            selected=c.getKey();
        } else if(action==Action.REVERSE) {
            require(request.journal()!=null && !request.reversed() && !request.maker().equals(actor.getMemberId())
                && !records.decided(selected,actor.getMemberId()),"independent");
            require(!records.collected(request.journal()),"dependent");
            kind="REVERSED";
            journal=UUID.randomUUID();
        } else {
            require(selected.equals(loan.pending()) && eligible(actor,request),"independent");
            if(action==Action.VERIFY) {
                if(request.operation()==Operation.POST) {
                    require(c.isChecked(),"cause");
                    var fresh=preview(loan,request.proposal().through());
                    require(fresh.equals(request.proposal()),"stale");
                }
                if(request.last()) {
                    if(request.operation()==Operation.RESUME)kind="RESUMED";
                    else {
                        kind="POSTED";
                        journal=UUID.randomUUID();
                        records.periods(request);
                    }
                }
            }
        }
        records.event(actor,id,selected,kind,c,hash,journal,now);
        if(journal!=null)charges.postPenalty(actor,id,c.getKey(),hash,journal,request.journal(),request.proposal().total(),
            request.id().toString(),action==Action.REVERSE?c.getReason():request.reason(),now,today);
        audit.logEvent("ACCOUNTING_LOAN_CHARGES",id,"PENALTY_"+kind,actor.getMemberId(),AuditEventStatus.SUCCESS,
            "Loan penalty","LOAN",id.toString(),actor.getSaccoId(),actor.getStationId(),Map.of("command",c.getKey().toString()));
    }
    @Transactional(readOnly = true)
    public void reportParameters(AppUserPrincipal actor, Filter filter) {
        authorizeReport(actor, false);
        defaultReportPeriod(filter, clock.today());
    }

    private void authorizeReport(AppUserPrincipal actor, boolean export) {
        var claims = access.actorClaims(actor);
        if (export) {
            MissingPermissionException.requireAll(claims::contains, FINANCIAL_REPORTS_VIEW, LOAN_REPORTS_VIEW, FINANCIAL_REPORTS_EXPORT);
        } else {
            MissingPermissionException.requireAll(claims::contains, FINANCIAL_REPORTS_VIEW, LOAN_REPORTS_VIEW);
        }
    }

    private static void defaultReportPeriod(Filter filter, LocalDate today) {
        if (filter.getThrough() == null) filter.setThrough(today);
        if (filter.getFrom() == null) filter.setFrom(filter.getThrough().withDayOfMonth(1));
    }

    @Transactional
    public Report report(AppUserPrincipal actor,Filter f,String format) {
        boolean export=format!=null;
        authorizeReport(actor, export);
        var now=clock.now();
        defaultReportPeriod(f, now.toLocalDate());
        if(f.getCutoff()==null)f.setCutoff(now);
        require(!f.getCutoff().isAfter(now) && !f.getThrough().isAfter(f.getCutoff().atZoneSameInstant(now.getOffset()).toLocalDate())
            && !f.getFrom().isAfter(f.getThrough()) && !f.getThrough().isAfter(f.getFrom().plusDays(365))
            && f.getPage()>=0 && f.getPage()<=10000 && f.getState()!=null && f.getClient().length()<=100
            && f.getProduct().length()<=100 && f.getStaff().length()<=100,"filter");
        var result=records.report(actor,f,export,access.portfolioOfficer(actor));
        if(export)audit.logEvent("ACCOUNTING_LOAN_CHARGES",actor.getMemberId(),"PENALTY_STOPPAGE_EXPORT",actor.getMemberId(),
            AuditEventStatus.SUCCESS,"Penalty stoppage report","REPORT",format,actor.getSaccoId(),actor.getStationId(),
            Map.of("from",f.getFrom(),"through",f.getThrough(),"cutoff",f.getCutoff(),"rows",result.rows().size()));
        return result;
    }

    private static boolean valid(String s) {
        return s==null || s.length()<=500 && s.chars().noneMatch(Character::isISOControl);
    }
    private static String hash(Object value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toString().getBytes(StandardCharsets.UTF_8)));
        } catch(NoSuchAlgorithmException ex) {throw new IllegalStateException(ex);}
    }
}
