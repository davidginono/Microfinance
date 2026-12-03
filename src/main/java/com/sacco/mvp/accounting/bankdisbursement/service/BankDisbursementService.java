package com.sacco.mvp.accounting.bankdisbursement.service;

import com.sacco.mvp.accounting.bankdisbursement.dto.BankDisbursements.*;
import com.sacco.mvp.accounting.bankdisbursement.repository.BankDisbursementRepository;
import com.sacco.mvp.accounting.service.GeneralLedgerService;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.ApplicationClock;
import com.sacco.mvp.service.AuditService;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@Service @RequiredArgsConstructor
public class BankDisbursementService {
    public static final int MAX_VOUCHERS=500;
    private final BankDisbursementRepository repository;
    private final GeneralLedgerService guard;
    private final ApplicationClock clock;
    private final AuditService audit;

    public void authorize(AppUserPrincipal a){
        guard.requireActor(a,"FINANCIAL_REPORTS_VIEW");guard.requireActor(a,"LOAN_REPORTS_VIEW");guard.requireActor(a,"ACCOUNTING_RECONCILIATION_VIEW");
    }
    public void authorizeEdit(AppUserPrincipal a){authorize(a);guard.requireActor(a,"BANK_DISBURSEMENT_LINKS_UPDATE");}
    public void authorizeExport(AppUserPrincipal a){authorize(a);guard.requireActor(a,"FINANCIAL_REPORTS_EXPORT");}
    private static void check(boolean ok,String key){if(!ok)throw new IllegalArgumentException("bankRecon."+key);}
    public Filter filter(LocalDate from,LocalDate through,String search,OffsetDateTime cutoff,int page){
        if(through==null)through=clock.today();
        if(from==null)from=through.withDayOfMonth(1);
        if(cutoff==null)cutoff=clock.now();
        check(from.getYear()>=1900 && !through.isAfter(clock.today()) && !through.isBefore(from) && !through.isAfter(from.plusDays(366))
            && !cutoff.isAfter(clock.now()) && search!=null && search.length()<=100 && page>=0 && page<=10000,"parameters");
        return new Filter(from,through,search.strip(),cutoff,page);
    }
    private static <T> Page<T> page(List<T> rows){return new Page<>(rows.stream().limit(25).toList(),rows.size()>25);}
    @Transactional(readOnly=true,timeout=20)
    public Page<Summary> report(AppUserPrincipal a,Filter f){
        authorize(a);return page(repository.summaries(a,f,26,f.page()*25));
    }
    @Transactional(readOnly=true,timeout=30)
    public List<Summary> export(AppUserPrincipal a,Filter f){
        authorizeExport(a);var rows=repository.summaries(a,f,5001,0);check(rows.size()<=5000,"large");return rows;
    }
    @Transactional(readOnly=true) public Summary transfer(AppUserPrincipal a,UUID id,OffsetDateTime cutoff){
        authorize(a);return repository.summary(a,id,cutoff).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
    }
    @Transactional(readOnly=true) public Page<Voucher> details(AppUserPrincipal a,Summary t,OffsetDateTime cutoff,int page){
        authorize(a);check(page>=0 && page<=(MAX_VOUCHERS-1)/25,"parameters");return page(repository.vouchers(a,t,cutoff,26,page*25));
    }
    @Transactional(readOnly=true) public List<Voucher> exportDetails(AppUserPrincipal a,Summary t,OffsetDateTime cutoff){
        authorizeExport(a);return repository.vouchers(a,t,cutoff,MAX_VOUCHERS,0);
    }
    @Transactional(readOnly=true) public Form edit(AppUserPrincipal a,UUID id){
        authorizeEdit(a);var f=new Form();
        if(id==null){f.setId(UUID.randomUUID());f.setDate(clock.today());return f;}
        var now=clock.now();var t=transfer(a,id,now);
        f.setId(id);f.setRevision(t.revision());f.setAccountId(t.accountId());f.setDate(t.date());f.setReference(t.reference());f.setDebit(t.debit());f.setEvidence(t.evidence());
        f.setNumbers(repository.vouchers(a,t,now,MAX_VOUCHERS,0).stream().map(Voucher::number).collect(Collectors.joining("\n")));return f;
    }
    @Transactional(readOnly=true) public List<Choice> accounts(AppUserPrincipal a,String q,int page){
        authorizeEdit(a);lookup(q,page);return repository.accounts(a,q,page);
    }
    @Transactional(readOnly=true) public Optional<Choice> selected(AppUserPrincipal a,UUID id){
        authorizeEdit(a);return id==null?Optional.empty():repository.account(a,id);
    }
    @Transactional(readOnly=true) public List<Voucher> candidates(AppUserPrincipal a,UUID account,UUID id,String q,int page){
        authorizeEdit(a);lookup(q,page);check(repository.account(a,account).isPresent(),"accountError");
        return repository.choices(a,account,id,q,page,clock.now());
    }
    private static void lookup(String q,int page){check(q!=null && q.length()<=100 && page>=0 && page<=10000,"parameters");}
    static Set<String> numbers(String raw){
        check(raw!=null && raw.length()<=21000,"voucherError");
        var numbers=new LinkedHashSet<String>();if(raw.isBlank())return numbers;
        for(String number:raw.strip().toUpperCase(Locale.ROOT).split("[,\\s]+")){
            check(number.matches("PV-[0-9]{4}-[0-9]{1,30}") && numbers.add(number) && numbers.size()<=MAX_VOUCHERS,"voucherError");
        }
        return numbers;
    }
    @Transactional(timeout=30)
    public void save(AppUserPrincipal a,Form f){
        authorizeEdit(a);
        check(f.getId()!=null && f.getRevision()>=0 && f.getRevision()<Integer.MAX_VALUE && f.getDate()!=null && f.getDate().getYear()>=1900
            && !f.getDate().isAfter(clock.today()) && valid(f.getReference(),100) && valid(f.getEvidence(),240),"formError");
        var debit=f.getDebit();check(debit==null || debit.signum()>0 && debit.scale()<=2 && debit.compareTo(java.math.BigDecimal.TEN.pow(16))<0,"debitError");
        check(f.getAccountId()!=null && repository.account(a,f.getAccountId()).isPresent(),"accountError");
        var numbers=numbers(f.getNumbers());
        if(repository.retry(a,f,numbers))return;
        var now=clock.now();
        try{
            if(f.getRevision()>0)check(repository.close(a,f,now)==1,"stale");
            check(repository.record(a,f,numbers,now)==numbers.size(),"unavailable");
        }catch(DuplicateKeyException e){throw new IllegalArgumentException("bankRecon.conflict",e);}
        audit.log("BANK_DISBURSEMENT_TRANSFER",f.getId(),"EVIDENCE_RECORDED",a.getMemberId(),null,
            Map.of("saccoId",a.getSaccoId(),"stationId",a.getStationId(),"revision",f.getRevision()+1,"vouchers",numbers.size()));
    }
    private static boolean valid(String s,int length){return s!=null && !s.isBlank() && s.length()<=length && s.chars().noneMatch(Character::isISOControl);}
}
