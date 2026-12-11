package com.sacco.mvp.accounting.statements.service;

import com.sacco.mvp.accounting.statements.dto.StatementModels.*;
import java.math.BigDecimal;
import java.util.*;

/** Decimal calculations over a single frozen ledger membership; never posts or reprices loans. */
public final class StatementCalculator {
    private StatementCalculator() {}
    private static final BigDecimal ZERO=new BigDecimal("0.00");
    public record Result(List<Row> position,List<Row> income,List<Row> cash,List<String> equityColumns,List<EquityRow> equity,List<Check> checks) {}
    public static Result calculate(List<Balance> accounts,List<Cash> cashLines,Parameters p) {
        return calculate(accounts,cashLines,p,true);
    }
    public static Result calculate(List<Balance> accounts,List<Cash> cashLines,Parameters p,boolean includeLegacyEquity) {
        var checks=new ArrayList<Check>();
        // The reset removed verified source-opening/reconciliation workflows. These numbers are recorded-ledger figures only.
        checks.add(new Check("coverage",null));
        if(accounts.isEmpty())checks.add(new Check("empty",null));
        if(accounts.stream().anyMatch(a -> (a.mapping()==null || a.mapping().groupId()==null || "UNCLASSIFIED".equals(a.mapping().section()))
            && (a.closing().signum()!=0 || a.previousClosing().signum()!=0 || a.movement().signum()!=0 || a.previousMovement().signum()!=0))) {
            checks.add(new Check("mappings",null));
        }
        var taxAccounts=accounts.stream().filter(StatementCalculator::incomeTaxAccount).toList();
        var income=group(accounts.stream().filter(a->!incomeTaxAccount(a)).toList(),true);
        var position=group(accounts,false);
        BigDecimal profit=profit(accounts,false,false),previousProfit=profit(accounts,true,false);
        BigDecimal cumulative=profit(accounts,false,true),previousCumulative=profit(accounts,true,true);
        BigDecimal tax=taxExpense(taxAccounts,false),previousTax=taxExpense(taxAccounts,true);
        var taxIds=taxAccounts.stream().map(Balance::id).toList();
        var taxNotes=taxAccounts.stream().map(a->a.mapping().note()).distinct().toList();
        income.add(new Row("profitBeforeTax","","fs.profitBeforeTax",0,"TOTAL",List.of(),
            taxIds.isEmpty()?null:profit.add(tax==null?ZERO:tax),
            taxIds.isEmpty()?null:previousProfit.add(previousTax==null?ZERO:previousTax),true));
        income.add(new Row("incomeTaxExpense","","fs.incomeTaxExpense",taxNotes.size()==1?taxNotes.getFirst():0,
            "TOTAL",taxIds,tax,previousTax,true));
        income.add(new Row("profitAfterTax","","fs.profitAfterTax",0,"TOTAL",List.of(),
            tax==null?null:profit,previousTax==null?null:previousProfit,true));
        position.add(new Row("earnings","","fs.untransferredEarnings",0,"EQUITY",List.of(),cumulative,previousCumulative,false));
        BigDecimal assets=sum(accounts,"ASSET",false),liabilities=sum(accounts,"LIABILITY",false).negate(),equity=sum(accounts,"EQUITY",false).negate().add(cumulative);
        BigDecimal previousAssets=sum(accounts,"ASSET",true),previousLiabilities=sum(accounts,"LIABILITY",true).negate(),previousEquity=sum(accounts,"EQUITY",true).negate().add(previousCumulative);
        position.add(new Row("assets","","fs.assetsTotal",0,"TOTAL",List.of(),assets,previousAssets,true));
        position.add(new Row("liabilitiesEquity","","fs.liabilitiesEquityTotal",0,"TOTAL",List.of(),liabilities.add(equity),previousLiabilities.add(previousEquity),true));
        difference(checks,"trial",accounts.stream().map(Balance::closing).reduce(ZERO,BigDecimal::add));
        difference(checks,"position",assets.subtract(liabilities).subtract(equity));
        difference(checks,"previousTrial",accounts.stream().map(Balance::previousClosing).reduce(ZERO,BigDecimal::add));
        var cash=cash(accounts,cashLines,p,checks);
        if(!includeLegacyEquity)return new Result(List.copyOf(position),List.copyOf(income),List.copyOf(cash),List.of(),List.of(),List.copyOf(checks));
        var columns=new TreeSet<String>();accounts.stream().filter(a->"EQUITY".equals(a.type())).forEach(a->columns.add(component(a)));
        columns.add("fs.untransferredEarnings");
        if(columns.size()>10)throw new IllegalArgumentException("fs.error.equityColumns");
        var opening=new LinkedHashMap<String,BigDecimal>();var movement=new LinkedHashMap<String,BigDecimal>();var closing=new LinkedHashMap<String,BigDecimal>();
        for(String column:columns){opening.put(column,ZERO);movement.put(column,ZERO);closing.put(column,ZERO);}
        for(var a:accounts)if("EQUITY".equals(a.type())){String c=component(a);opening.merge(c,a.opening().negate(),BigDecimal::add);movement.merge(c,a.movement().negate(),BigDecimal::add);closing.merge(c,a.closing().negate(),BigDecimal::add);}
        opening.put("fs.untransferredEarnings",cumulative.subtract(profit));closing.put("fs.untransferredEarnings",cumulative);
        var surplus=new LinkedHashMap<String,BigDecimal>();for(String c:columns)surplus.put(c,ZERO);surplus.put("fs.untransferredEarnings",profit);
        var rows=List.of(equityRow("fs.opening",opening,true),equityRow("fs.recordedEquityMovements",movement,false),equityRow("fs.surplus",surplus,false),equityRow("fs.closing",closing,true));
        difference(checks,"equity",rows.get(0).total().add(rows.get(1).total()).add(rows.get(2).total()).subtract(rows.get(3).total()));
        return new Result(List.copyOf(position),List.copyOf(income),List.copyOf(cash),List.copyOf(columns),rows,List.copyOf(checks));
    }
    private static String component(Balance a) {
        var mapping=a.mapping();
        if(mapping==null)return "account:"+a.name();
        if(!mapping.equityComponent().isBlank())return "account:"+mapping.equityComponent();
        if(mapping.groupId()==null && mapping.line().startsWith("fs.unclassified."))return mapping.line();
        return "account:"+mapping.line();
    }
    private static EquityRow equityRow(String label,Map<String,BigDecimal> values,boolean summary){return new EquityRow(label,Map.copyOf(values),values.values().stream().reduce(ZERO,BigDecimal::add),summary);}
    private static BigDecimal sum(List<Balance>a,String type,boolean previous){return a.stream().filter(b->type.equals(b.type())).map(b->previous?b.previousClosing():b.closing()).reduce(ZERO,BigDecimal::add);}
    private static BigDecimal profit(List<Balance>a,boolean previous,boolean closing){return a.stream().filter(b->Set.of("INCOME","EXPENSE").contains(b.type())).map(b->closing?(previous?b.previousClosing():b.closing()):(previous?b.previousMovement():b.movement())).reduce(ZERO,BigDecimal::add).negate();}
    private static boolean incomeTaxAccount(Balance account) {
        return "EXPENSE".equals(account.type()) && account.mapping()!=null && Boolean.TRUE.equals(account.mapping().incomeTaxExpense());
    }
    private static BigDecimal taxExpense(List<Balance> accounts,boolean previous) {
        BigDecimal expense=null;
        for(var account:accounts) {
            var debit=previous?account.previousDebit():account.debit();
            var credit=previous?account.previousCredit():account.credit();
            if(debit.signum()!=0 || credit.signum()!=0)
                expense=(expense==null?ZERO:expense).add(debit).subtract(credit);
        }
        return expense;
    }
    private static ArrayList<Row> group(List<Balance> accounts,boolean income){
        var groups=new LinkedHashMap<String,List<Balance>>();
        for(var a:accounts)if(income==Set.of("INCOME","EXPENSE").contains(a.type())){
            String section=a.mapping()==null?(income?a.type():"UNCLASSIFIED"):a.mapping().section();
            String label=a.mapping()==null?a.name():a.mapping().line();
            groups.computeIfAbsent(section+"\u001f"+(a.mapping()!=null && a.mapping().groupId()!=null?a.mapping().groupId():label),k->new ArrayList<>()).add(a);
        }
        var result=new ArrayList<Row>();int n=0;
        for(var values:groups.values()){
            var first=values.getFirst();var m=first.mapping();String section=m==null?(income?first.type():"UNCLASSIFIED"):m.section();
            BigDecimal current=ZERO,previous=ZERO;
            for(var a:values){int sign=Set.of("LIABILITY","EQUITY","INCOME").contains(a.type())?-1:1;current=current.add((income?a.movement():a.closing()).multiply(BigDecimal.valueOf(sign)));previous=previous.add((income?a.previousMovement():a.previousClosing()).multiply(BigDecimal.valueOf(sign)));}
            if(current.signum()==0 && previous.signum()==0)continue;
            int note=values.stream().map(a->a.mapping()==null?0:a.mapping().note()).distinct().count()==1 && m!=null?m.note():0;
            result.add(new Row("line-"+(++n),m!=null && m.groupCode()!=null?m.groupCode():"",m==null?first.name():m.line(),note,section,values.stream().map(Balance::id).toList(),current,previous,false));
        }
        return result;
    }
    private static List<Row> cash(List<Balance> accounts,List<Cash> lines,Parameters p,List<Check> checks){
        var byAccount=new HashMap<UUID,Balance>();accounts.forEach(a->byAccount.put(a.id(),a));
        var moneyAccounts=new HashSet<UUID>();for(var account:accounts)if(account.money())moneyAccounts.add(account.id());
        var journals=new LinkedHashMap<UUID,List<Cash>>();lines.forEach(l->journals.computeIfAbsent(l.journalId(),k->new ArrayList<>()).add(l));
        var values=new LinkedHashMap<String,BigDecimal[]>();var sources=new LinkedHashMap<String,Set<UUID>>();var labels=new HashMap<String,String>();
        var operatingCash=new HashMap<UUID,BigDecimal[]>();
        boolean ambiguous=false,unmapped=false;
        for(var journal:journals.values()){
            BigDecimal money=journal.stream().filter(l->moneyAccounts.contains(l.accountId())).map(Cash::signed).reduce(ZERO,BigDecimal::add);
            var others=journal.stream().filter(l->!moneyAccounts.contains(l.accountId())&&l.signed().signum()!=0).toList();
            BigDecimal balance=others.stream().map(Cash::signed).reduce(money,BigDecimal::add);
            if(others.isEmpty()&&balance.signum()==0)continue; // Transfer within cash and cash equivalents.
            boolean mixed=money.signum()==0||others.stream().anyMatch(l->l.signed().signum()==money.signum());
            if(balance.signum()!=0||mixed){
                var sections=others.stream().map(l->cashSection(byAccount.get(l.accountId()))).distinct().toList();
                boolean canClassify=balance.signum()==0&&sections.size()==1;
                String section=canClassify?sections.getFirst():"UNCLASSIFIED";
                ambiguous|=!canClassify;
                unmapped|=sections.contains("UNCLASSIFIED");
                String label=canClassify?"fs.cashCompound":"fs.cashPendingAllocation";
                String key=section+"\u001f"+label;
                labels.put(key,label);
                var ids=sources.computeIfAbsent(key,k->new LinkedHashSet<>());
                (others.isEmpty()?journal:others).forEach(line->ids.add(line.accountId()));
                addCash(values.computeIfAbsent(key,k->new BigDecimal[]{ZERO,ZERO}),journal.getFirst().date(),money,p);
                continue;
            }
            for(var line:others){
                var account=byAccount.get(line.accountId());
                var mapping=account==null?null:account.mapping();
                String section=cashSection(account);
                if("OPERATING".equals(section)){
                    addCash(operatingCash.computeIfAbsent(line.accountId(),k->new BigDecimal[]{ZERO,ZERO}),line.date(),line.signed().negate(),p);
                    continue;
                }
                unmapped|="UNCLASSIFIED".equals(section);
                String label=mapping==null?(account==null?"fs.unclassified":account.name()):mapping.line();
                String key=section+"\u001f"+(mapping!=null&&mapping.groupId()!=null?mapping.groupId():label);
                labels.put(key,label);
                sources.computeIfAbsent(key,k->new LinkedHashSet<>()).add(line.accountId());
                addCash(values.computeIfAbsent(key,k->new BigDecimal[]{ZERO,ZERO}),line.date(),line.signed().negate(),p);
            }
        }
        if(ambiguous)checks.add(new Check("cashAllocation",null));
        if(unmapped)checks.add(new Check("cashMappings",null));
        var result=new ArrayList<>(indirectOperating(accounts,operatingCash));
        int n=0;
        for(var entry:values.entrySet()){
            var amounts=entry.getValue();
            String label=labels.get(entry.getKey());
            if(amounts[0].signum()==0&&amounts[1].signum()==0&&!"fs.cashPendingAllocation".equals(label))continue;
            String section=entry.getKey().split("\\u001f",2)[0];
            result.add(new Row("cash-"+(++n),"",label,0,section,List.copyOf(sources.get(entry.getKey())),amounts[0],amounts[1],false));
        }
        BigDecimal displayed=result.stream().map(Row::current).reduce(ZERO,BigDecimal::add);
        BigDecimal previousDisplayed=result.stream().map(Row::previous).reduce(ZERO,BigDecimal::add);
        BigDecimal opening=ZERO,closing=ZERO,previousOpening=ZERO,previousClosing=ZERO;
        for(var a:accounts)if(a.money()){
            opening=opening.add(a.opening());closing=closing.add(a.closing());
            previousOpening=previousOpening.add(a.previousOpening());previousClosing=previousClosing.add(a.previousClosing());
        }
        BigDecimal movement=closing.subtract(opening),previousMovement=previousClosing.subtract(previousOpening);
        BigDecimal difference=movement.subtract(displayed),previousDifference=previousMovement.subtract(previousDisplayed);
        if(difference.signum()!=0||previousDifference.signum()!=0)
            result.add(new Row("cashDifference","","fs.cashDifference",0,"UNCLASSIFIED",List.of(),difference,previousDifference,false));
        result.add(new Row("cashMovement","","fs.cashMovement",0,"TOTAL",List.of(),movement,previousMovement,true));
        result.add(new Row("cashOpening","","fs.cashOpening",0,"TOTAL",List.of(),opening,previousOpening,false));
        result.add(new Row("cashClosing","","fs.cashClosing",0,"TOTAL",List.of(),closing,previousClosing,true));
        difference(checks,"cash",difference.negate());difference(checks,"previousCash",previousDifference.negate());
        return result;
    }
    private static String cashSection(Balance account){
        var mapping=account==null?null:account.mapping();
        return mapping!=null&&Set.of("OPERATING","INVESTING","FINANCING").contains(mapping.cashSection())
            ?mapping.cashSection():"UNCLASSIFIED";
    }
    private static void addCash(BigDecimal[] amounts,java.time.LocalDate date,BigDecimal amount,Parameters p){
        if(!date.isBefore(p.from())&&!date.isAfter(p.through()))amounts[0]=amounts[0].add(amount);
        if(!date.isBefore(p.previousFrom())&&!date.isAfter(p.previousThrough()))amounts[1]=amounts[1].add(amount);
    }
    private static List<Row> indirectOperating(List<Balance> accounts,Map<UUID,BigDecimal[]> operatingCash){
        var result=new ArrayList<Row>();
        result.add(new Row("cashSurplus","","fs.surplus",0,"OPERATING",List.of(),profit(accounts,false,false),profit(accounts,true,false),false));
        var groups=new LinkedHashMap<String,List<Balance>>();
        for(boolean income:List.of(true,false))for(var a:accounts){
            if(a.money()||income!=Set.of("INCOME","EXPENSE").contains(a.type()))continue;
            if(!income&&!operatingCash.containsKey(a.id()))continue;
            var m=a.mapping();String family=m!=null&&m.groupId()!=null?m.groupId().toString():a.id().toString();
            groups.computeIfAbsent((income?"cashAdjustment-":"cashOperatingBalance-")+a.type()+"-"+family,k->new ArrayList<>()).add(a);
        }
        for(var entry:groups.entrySet()){
            BigDecimal current=ZERO,previous=ZERO;var members=entry.getValue();var first=members.getFirst();
            boolean income=Set.of("INCOME","EXPENSE").contains(first.type());
            for(var a:members){
                var cash=operatingCash.getOrDefault(a.id(),new BigDecimal[]{ZERO,ZERO});
                // Signed P&L movements reverse accrual/noncash recognition. Operating cash settled
                // directly against those accounts cancels the reversal. Balance-sheet cash legs
                // are included separately, once; write-offs, provisions and internal top-ups are
                // not fabricated as collections/disbursements from raw opening/closing deltas.
                current=current.add(cash[0]).add(income?a.movement():ZERO);
                previous=previous.add(cash[1]).add(income?a.previousMovement():ZERO);
            }
            if(current.signum()==0&&previous.signum()==0)continue;
            var m=first.mapping();String label=m==null?first.name():m.line();
            result.add(new Row(entry.getKey(),m==null||m.groupCode()==null?"":m.groupCode(),label,0,"OPERATING",members.stream().map(Balance::id).toList(),current,previous,false));
        }
        return result;
    }
    private static void difference(List<Check> checks,String key,BigDecimal value){if(value.signum()!=0)checks.add(new Check(key,value));}
}
