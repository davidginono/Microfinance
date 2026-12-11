package com.sacco.mvp.accounting.management.service;

import com.sacco.mvp.accounting.management.dto.ManagementReports.*;
import com.sacco.mvp.accounting.reports.ManagementReportRepository;
import com.sacco.mvp.accounting.service.GeneralLedgerService;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.security.MissingPermissionException;
import com.sacco.mvp.domain.UserClaim;
import com.sacco.mvp.service.*;
import lombok.RequiredArgsConstructor;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.util.*;

@Service @RequiredArgsConstructor
public class ManagementReportService {
    private final ManagementReportRepository reports;
    private final GeneralLedgerService guard;
    private final ApplicationClock clock;
    private final ReportExportLimiter limiter;
    private final MessageSource messages;
    public Set<UserClaim> authorize(AppUserPrincipal a,Kind kind,boolean export){
        var grants = guard.actorClaims(a);
        if (export) MissingPermissionException.requireAll(grants::contains, UserClaim.FINANCIAL_REPORTS_VIEW, viewClaim(kind), UserClaim.FINANCIAL_REPORTS_EXPORT);
        else MissingPermissionException.requireAll(grants::contains, UserClaim.FINANCIAL_REPORTS_VIEW, viewClaim(kind));
        return grants;
    }
    @Transactional(readOnly=true) public List<Choice> choices(AppUserPrincipal a,Kind kind,String category,String search,int page) {
        var grants=authorize(a,kind,false);check(search!=null && search.length()<=100 && search.chars().noneMatch(Character::isISOControl) && page>=0 && page<=10000,"parameters");
        return switch(category) {
            case "accounts" -> {accountReport(kind);yield reports.accounts(a,search,page,List.of(),kind==Kind.DAILY_COLLECTIONS);}
            case "clients" -> {
                check(!kind.isMonthlyDisbursement(),"parameters");
                yield reports.clients(a,search,page,null,kind==Kind.EXPECTED_REPAYMENTS,portfolioOfficer(a,grants));
            }
            case "products" -> {
                loanReport(kind);
                yield reports.products(a,search,page,null,customisedLabel());
            }
            case "staff" -> {
                check(kind.supportsStaffFilter(),"staff");
                if(portfolioOfficer(a,grants)==null)yield reports.staff(a,search,page,null);
                var self=selfChoice(a);
                yield page==0 && self.getLabel().toLowerCase(Locale.ROOT).contains(search.strip().toLowerCase(Locale.ROOT))
                    ? List.of(self) : List.of();
            }
            default -> throw error("parameters");
        };
    }
    @Transactional(readOnly=true) public Map<UUID,Choice> selectedRange(AppUserPrincipal a,Kind kind,UUID start,UUID end) {
        authorize(a,kind,false);
        if(start==null && end==null)return Map.of();
        accountReport(kind);
        var ids=new LinkedHashSet<UUID>();
        if(start!=null)ids.add(start);
        if(end!=null)ids.add(end);
        var selected=new HashMap<UUID,Choice>();
        reports.accounts(a,"",0,List.copyOf(ids),kind==Kind.DAILY_COLLECTIONS).forEach(choice->selected.put(choice.id(),choice));
        check(selected.keySet().equals(ids),kind==Kind.DAILY_COLLECTIONS?"postingAccount":"cashBankAccount");
        return selected;
    }
    @Transactional(readOnly=true) public Choice selectedClient(AppUserPrincipal a,Kind kind,UUID id) {
        var grants=authorize(a,kind,false);
        check(id==null || !kind.isMonthlyDisbursement(),"parameters");
        if(id!=null && portfolioOfficer(a,grants)!=null)guard.requirePortfolioClient(a,id);
        return id==null?null:reports.clients(a,"",0,id,kind==Kind.EXPECTED_REPAYMENTS,portfolioOfficer(a,grants)).stream().findFirst().orElseThrow(()->error("client"));
    }
    @Transactional(readOnly=true) public Choice selectedProduct(AppUserPrincipal a,Kind kind,UUID id) {
        authorize(a,kind,false);loanReport(kind);
        return reports.products(a,"",0,id,customisedLabel()).stream().findFirst().orElseThrow(()->error("product"));
    }
    @Transactional(readOnly=true) public Choice selectedStaff(AppUserPrincipal a,Kind kind,UUID id) {
        var grants=authorize(a,kind,false);
        check(kind.supportsStaffFilter(),"staff");
        return staffChoice(a,id,portfolioOfficer(a,grants));
    }
    private static UUID portfolioOfficer(AppUserPrincipal a, Set<UserClaim> grants) {
        return grants.contains(UserClaim.OTHER_OFFICER_PORTFOLIOS_VIEW) ? null : Objects.requireNonNull(a.getMemberId());
    }
    private static Choice selfChoice(AppUserPrincipal actor) {
        String code=Objects.toString(actor.getStaffNo(),"");
        return new Choice(actor.getMemberId(),code,actor.getFullName(),code.isBlank()?actor.getFullName():code+" — "+actor.getFullName());
    }
    private static void checkOfficer(UUID requested,UUID own) {
        if(own!=null && requested!=null && !own.equals(requested))
            throw new MissingPermissionException(UserClaim.OTHER_OFFICER_PORTFOLIOS_VIEW);
    }
    private Choice staffChoice(AppUserPrincipal a,UUID id,UUID own) {
        checkOfficer(id,own);
        if(own!=null)return selfChoice(a);
        if(id==null)return null;
        return reports.staff(a,"",0,id).stream().findFirst().orElseThrow(()->error("staff"));
    }
    private String customisedLabel(){return messages.getMessage("management.customisedLoans",null,LocaleContextHolder.getLocale());}
    private static void accountReport(Kind kind){check(kind==Kind.CASHBOOK || kind==Kind.DAILY_COLLECTIONS,"parameters");}
    private static void loanReport(Kind kind){check(kind!=Kind.CASHBOOK && kind!=Kind.DAILY_COLLECTIONS,"parameters");}
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ,timeout=30)
    public Result report(AppUserPrincipal a,Kind kind,Parameters p,boolean export){
        return readReport(a,kind,p,export,"");
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ,timeout=30)
    public Result preview(AppUserPrincipal a,Kind kind,Parameters p,String search){
        check(search!=null && search.length()<=100 && search.chars().noneMatch(Character::isISOControl),"parameters");
        return readReport(a,kind,p,false,search.strip().toLowerCase(Locale.ROOT));
    }
    private Result readReport(AppUserPrincipal a,Kind kind,Parameters requested,boolean export,String search){
        var grants=authorize(a,kind,export);
        validate(requested,clock.today(),clock.now(),kind);
        UUID own=portfolioOfficer(a,grants);
        checkOfficer(requested.officerId(),own);
        UUID selectedOfficer=kind.supportsStaffFilter() && own!=null ? own : requested.officerId();
        var p=requested.forPortfolio(selectedOfficer,own);
        check(!kind.isMonthlyDisbursement() || search.isEmpty(),"parameters");
        return limiter.run(()->{
            var selected=selectedRange(a,kind,p.startAccount(),p.endAccount());
            var start=p.startAccount()==null?null:selected.get(p.startAccount());
            var end=p.endAccount()==null?null:selected.get(p.endAccount());
            check(start==null || end==null || start.code().compareTo(end.code())<=0,"range");
            String accountSelection=start==null?(end==null?"":"≤ "+end.label()):end==null?"≥ "+start.label():start.label()+" → "+end.label();
            var client=selectedClient(a,kind,p.clientId());
            var product=p.productId()==null?null:selectedProduct(a,kind,p.productId());
            var staff=p.officerId()==null?null:staffChoice(a,p.officerId(),own);
            var data=search.isEmpty()?reports.read(a,kind,p,export):reports.read(a,kind,p,search);
            check(data.groups().size()<=1000 && (!export || data.rows().size()<=5000),"large");
            var identity=reports.identity(a);
            var resolved=product==null?p:p.withProductName(product.name());
            var emptyFacts=new LinkedHashMap<String,Object>();
            if(data.rows().isEmpty()){
                if(!resolved.product().isBlank())emptyFacts.put("product",resolved.product());
                if(kind==Kind.LOAN_REPAYMENT_TRANSACTIONS && client!=null){
                    if(staff==null){
                        emptyFacts.put("clientNumber",client.code());
                        emptyFacts.put("name",client.name());
                    }
                    if(data.count()==0)emptyFacts.putAll(reports.soleRepaymentLoan(a,p));
                }
            }
            return new Result(kind,resolved,identity[0],identity[1],com.sacco.mvp.accounting.management.dto.ManagementReports.columns(kind,resolved.breakdown()),
                export?data.rows():data.rows().stream().limit(25).toList(),data.groups(),data.totals(),data.count(),data.excluded(),
                !export && data.rows().size()>25,accountSelection,client==null?"":client.getLabel(),staff==null?"":staff.getLabel(),
                Collections.unmodifiableMap(emptyFacts));
        });
    }
    public static UserClaim viewClaim(Kind kind) {
        return switch(kind) {
            case DAILY_COLLECTIONS -> UserClaim.DAILY_COLLECTIONS_VIEW;
            case CASHBOOK -> UserClaim.CASH_BOOK_VIEW;
            default -> UserClaim.LOAN_REPORTS_VIEW;
        };
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ,timeout=30)
    public Result branchReport(com.sacco.mvp.branches.service.BranchService.ReadScope scope,Kind kind,Parameters requested) {
        scope.requireOpen();
        MissingPermissionException.requireAll(scope::permits, UserClaim.FINANCIAL_REPORTS_VIEW, viewClaim(kind));
        check(requested==null || requested.officerId()==null,"staff");
        validate(requested,clock.today(),clock.now(),kind);
        var p=requested.forPortfolio(null,scope.portfolioOfficer());
        check(p.startAccount()==null && p.endAccount()==null && p.clientId()==null && p.productId()==null,"parameters");
        return limiter.run(() -> {
            var data=reports.read(scope.institution(),scope.branch().id(),kind,p,false);
            check(data.groups().size()<=1000,"large");
            var identity=reports.identity(scope.institution(),scope.branch().id());
            return new Result(kind,p,identity[0],identity[1],com.sacco.mvp.accounting.management.dto.ManagementReports.columns(kind,p.breakdown()),
                data.rows().stream().limit(25).toList(),data.groups(),data.totals(),data.count(),data.excluded(),data.rows().size()>25,"","");
        });
    }

    public static void validate(Parameters p,java.time.LocalDate today,java.time.OffsetDateTime now){
        validate(p,today,now,null);
    }
    public static void validate(Parameters p,java.time.LocalDate today,java.time.OffsetDateTime now,Kind kind){
        check(p!=null && p.from()!=null && p.through()!=null && p.cutoff()!=null,"parameters");
        check(p.officerId()==null || kind==null || kind.supportsStaffFilter(),"staff");
        check(kind==null || !kind.isMonthlyDisbursement() || p.clientId()==null,"parameters");
        check(p.from().getYear()>=1900 && !p.through().isBefore(p.from()) && !p.through().isAfter(p.from().plusDays(366))
            && !p.through().isAfter(kind==Kind.EXPECTED_REPAYMENTS?today.plusDays(366):today) && !p.cutoff().isAfter(now) && p.page()>=0 && p.page()<=10000,"parameters");
        check(p.product()!=null && p.product().length()<=100 && p.product().chars().noneMatch(Character::isISOControl),"parameters");
    }
    private static void check(boolean valid,String key){if(!valid)throw error(key);}
    private static IllegalArgumentException error(String key){return new IllegalArgumentException("management.error."+key);}
}
