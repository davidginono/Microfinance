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
}
