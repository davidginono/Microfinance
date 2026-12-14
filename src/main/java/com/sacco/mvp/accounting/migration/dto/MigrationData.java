package com.sacco.mvp.accounting.migration.dto;

import com.sacco.mvp.accounting.dto.OpeningBalanceDtos.RowForm;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class MigrationData {
    private MigrationData() {}
    public record Choice(UUID id,String code,String name) {
        public String label() { return code+" · "+name; }
    }
    public record Account(Choice choice,String type,String purpose,boolean ordinary,boolean opening) {}
    public record Product(Choice choice,Choice principal,Choice interest,String application,String processing,String insurance) {
        public String charges() {
            return java.util.stream.Stream.of(application,processing,insurance).filter(java.util.Objects::nonNull)
                .distinct().collect(java.util.stream.Collectors.joining(", "));
        }
    }
    public record Catalog(String institution,String branch,String institutionName,String branchName,List<Choice> clients,
                          List<Choice> groups,List<Product> products,List<Account> accounts) {}
    public record Recent(UUID id,LocalDate cutoff,int revision,String state) {}
    public record Instalment(int number,LocalDate due,BigDecimal principal,BigDecimal interest,BigDecimal unpaidPrincipal,BigDecimal unpaidInterest) {}
    public record Charge(String kind,LocalDate assessed,LocalDate due,BigDecimal amount,BigDecimal unpaid,UUID account) {}
    public record Loan(int row,UUID client,UUID group,UUID product,String borrower,String productName,
                       UUID principalAccount,UUID interestAccount,LocalDate funded,LocalDate maturity,
                       BigDecimal original,BigDecimal rate,String basis,String method,String frequency,String state,String coverage,
                       BigDecimal outstanding,BigDecimal interestDue,BigDecimal chargesDue,List<Instalment> instalments,List<Charge> charges) {}
    public record Line(int row,String kind,UUID account,Integer loanRow,Integer instalment,String charge,LocalDate due,
                       BigDecimal principal,BigDecimal interest,BigDecimal amount) {}
    public record Voucher(int row,String type,LocalDate date,String description,UUID party,String partyName,
                          UUID money,BigDecimal total,List<Line> lines) {}
    public record Preview(LocalDate cutoff,List<Loan> loans,List<Voucher> vouchers,List<RowForm> openings) {
        public java.util.Set<Integer> possibleDuplicates(){
            record Match(String type,LocalDate date,UUID party,UUID money,BigDecimal total){}
            var first=new java.util.HashMap<Match,Integer>();
            var duplicates=new java.util.HashSet<Integer>();
            for(var voucher:vouchers){
                var key=new Match(voucher.type(),voucher.date(),voucher.party(),voucher.money(),voucher.total().stripTrailingZeros());
                var prior=first.putIfAbsent(key,voucher.row());
                if(prior!=null){duplicates.add(prior);duplicates.add(voucher.row());}
            }
            return duplicates;
        }
    }
}
