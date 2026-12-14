package com.sacco.mvp.accounting.service;

import com.sacco.mvp.accounting.dto.OpeningBalanceDtos.*;
import com.sacco.mvp.accounting.repository.OpeningBalanceRepository;
import com.sacco.mvp.accounting.repository.VoucherRepository;
import com.sacco.mvp.domain.AuditEventStatus;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.ApplicationClock;
import com.sacco.mvp.service.AuditService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

import static com.sacco.mvp.accounting.dto.OpeningBalanceDtos.MAX_ROWS;

@Service
@RequiredArgsConstructor
public class OpeningBalanceService {
    private final OpeningBalanceRepository openings;
    private final VoucherRepository vouchers;
    private final GeneralLedgerService ledger;
    private final AuditService audit;
    private final ApplicationClock clock;
    private final ObjectMapper json;

    @Transactional(readOnly=true)
    public List<Proposal> proposals(AppUserPrincipal actor,int page) {
        authorize(actor,"VIEW");
        require(page>=0 && page<=10000,"input");
        return openings.list(actor,page*25);
    }

    @Transactional(readOnly=true)
    public Optional<Baseline> baseline(AppUserPrincipal actor) {
        authorize(actor,"VIEW");
        return openings.baseline(actor);
    }

    @Transactional(readOnly=true)
    public Proposal proposal(AppUserPrincipal actor,UUID id) {
        authorize(actor,"VIEW");
        return scoped(actor,id);
    }

    @Transactional(readOnly=true)
    public List<Entry> entries(AppUserPrincipal actor,UUID id) {
        proposal(actor,id);
        return openings.entries(actor,id);
    }

    @Transactional(readOnly=true)
    public Optional<byte[]> evidence(AppUserPrincipal actor,UUID id) {
        if(!proposal(actor,id).hasEvidence())return Optional.empty();
        var file=openings.evidence(actor,id);
        if(!checksum(file.bytes()).equals(file.checksum()))throw new IllegalStateException("Opening evidence integrity check failed");
        return Optional.of(file.bytes());
    }

    @Transactional(readOnly=true)
    public List<AccountChoice> accounts(AppUserPrincipal actor,String search,int page) {
        authorize(actor,"CREATE");
        require(search.length()<=100 && search.chars().noneMatch(Character::isISOControl)
            && page>=0 && page<=10000,"input");
        return openings.accounts(actor.getSaccoId(),search.strip(),page*25);
    }

    @Transactional(readOnly=true)
    public com.sacco.mvp.accounting.workflows.dto.WorkflowSettings.Rule assignedReviewer(AppUserPrincipal actor,UUID request) {
        proposal(actor,request);
        return openings.assignedReviewer(actor,request);
    }

    public boolean canReview(AppUserPrincipal actor,Proposal request) {
        return !actor.getMemberId().equals(request.maker()) && ledger.reviewerAllowed(actor,"OPENING",request.id());
    }

    public void authorize(AppUserPrincipal actor,String action) {
        ledger.requireActor(actor,"ACCOUNTING_OPENING_BALANCES_VIEW");
        if(!"VIEW".equals(action))ledger.requireActor(actor,"ACCOUNTING_OPENING_BALANCES_"+action);
    }

    @Transactional(readOnly=true)
    public boolean approvalRequired(AppUserPrincipal actor) {
        authorize(actor,"VIEW");
        return openings.approvalRequired(actor);
    }

    @Transactional(timeout=10)
    public void configureApproval(AppUserPrincipal actor,boolean required) {
        authorize(actor,"CONFIGURE");
        UUID branch=openings.lockBranch(actor);
        if(openings.approvalRequired(actor)==required)return;
        openings.configure(actor,required);
        audit.logEvent("ACCOUNTING",branch,"OPENING_BALANCE_APPROVAL_CONFIGURED",actor.getMemberId(),
            AuditEventStatus.SUCCESS,"Opening balance approval changed","BRANCH",branch.toString(),
            actor.getSaccoId(),actor.getStationId(),Map.of("approvalRequired",required));
    }

    @Transactional(timeout=25)
    public UUID submit(AppUserPrincipal actor,Form form) {
        authorize(actor,"CREATE");
        require(form.getRequestKey()!=null && form.getDate()!=null && !form.getDate().isAfter(clock.today())
            && form.getApprovalRequired()!=null,"input");
        var description=form.getDescription()==null || form.getDescription().isBlank()
            ? null : text(form.getDescription(),160,"description");
        String correctionReason=!form.getApprovalRequired() && form.getReplaces()!=null
            ? text(form.getCorrectionReason(),500,"correctionReason") : null;
        var lines=validateLines(form.getRows());
        String amounts=json.writeValueAsString(lines);
        var fingerprint=new ArrayList<>(Arrays.asList(form.getDate(),description,form.getReplaces(),lines));
        if(correctionReason!=null)fingerprint.add(correctionReason);
        String hash=checksum(json.writeValueAsBytes(fingerprint));
        openings.lockBranch(actor);
        var prior=openings.find(actor,form.getRequestKey());
        if(prior.isPresent()){
            require(prior.get().maker().equals(actor.getMemberId()) && hash.equals(openings.fingerprint(actor,form.getRequestKey())),"changed");
            return prior.get().id();
        }
        boolean approvalRequired=openings.approvalRequired(actor);
        require(form.getApprovalRequired()==approvalRequired,"approvalChanged");
        require(!openings.pending(actor),"pending");
        var baseline=verifyBoundary(actor,form.getDate(),form.getReplaces());
        var now=clock.now();
        openings.submit(actor,form,description,hash,amounts,approvalRequired,now);
        require(openings.entries(actor,form.getRequestKey()).size()==lines.size(),"account");
        require(openings.controlsAgree(actor,form.getRequestKey(),form.getDate()),"controls");
        if(approvalRequired){
            ledger.pinReviewer(actor,"OPENING",actor.getStationId(),"",form.getRequestKey());
            log(actor,form.getRequestKey(),"SUBMITTED");
        }
        else postOpening(actor,scoped(actor,form.getRequestKey()),baseline,correctionReason,now);
        return form.getRequestKey();
    }

    @Transactional(timeout=25)
    public void review(AppUserPrincipal actor,UUID id,boolean approved,String reason) {
        authorize(actor,"APPROVE");
        if(openings.migration(actor,id)){
            var claims=ledger.actorClaims(actor);
            com.sacco.mvp.security.MissingPermissionException.requireAll(claims::contains,
                com.sacco.mvp.domain.UserClaim.BRANCH_MIGRATION_APPROVE,com.sacco.mvp.domain.UserClaim.LOAN_RECORDING_VIEW,
                com.sacco.mvp.domain.UserClaim.CLIENT_ONBOARDING_VIEW,com.sacco.mvp.domain.UserClaim.GROUP_LENDING_VIEW,
                com.sacco.mvp.domain.UserClaim.LOAN_PRODUCTS_VIEW,com.sacco.mvp.domain.UserClaim.ACCOUNTING_ACCOUNTS_VIEW);
            if(!openings.migrationPortfolio(actor,id,ledger.portfolioOfficer(actor)))throw new AccessDeniedException("Migration outside portfolio");
        }
        require(reason!=null && !reason.isBlank(),"reason");
        String note=text(reason,500,"reason");
        openings.lockBranch(actor);
        var request=scoped(actor,id);
        if(actor.getMemberId().equals(request.maker()))throw new AccessDeniedException("Independent opening reviewer required");
        var state=approved?"POSTED":"RETURNED";
        if(state.equals(request.state()) && actor.getMemberId().equals(request.reviewer()) && note.equals(request.reason()))return;
        require(request.approvalRequired() && "SUBMITTED".equals(request.state()),"changed");
        ledger.requireReviewer(actor,"OPENING",id);
        var now=clock.now();
        if(!approved){
            openings.decide(actor,id,state,note,null,null,now);
            log(actor,id,state);
            return;
        }
        var baseline=verifyBoundary(actor,request.date(),request.replaces());
        require(openings.controlsAgree(actor,id,request.date()),"controls");
        postOpening(actor,request,baseline,note,now);
    }

    private void postOpening(AppUserPrincipal actor,Proposal request,Baseline baseline,String note,
                             java.time.OffsetDateTime now) {
        UUID period;
        try{period=vouchers.period(actor.getSaccoId(),request.date(),actor.getMemberId(),now);}
        catch(com.sacco.mvp.accounting.dto.VoucherDtos.Invalid failure){throw new IllegalArgumentException("openings.error.period",failure);}
        UUID journal=UUID.randomUUID();
        UUID reversal=baseline==null?null:UUID.randomUUID();
        if(reversal!=null)openings.journal(actor,request,reversal,period,baseline.journal(),note,now);
        openings.journal(actor,request,journal,period,null,note,now);
        if(request.approvalRequired()){
            openings.decide(actor,request.id(),"POSTED",note,journal,reversal,now);
            log(actor,request.id(),"POSTED");
        }else{
            openings.postDirectly(actor,request.id(),note,journal,reversal,now);
            log(actor,request.id(),"POSTED_DIRECTLY");
        }
    }

    private Proposal scoped(AppUserPrincipal actor,UUID id) {
        return openings.find(actor,id).orElseThrow(()->new AccessDeniedException("Opening balance unavailable"));
    }
    @Transactional(readOnly=true)
    public boolean isMigration(AppUserPrincipal actor,UUID id){
        authorize(actor,"VIEW");
        return openings.migration(actor,id);
    }

    private Baseline verifyBoundary(AppUserPrincipal actor,java.time.LocalDate date,UUID replaces) {
        var baseline=openings.baseline(actor).orElse(null);
        require(baseline==null ? replaces==null : !baseline.archived() && baseline.id().equals(replaces)
            && baseline.date().equals(date),"boundary");
        require(!openings.hasEarlierActivity(actor,date),"overlap");
        return baseline;
    }

    private static List<Line> validateLines(List<RowForm> rows) {
        require(rows!=null && rows.size()>=2 && rows.size()<=MAX_ROWS,"entries");
        var entries=new ArrayList<Line>();
        var codes=new HashSet<String>();
        var debit=BigDecimal.ZERO;
        var credit=BigDecimal.ZERO;
        for(var row:rows){
            require(row!=null,"entries");
            String code=text(row.code(),40,"entries");
            require(codes.add(code),"entries");
            BigDecimal dr=amount(row.debit());
            BigDecimal cr=amount(row.credit());
            require((dr.signum()==0)!=(cr.signum()==0),"entries");
            entries.add(new Line(code,dr,cr));
            debit=debit.add(dr);
            credit=credit.add(cr);
        }
        require(debit.compareTo(credit)==0,"balance");
        return entries.stream().sorted(Comparator.comparing(Line::code)).toList();
    }

    private static BigDecimal amount(String raw) {
        String value=raw==null?"":raw.strip();
        if(value.isEmpty())return BigDecimal.ZERO.setScale(2);
        require(value.matches("[0-9]{1,16}(\\.[0-9]{1,2})?"),"entries");
        return new BigDecimal(value).setScale(2);
    }

    private static String text(String raw,int max,String error) {
        String value=raw==null?"":raw.strip();
        require(!value.isEmpty() && value.length()<=max && value.chars().noneMatch(Character::isISOControl),error);
        return value;
    }

    private static void require(boolean condition,String key) {
        if(!condition)throw new IllegalArgumentException("openings.error."+key);
    }

    private static String checksum(byte[] bytes) {
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
        catch(NoSuchAlgorithmException failure){throw new IllegalStateException(failure);}
    }

    private void log(AppUserPrincipal actor,UUID id,String state) {
        audit.logEvent("ACCOUNTING",id,"OPENING_BALANCE_"+state,actor.getMemberId(),AuditEventStatus.SUCCESS,state,
            "OPENING_BALANCE",id.toString(),actor.getSaccoId(),actor.getStationId(),Map.of());
    }
}
