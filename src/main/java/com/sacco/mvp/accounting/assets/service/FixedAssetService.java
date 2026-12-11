package com.sacco.mvp.accounting.assets.service;

import com.sacco.mvp.accounting.approval.service.VoucherApprovalGate;
import com.sacco.mvp.accounting.approval.service.VoucherWorkflowService;
import com.sacco.mvp.accounting.assets.dto.FixedAssets.*;
import com.sacco.mvp.accounting.assets.repository.FixedAssetRepository;
import com.sacco.mvp.accounting.dto.VoucherDtos;
import com.sacco.mvp.accounting.service.GeneralLedgerService;
import com.sacco.mvp.accounting.service.VoucherService;
import com.sacco.mvp.domain.AuditEventStatus;
import com.sacco.mvp.domain.UserClaim;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.security.MissingPermissionException;
import com.sacco.mvp.service.ApplicationClock;
import com.sacco.mvp.service.AuditService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.*;

import static com.sacco.mvp.accounting.dto.VoucherDtos.Type.JOURNAL;

@Service
@RequiredArgsConstructor
public class FixedAssetService {
    private static final int PAGE_SIZE = 25;
    private static final int RUN_SIZE = 50;
    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);
    private final FixedAssetRepository assets;
    private final GeneralLedgerService ledger;
    private final VoucherService vouchers;
    private final VoucherApprovalGate approvalGate;
    private final VoucherWorkflowService approvals;
    private final ApplicationClock clock;
    private final AuditService audit;
    private final JsonMapper json;

    public void authorize(AppUserPrincipal actor, String... claims) {
        var missing = EnumSet.noneOf(UserClaim.class);
        try { ledger.requireActor(actor,"FIXED_ASSETS_VIEW"); }
        catch (MissingPermissionException denied) { missing.add(UserClaim.FIXED_ASSETS_VIEW); }
        for (String claim : claims) {
            try { ledger.requireActor(actor,claim); }
            catch (MissingPermissionException denied) { missing.add(UserClaim.valueOf(claim)); }
        }
        if (!missing.isEmpty()) throw new MissingPermissionException(List.copyOf(missing),false);
    }

    @Transactional(readOnly=true)
    public Page<Asset> register(AppUserPrincipal actor, LocalDate through, String search, int page) {
        authorize(actor);
        date(through);
        return page(assets.assets(actor,through,search(search),offset(page),PAGE_SIZE+1),page);
    }

    @Transactional(readOnly=true)
    public Asset detail(AppUserPrincipal actor, UUID id) {
        authorize(actor);
        return asset(actor,id);
    }

    @Transactional(readOnly=true)
    public Page<Movement> movements(AppUserPrincipal actor, UUID id, int page) {
        authorize(actor);
        return page(assets.movements(actor,id,offset(page),PAGE_SIZE+1),page);
    }

    @Transactional(readOnly=true)
    public List<Choice> accounts(AppUserPrincipal actor, AccountRole role, String term, UUID selected, int page) {
        if (role==AccountRole.GAIN || role==AccountRole.LOSS || role==AccountRole.PROCEEDS)
            authorize(actor,"FIXED_ASSETS_POST","ACCOUNTING_JOURNALS_VIEW","ACCOUNTING_JOURNALS_CREATE");
        else authorize(actor,"FIXED_ASSETS_CREATE");
        return assets.accounts(actor,role,search(term),selected,offset(page),PAGE_SIZE+1);
    }

    @Transactional(timeout=20)
    public Posting record(AppUserPrincipal actor, AssetForm form) {
        authorize(actor,"FIXED_ASSETS_CREATE");
        require(form.getRequestKey()!=null && form.getBasis()!=null && form.isConfirmed(),"terms");
        if (form.getBasis()==Basis.PURCHASE)
            authorize(actor,"FIXED_ASSETS_POST","ACCOUNTING_JOURNALS_VIEW","ACCOUNTING_JOURNALS_CREATE");
        normalize(form);
        UUID key = form.getRequestKey();
        String fingerprint = fingerprint(form);
        assets.requestLock(actor,key);
        if (assets.asset(actor,key,clock.today()).isPresent()) {
            require(assets.sameAssetRequest(actor,key,fingerprint),"retry");
            return assets.command(actor,key).map(Command::posting).orElse(new Posting(null,null));
        }
        account(actor,AccountRole.COST,form.getCostAccount());
        account(actor,AccountRole.ACCUMULATED,form.getAccumulatedAccount());
        account(actor,AccountRole.EXPENSE,form.getExpenseAccount());
        if (form.getBasis()==Basis.PURCHASE) {
            account(actor,AccountRole.PAYMENT,form.getPaymentAccount());
            var voucher = voucher(key,form.getAcquiredOn(),"Fixed asset purchase",form.getEvidence(),List.of(
                row(form.getTag(),form.getCost(),form.getCostAccount(),form.getPaymentAccount())));
            saveCommand(actor,voucher,Kind.PURCHASE,fingerprint);
            assets.insertAsset(actor,form,null,null,fingerprint,clock.now());
            event(actor,key,"FIXED_ASSET_RECORDED");
            return issue(actor,voucher);
        }
        if (form.getBasis()==Basis.OPENING) authorize(actor,"ACCOUNTING_OPENING_BALANCES_VIEW");
        var source = assets.source(actor,form.getBasis(),form.getVoucherNumber()).orElseThrow(()->error("source"));
        if (form.getBasis()==Basis.VOUCHER)
            authorize(actor,"JOURNAL".equals(source.voucherType())?"ACCOUNTING_JOURNALS_VIEW":"ACCOUNTING_BUSINESS_VIEW");
        LocalDate opening = form.getBasis()==Basis.OPENING ? source.date() : null;
        require(opening==null ? source.date().equals(form.getAcquiredOn()) : !opening.isBefore(form.getAcquiredOn()),"sourceDate");
        assets.insertAsset(actor,form,opening,source,fingerprint,clock.now());
        event(actor,key,"FIXED_ASSET_RECORDED");
        return new Posting(null,null);
    }

    @Transactional(readOnly=true)
    public Run preview(AppUserPrincipal actor, String month) {
        authorize(actor);
        return run(monthEnd(month),actor);
    }

    @Transactional(timeout=30)
    public Posting depreciate(AppUserPrincipal actor, String month, UUID key, String fingerprint) {
        authorize(actor,"FIXED_ASSETS_POST","ACCOUNTING_JOURNALS_VIEW","ACCOUNTING_JOURNALS_CREATE");
        LocalDate end = monthEnd(month);
        require(key!=null && fingerprint!=null && fingerprint.matches("[0-9a-f]{64}"),"preview");
        String request = fingerprint(List.of(Kind.DEPRECIATION,end,fingerprint));
        var existing = retry(actor,key,request);
        if (existing.isPresent()) return existing.get();
        assets.commandLock(actor,"movements");
        var plan = run(end,actor);
        require(plan.fingerprint().equals(fingerprint),"stale");
        require(!plan.blocked() && !plan.rows().isEmpty(),"monthOrder");
        require(!assets.pending(actor,plan.rows()),"pending");
        requireReconciled(actor,end);
        var voucher = voucher(key,end,"Fixed asset depreciation",month,plan.rows().stream()
            .map(d->row(d.asset().tag(),d.charge(),d.asset().expenseAccount(),d.asset().accumulatedAccount())).toList());
        saveCommand(actor,voucher,Kind.DEPRECIATION,request);
        assets.addEvents(actor,key,plan.rows());
        event(actor,key,"FIXED_ASSET_DEPRECIATION_REQUESTED");
        return issue(actor,voucher);
    }

    @Transactional(readOnly=true)
    public Disposal previewDisposal(AppUserPrincipal actor, UUID id, DisposalForm form) {
        authorize(actor,"FIXED_ASSETS_POST","ACCOUNTING_JOURNALS_VIEW","ACCOUNTING_JOURNALS_CREATE");
        return disposal(actor,id,form);
    }

    @Transactional(timeout=20)
    public Posting dispose(AppUserPrincipal actor, UUID id, DisposalForm form) {
        authorize(actor,"FIXED_ASSETS_POST","ACCOUNTING_JOURNALS_VIEW","ACCOUNTING_JOURNALS_CREATE");
        require(form.getRequestKey()!=null && form.getPreview()!=null && form.getPreview().matches("[0-9a-f]{64}"),"preview");
        date(form.getDate());
        form.setEvidence(text(form.getEvidence(),500,true));
        form.setProceeds(money(form.getProceeds(),false));
        String request = fingerprint(Arrays.asList(Kind.DISPOSAL,id,form.getDate(),form.getProceeds(),form.getEvidence(),
            form.getProceedsAccount(),form.getGainAccount(),form.getLossAccount(),form.getPreview()));
        var existing = retry(actor,form.getRequestKey(),request);
        if (existing.isPresent()) return existing.get();
        assets.commandLock(actor,"movements");
        var plan = disposal(actor,id,form);
        require(plan.fingerprint().equals(form.getPreview()),"stale");
        require(!assets.pending(actor,List.of(plan.due())),"pending");
        requireReconciled(actor,form.getDate());
        var due = plan.due();
        var asset = due.asset();
        var entries = new ArrayList<VoucherDtos.EntryForm>();
        var rows = new ArrayList<VoucherDtos.RowForm>();
        if (due.charge().signum()>0) rows.add(row(asset.tag(),due.charge(),asset.expenseAccount(),asset.accumulatedAccount()));
        var accumulated = asset.accumulated().add(due.charge());
        if (accumulated.signum()>0) entries.add(entry("DEBIT",asset.accumulatedAccount(),accumulated));
        if (plan.proceeds().signum()>0) {
            account(actor,AccountRole.PROCEEDS,form.getProceedsAccount());
            entries.add(entry("DEBIT",form.getProceedsAccount(),plan.proceeds()));
        }
        if (plan.result().signum()<0) {
            account(actor,AccountRole.LOSS,form.getLossAccount());
            entries.add(entry("DEBIT",form.getLossAccount(),plan.result().negate()));
        }
        entries.add(entry("CREDIT",asset.costAccount(),asset.cost()));
        if (plan.result().signum()>0) {
            account(actor,AccountRole.GAIN,form.getGainAccount());
            entries.add(entry("CREDIT",form.getGainAccount(),plan.result()));
        }
        var retirement = new VoucherDtos.RowForm();
        retirement.setDescription(asset.tag());
        retirement.setAmount(asset.cost().add(plan.result().max(ZERO)));
        retirement.setEntries(entries);
        rows.add(retirement);
        var voucher = voucher(form.getRequestKey(),form.getDate(),"Fixed asset disposal",form.getEvidence(),rows);
        saveCommand(actor,voucher,Kind.DISPOSAL,request);
        assets.addEvents(actor,form.getRequestKey(),List.of(due));
        event(actor,form.getRequestKey(),"FIXED_ASSET_DISPOSAL_REQUESTED");
        return issue(actor,voucher);
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Page<Reconciliation> reconciliation(AppUserPrincipal actor, LocalDate through, int page) {
        authorize(actor);
        date(through);
        return page(assets.reconcile(actor,through,offset(page),PAGE_SIZE+1),page);
    }

    private Run run(LocalDate end, AppUserPrincipal actor) {
        var found = assets.monthly(actor,end,RUN_SIZE+1);
        var rows = found.stream().limit(RUN_SIZE).toList();
        boolean blocked = !rows.isEmpty() && rows.getFirst().earlierCharge().signum()>0;
        var total = rows.stream().map(Due::charge).reduce(ZERO,BigDecimal::add);
        return new Run(end,rows,total,found.size()>RUN_SIZE,blocked,fingerprint(List.of(end,rows)));
    }

    private Disposal disposal(AppUserPrincipal actor, UUID id, DisposalForm form) {
        date(form.getDate());
        asset(actor,id);
        var proceeds = money(form.getProceeds(),false);
        var due = assets.disposal(actor,id,form.getDate()).orElseThrow(()->error("disposalDate"));
        require(due.earlierCharge().signum()<=0,"monthOrder");
        var result = proceeds.subtract(due.closingValue());
        return new Disposal(due,proceeds,result,fingerprint(List.of(form.getDate(),due,proceeds)));
    }

    private Posting issue(AppUserPrincipal actor, VoucherDtos.Form voucher) {
        if (approvalGate.required(actor,JOURNAL))
            return new Posting(approvals.captureForApproval(actor,JOURNAL,voucher).workflowId(),null);
        return new Posting(null,vouchers.post(actor,JOURNAL,voucher).id());
    }

    private void requireReconciled(AppUserPrincipal actor,LocalDate date) {
        require(assets.reconciled(actor,date),"reconcile");
    }

    private Optional<Posting> retry(AppUserPrincipal actor, UUID key, String fingerprint) {
        assets.requestLock(actor,key);
        return assets.command(actor,key).map(c->{
            require(c.maker().equals(actor.getMemberId()) && c.fingerprint().equals(fingerprint),"retry");
            return c.posting();
        });
    }

    private void saveCommand(AppUserPrincipal actor, VoucherDtos.Form voucher, Kind kind, String fingerprint) {
        var lines = new ArrayList<LedgerLine>();
        for (var row : voucher.getRows()) {
            if (row.getEntries().isEmpty()) {
                lines.add(new LedgerLine(row.getDebitAccountId(),row.getAmount(),ZERO));
                lines.add(new LedgerLine(row.getCreditAccountId(),ZERO,row.getAmount()));
            } else {
                for (var entry : row.getEntries())
                    lines.add("DEBIT".equals(entry.getSide()) ? new LedgerLine(entry.getAccountId(),entry.getAmount(),ZERO)
                        : new LedgerLine(entry.getAccountId(),ZERO,entry.getAmount()));
            }
        }
        assets.saveCommand(actor,voucher.getRequestKey(),kind,voucher.getEffectiveDate(),json.writeValueAsString(lines),fingerprint);
    }

    private void normalize(AssetForm f) {
        f.setTag(text(f.getTag(),40,true).toUpperCase(Locale.ROOT));
        require(f.getTag().length()<=40,"input");
        f.setName(text(f.getName(),160,true));
        f.setCategory(text(f.getCategory(),80,true));
        f.setEvidence(text(f.getEvidence(),500,true));
        f.setVoucherNumber(text(f.getVoucherNumber(),40,f.getBasis()==Basis.VOUCHER));
        date(f.getAcquiredOn());
        require(f.getReadyOn()!=null && !f.getReadyOn().isBefore(f.getAcquiredOn()) && f.getReadyOn().getYear()<=9999
            && f.getLifeMonths()!=null && f.getLifeMonths()>=1 && f.getLifeMonths()<=600,"terms");
        f.setCost(money(f.getCost(),true));
        f.setResidual(money(f.getResidual(),false));
        f.setOpeningDepreciation(f.getBasis()==Basis.OPENING ? money(f.getOpeningDepreciation(),false) : ZERO);
        require(f.getResidual().add(f.getOpeningDepreciation()).compareTo(f.getCost())<=0,"terms");
        require(f.getCostAccount()!=null && f.getAccumulatedAccount()!=null && f.getExpenseAccount()!=null,"account");
    }

    private Asset asset(AppUserPrincipal actor, UUID id) {
        return assets.asset(actor,id,clock.today()).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private void account(AppUserPrincipal actor, AccountRole role, UUID id) {
        require(id!=null && !assets.accounts(actor,role,"",id,0,1).isEmpty(),"account");
    }

    private LocalDate monthEnd(String month) {
        require(month!=null && month.matches("[0-9]{4}-[0-9]{2}"),"month");
        try {
            LocalDate end = YearMonth.parse(month).atEndOfMonth();
            require(end.getYear()>0 && !end.isAfter(clock.today()),"month");
            return end;
        } catch (DateTimeParseException invalid) { throw error("month"); }
    }

    private void date(LocalDate value) {
        require(value!=null && value.getYear()>0 && !value.isAfter(clock.today()),"date");
    }

    private static BigDecimal money(BigDecimal value, boolean positive) {
        require(value!=null && value.scale()>=-16 && value.scale()<=2 && value.precision()-value.scale()<=16
            && value.signum()>=(positive?1:0),"amount");
        return value.setScale(2);
    }

    private static String text(String value, int limit, boolean required) {
        String clean = value==null?"":value.strip();
        require(clean.length()<=limit && (!required || !clean.isEmpty()) && clean.chars().noneMatch(Character::isISOControl),"input");
        return clean;
    }

    private static String search(String term) {
        return "%"+text(term,100,false).toLowerCase(Locale.ROOT).replace("\\","\\\\").replace("%","\\%").replace("_","\\_")+"%";
    }

    private static int offset(int page) {
        require(page>=0 && page<=10_000,"input");
        return PAGE_SIZE*page;
    }

    private static <T> Page<T> page(List<T> rows,int page) {
        return new Page<>(rows.stream().limit(PAGE_SIZE).toList(),page,rows.size()>PAGE_SIZE);
    }

    private static VoucherDtos.Form voucher(UUID key, LocalDate date, String label, String evidence, List<VoucherDtos.RowForm> rows) {
        var form = new VoucherDtos.Form();
        form.setRequestKey(key);
        form.setEffectiveDate(date);
        form.setParty(label);
        form.setDescription(label);
        form.setEvidence(evidence);
        form.setRows(rows);
        return form;
    }

    private static VoucherDtos.RowForm row(String description, BigDecimal amount, UUID debit, UUID credit) {
        var row = new VoucherDtos.RowForm();
        row.setDescription(description);
        row.setAmount(amount);
        row.setDebitAccountId(debit);
        row.setCreditAccountId(credit);
        return row;
    }

    private static VoucherDtos.EntryForm entry(String side, UUID account, BigDecimal amount) {
        var entry = new VoucherDtos.EntryForm();
        entry.setSide(side);
        entry.setAccountId(account);
        entry.setAmount(amount);
        return entry;
    }

    private String fingerprint(Object value) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(json.writeValueAsString(value).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private void event(AppUserPrincipal actor,UUID id,String action) {
        audit.logEvent("ACCOUNTING",id,action,actor.getMemberId(),AuditEventStatus.SUCCESS,action,"FIXED_ASSET",
            id.toString(),actor.getSaccoId(),actor.getStationId(),Map.of());
    }

    public static String validationMessage(RuntimeException failure) {
        if (failure instanceof DataIntegrityViolationException integrity) {
            String detail = integrity.getMostSpecificCause().getMessage();
            for (String code : List.of("source","sourceAmount","stale","changed","reverseOrder","reconcile"))
                if (detail!=null && detail.lines().findFirst().orElse("").equals("ERROR: asset.error."+code)) return "asset.error."+code;
            if (detail!=null && detail.contains("fixed_asset_sacco_id_station_id_tag_key")) return "asset.error.duplicateTag";
            return "asset.error.save";
        }
        String code = failure.getMessage();
        return code!=null && code.matches("(asset|voucher|approval)\\.error\\.[A-Za-z0-9]+") ? code : "asset.error.save";
    }

    private static void require(boolean condition,String code) {
        if (!condition) throw error(code);
    }

    private static IllegalArgumentException error(String code) { return new IllegalArgumentException("asset.error."+code); }
}
