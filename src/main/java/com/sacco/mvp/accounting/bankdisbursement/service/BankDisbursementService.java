package com.sacco.mvp.accounting.bankdisbursement.service;

import com.sacco.mvp.accounting.bankdisbursement.dto.BankDisbursements.*;
import com.sacco.mvp.accounting.bankdisbursement.repository.BankDisbursementRepository;
import com.sacco.mvp.accounting.service.GeneralLedgerService;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.ApplicationClock;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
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

    public void authorize(AppUserPrincipal a){
        guard.requireActor(a,"FINANCIAL_REPORTS_VIEW");guard.requireActor(a,"LOAN_REPORTS_VIEW");guard.requireActor(a,"ACCOUNTING_RECONCILIATION_VIEW");
    }
    public void authorizeExport(AppUserPrincipal a){authorize(a);guard.requireActor(a,"FINANCIAL_REPORTS_EXPORT");}
    private static void check(boolean ok,String key){if(!ok)throw new IllegalArgumentException("bankRecon."+key);}
    public LocalDate today(){return clock.today();}
    @Transactional(readOnly=true) public String scopeLabel(AppUserPrincipal a){authorize(a);return repository.scopeLabel(a);}
    public Filter filter(LocalDate from,LocalDate through,String search,OffsetDateTime cutoff,int page,UUID accountId){
        if(through==null)through=clock.today();
        if(from==null)from=through.withDayOfMonth(1);
        if(cutoff==null)cutoff=clock.now();
        check(from.getYear()>=1900 && !through.isAfter(clock.today()) && !through.isBefore(from) && !through.isAfter(from.plusDays(366))
            && !cutoff.isAfter(clock.now()) && search!=null && search.length()<=100 && page>=0 && page<=10000,"parameters");
        return new Filter(from,through,search.strip(),cutoff,page,accountId);
    }
    private static <T> Page<T> page(List<T> rows){return new Page<>(rows.stream().limit(25).toList(),rows.size()>25);}
    @Transactional(readOnly=true,timeout=20,isolation=Isolation.REPEATABLE_READ)
    public Report report(AppUserPrincipal a,Filter f){
        authorize(a);
        var officer=guard.portfolioOfficer(a);
        var page=page(repository.summaries(a,f,26,f.page()*25,officer));
        return new Report(page.rows(),page.hasNext(),repository.totals(a,f,officer));
    }
    @Transactional(readOnly=true,timeout=10)
    public List<Account> accounts(AppUserPrincipal a,String search,int page){
        authorize(a);
        check(search!=null && search.length()<=100 && page>=0 && page<=10000,"parameters");
        return repository.accounts(a,search.strip(),page,null);
    }
    @Transactional(readOnly=true)
    public Account selectedAccount(AppUserPrincipal a,UUID id){
        authorize(a);check(id!=null,"parameters");
        return repository.accounts(a,"",0,id).stream().findFirst().orElseThrow(()->new IllegalArgumentException("bankRecon.parameters"));
    }
    @Transactional(readOnly=true,timeout=30)
    public List<Summary> export(AppUserPrincipal a,Filter f){
        authorizeExport(a);var rows=repository.summaries(a,f,5001,0,guard.portfolioOfficer(a));check(rows.size()<=5000,"large");return rows;
    }
    @Transactional(readOnly=true) public Summary transfer(AppUserPrincipal a,UUID id,OffsetDateTime cutoff){
        authorize(a);return repository.summary(a,id,cutoff,guard.portfolioOfficer(a)).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ) public Page<Voucher> details(AppUserPrincipal a,Summary t,OffsetDateTime cutoff,int page){
        authorize(a);check(page>=0 && page<=(MAX_VOUCHERS-1)/25,"parameters");return page(repository.vouchers(a,transfer(a,t.id(),cutoff),cutoff,26,page*25));
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ) public List<Voucher> exportDetails(AppUserPrincipal a,Summary t,OffsetDateTime cutoff){
        authorizeExport(a);return repository.vouchers(a,transfer(a,t.id(),cutoff),cutoff,MAX_VOUCHERS,0);
    }
}
