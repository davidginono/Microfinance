package com.sacco.mvp.accounting.migration.service;

import com.sacco.mvp.accounting.dto.OpeningBalanceDtos.RowForm;
import com.sacco.mvp.accounting.migration.dto.MigrationData.*;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.*;
import org.springframework.stereotype.Component;
import java.io.*;
import java.math.*;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;
import java.util.zip.ZipInputStream;
import static com.sacco.mvp.accounting.migration.service.BranchMigrationWorkbook.*;

/** Only literal input cells are read. Workbook totals, displayed mappings and cached formula values have no authority. */
@Component
public class BranchMigrationReader {
    static final BigDecimal ZERO=BigDecimal.ZERO;
    static final int MAX_BYTES=5*1024*1024;
    public static class Invalid extends IllegalArgumentException {
        public final String sheet;
        public final int row;
        public final String field;
        public String expected,entered;
        Invalid(String sheet,int row,String field,String code){super("migration.error."+code);this.sheet=sheet;this.row=row;this.field=field;}
    }
    public Preview read(byte[] bytes,Catalog catalog,UUID ticket,LocalDate cutoff) {
        checkPackage(bytes);
        try(var book=new XSSFWorkbook(new ByteArrayInputStream(bytes))){
            if(book.getNumberOfSheets()!=7 || book.isDate1904() || book.isMacroEnabled() || !book.getExternalLinksTable().isEmpty())throw invalid("format");
            Sheet start=book.getSheet("Start");
            if(start==null)throw invalid("format");
            String format=text(start.getRow(0),1);
            boolean legacy="MF-BRANCH-2".equals(format);
            if(!legacy && !FORMAT.equals(format))throw invalid("format");
            if(!ticket.toString().equals(text(start.getRow(6),1))
                || !cutoff.toString().equals(text(start.getRow(3),1)))throw invalid("scope");
            return new Parse(catalog,cutoff).read(book,legacy);
        }catch(Invalid e){throw e;}catch(IOException|RuntimeException e){throw invalid("format");}
    }
    private static void checkPackage(byte[] bytes){
        if(bytes.length<4 || bytes.length>MAX_BYTES)throw invalid("size");
        try(var zip=new ZipInputStream(new ByteArrayInputStream(bytes))){
            int entries=0,total=0;byte[] buffer=new byte[8192];
            for(var e=zip.getNextEntry();e!=null;e=zip.getNextEntry()){
                String path=e.getName().toLowerCase(Locale.ROOT);
                if(++entries>180 || path.endsWith(".bin") || path.startsWith("xl/externallinks/") || path.startsWith("xl/embeddings/") || path.startsWith("xl/activex/"))throw invalid("format");
                for(int n;(n=zip.read(buffer))!=-1;){total+=n;if(total>32*1024*1024)throw invalid("size");}
            }
            if(entries==0)throw invalid("format");
        }catch(IOException e){throw invalid("format");}
    }
    private static Invalid invalid(String code){return new Invalid("Start",1,"",code);}
    private static Invalid error(Row r,int c,String code){
        Row head=r.getSheet().getRow(HEAD);
        return new Invalid(r.getSheet().getSheetName(),r.getRowNum()+1,head==null?"":head.getCell(c).getStringCellValue(),code);
    }
    private static class Parse {
        final LocalDate cutoff;
        final Map<String,Choice> clients,groups;
        final Map<String,Product> products;
        final Map<String,Account> accounts,accountCodes;
        final Map<String,Row> loanRows=new LinkedHashMap<>();
        final Map<Integer,List<Instalment>> schedule=new HashMap<>();
        final Map<Integer,List<Charge>> fees=new HashMap<>();
        final Map<DueKey,Splits> repayments=new HashMap<>();
        final Map<ChargeKey,BigDecimal> collections=new HashMap<>();
        final Map<Integer,Choice> borrowers=new HashMap<>();
        final Set<DueKey> usedInstalments=new HashSet<>();
        final Set<ChargeKey> assessed=new HashSet<>();
        Parse(Catalog c,LocalDate cutoff){
            this.cutoff=cutoff;clients=index(c.clients(),Choice::label);groups=index(c.groups(),Choice::label);
            products=index(c.products(),p->p.choice().label());accounts=index(c.accounts(),a->a.choice().label());accountCodes=index(c.accounts(),a->a.choice().code());
        }
        Preview read(XSSFWorkbook b,boolean legacy) {
            var sources=rows(b,"Loans",LOAN_FIELDS,LOANS,Set.of(1,17,18,19));
            for(Row r:sources){
                Cell number=r.getCell(0);
                String key=number!=null && number.getCellType()==CellType.FORMULA
                    ? String.format(Locale.ROOT,"L-%03d",r.getRowNum()-FIRST+1) : req(r,0);
                if(loanRows.putIfAbsent(key,r)!=null)throw error(r,0,"duplicate");
                var client=choice(r,2,clients,false);var group=choice(r,3,groups,false);
                if(client==null && group==null)throw error(r,2,"choice");
                borrowers.put(r.getRowNum()+1,client==null?group:client);
            }
            String sheet=legacy?"Vouchers":TRANSACTIONS;
            String[] fields=TRANSACTION_FIELDS.clone();
            if(legacy)fields[0]="Row";
            var vouchers=readVouchers(rows(b,sheet,fields,VOUCHERS,legacy?Set.of(0):Set.of()),legacy);
            readSchedule(rows(b,"Instalments",DUE_FIELDS,DUES,Set.of()));
            readCharges(rows(b,"Charges",CHARGE_FIELDS,FEES,Set.of()));
            if(!usedInstalments.containsAll(repayments.keySet()) || !assessed.containsAll(collections.keySet()))
                throw new Invalid(sheet,FIRST+1,"Workbook loan no.","allocation");
            var loans=loanRows.values().stream().map(this::loan).toList();
            var openingRows=rows(b,"Opening balances",OPEN_FIELDS,
                com.sacco.mvp.accounting.migration.repository.BranchMigrationRepository.MAX_CHOICES,Set.of(0,1,2));
            return new Preview(cutoff,loans,vouchers,openings(openingRows,loans));
        }
        private Loan loan(Row r){
            int nr=r.getRowNum()+1;var inst=schedule.getOrDefault(nr,List.of());var charges=fees.getOrDefault(nr,List.of());
            if(inst.isEmpty())throw error(r,0,"schedule");
            var client=choice(r,2,clients,false);var group=choice(r,3,groups,false);var product=choice(r,4,products,true);
            LocalDate funded=day(r,5,true),last=day(r,6,false),finalDue=inst.getLast().due();
            if(funded.isAfter(cutoff)||!funded.isBefore(inst.getFirst().due())||last!=null&&!last.equals(finalDue))throw error(r,5,"date");
            BigDecimal original=amount(r,7,true),rate=decimal(r,8,true,8);
            String basis=option(r,9,"Month","Week","Year"),method=option(r,10,"Flat","Reducing balance"),frequency=option(r,11,"Weekly","Monthly","Biweekly");
            String state=option(r,12,"Active","Settled"),coverage=option(r,13,"From disbursement","Cutoff only");
            BigDecimal principal=amount(r,14,true),interest=amount(r,15,true),chargeAmount=amount(r,16,true);
            if(original.signum()<=0 || rate.compareTo(BigDecimal.TEN)>0 || principal.compareTo(original)>0)throw error(r,7,"amount");
            BigDecimal scheduled=sum(inst,Instalment::principal);
            if(scheduled.compareTo(original)>0 || coverage.equals("From disbursement") && scheduled.compareTo(original)!=0)throw error(r,7,"reconcile");
            same(r,14,principal,sum(inst,Instalment::unpaidPrincipal));
            same(r,15,interest,sum(inst.stream().filter(d->!d.due().isAfter(cutoff)).toList(),Instalment::unpaidInterest));
            same(r,16,chargeAmount,sum(charges.stream().filter(d->!d.due().isAfter(cutoff)).toList(),Charge::unpaid));
            if(state.equals("Settled") && principal.add(sum(inst,Instalment::unpaidInterest)).add(sum(charges,Charge::unpaid)).signum()!=0)throw error(r,12,"reconcile");
            for(var charge:charges){
                if(charge.unpaid().signum()>0)throw error(r,16,"unpaidCharge");
            }
            return new Loan(nr,client==null?null:client.id(),group==null?null:group.id(),product.choice().id(),
                client==null?group.label():client.label(),product.choice().name(),product.principal().id(),product.interest().id(),funded,finalDue,
                original,rate,basis,method,frequency,state,coverage,principal,interest,chargeAmount,inst,charges);
        }
        private void readSchedule(List<Row> rows){
            for(Row r:rows){
                Row loan=loanRef(r,0);int id=loan.getRowNum()+1;
                List<Instalment> list=schedule.computeIfAbsent(id,k->new ArrayList<>());
                Integer supplied=number(r,1,false);int seq=supplied==null?(list.isEmpty()?1:list.getLast().number()+1):supplied;
                LocalDate due=day(r,2,true);var key=new DueKey(id,seq);
                if(!usedInstalments.add(key) || !list.isEmpty() && (!due.isAfter(list.getLast().due())||seq<=list.getLast().number()))throw error(r,1,"schedule");
                var paid=repayments.getOrDefault(key,new Splits(ZERO,ZERO));
                var p=amount(r,3,true);var i=amount(r,4,true);
                list.add(new Instalment(seq,due,p,i,remaining(r,5,p,paid.p(),loan),remaining(r,6,i,paid.i(),loan)));
            }
        }
        private void readCharges(List<Row> rows){
            for(Row r:rows){
                Row l=loanRef(r,0);int id=l.getRowNum()+1;String kind=option(r,1,"Application","Processing","Insurance");
                LocalDate date=day(r,2,true),due=day(r,3,true);
                if(date.isAfter(cutoff)||due.isBefore(date))throw error(r,2,"date");
                var key=new ChargeKey(id,kind,due);if(!assessed.add(key))throw error(r,1,"duplicate");
                var assessedAmount=amount(r,4,true);
                var product=choice(l,4,products,true);
                String mapped=switch(kind){case "Application"->product.application();case "Processing"->product.processing();default->product.insurance();};
                if(mapped==null||!accounts.containsKey(mapped))throw error(r,1,"mapping");
                fees.computeIfAbsent(id,k->new ArrayList<>()).add(new Charge(kind,date,due,assessedAmount,
                    remaining(r,5,assessedAmount,collections.getOrDefault(key,ZERO),l),accounts.get(mapped).choice().id()));
            }
        }
        private BigDecimal remaining(Row r,int col,BigDecimal agreed,BigDecimal paid,Row loan){
            boolean full="From disbursement".equals(text(loan,13));
            BigDecimal entered=amount(r,col,!full),computed=agreed.subtract(paid);
            if(computed.signum()<0 || entered!=null && entered.compareTo(computed)>0)throw error(r,col,"allocation");
            if(full && entered!=null)same(r,col,entered,computed);
            return full?computed:entered;
        }
        private List<Voucher> readVouchers(List<Row> rows,boolean legacy){
            var result=new ArrayList<Voucher>();Row head=null;List<Line> lines=new ArrayList<>();
            for(Row r:rows){
                if(legacy ? !text(r,1).isEmpty() : isVoucherHeader(r)){
                    if(head!=null)result.add(voucher(head,lines));
                    empty(r,7,15);head=r;lines=new ArrayList<>();continue;
                }
                if(head==null)throw error(r,0,"block");
                empty(r,1,6);
                String kind=option(r,7,"Loan allocation","Charge","Ordinary","Debit","Credit");
                boolean allocation=kind.equals("Loan allocation"),charge=kind.equals("Charge");
                if(allocation||charge){
                    if(!"Receipt".equals(text(head,1)))throw error(r,7,"block");
                    empty(r,8,8);Row l=loanRef(r,9);int id=l.getRowNum()+1;
                    if(day(head,2,true).isBefore(day(l,5,true)))throw error(head,2,"date");
                    if(allocation){
                        empty(r,11,12);empty(r,15,15);int n=number(r,10,true);
                        BigDecimal p=Objects.requireNonNullElse(amount(r,13,false),ZERO);
                        BigDecimal i=Objects.requireNonNullElse(amount(r,14,false),ZERO);
                        repayments.merge(new DueKey(id,n),new Splits(p,i),(a,b)->new Splits(a.p().add(b.p()),a.i().add(b.i())));
                        lines.add(new Line(r.getRowNum()+1,kind,null,id,n,null,null,p,i,positive(r,13,p.add(i))));
                    }else{
                        empty(r,10,10);empty(r,13,14);String type=option(r,11,"Application","Processing","Insurance");
                        LocalDate due=day(r,12,true);var amt=positive(r,15,amount(r,15,true));
                        collections.merge(new ChargeKey(id,type,due),amt,BigDecimal::add);
                        lines.add(new Line(r.getRowNum()+1,kind,null,id,null,type,due,ZERO,ZERO,amt));
                    }
                }else{
                    empty(r,9,14);
                    if(kind.equals("Ordinary")=="Journal".equals(text(head,1)))throw error(r,7,"block");
                    var a=choice(r,8,accounts,true);if(!a.ordinary())throw error(r,8,"choice");
                    lines.add(new Line(r.getRowNum()+1,kind,a.choice().id(),null,null,null,null,ZERO,ZERO,positive(r,15,amount(r,15,true))));
                }
            }
            if(head!=null)result.add(voucher(head,lines));return result;
        }
        private Voucher voucher(Row r,List<Line> lines){
            if(lines.isEmpty())throw error(r,1,"block");
            String type=option(r,1,"Receipt","Payment","Journal");LocalDate d=day(r,2,true);
            if(d.isAfter(cutoff))throw error(r,2,"date");
            String desc=req(r,3);if(desc.length()>240)throw error(r,3,"format");
            String who=text(r,4);Choice party=clients.containsKey(who)?clients.get(who):groups.get(who);
            if(!who.isEmpty()&&party==null)throw error(r,4,"choice");
            var payers=lines.stream().map(Line::loanRow).filter(Objects::nonNull).map(borrowers::get).distinct().toList();
            if(payers.size()>1 || !payers.isEmpty() && party!=null && !party.equals(payers.getFirst()))throw error(r,4,"party");
            if(!payers.isEmpty() && party==null){
                party=payers.getFirst();
                who=party.label();
            }
            boolean journal=type.equals("Journal");var money=choice(r,5,accounts,!journal);
            if(money!=null && (journal||!BranchMigrationWorkbook.money(money)))throw error(r,5,"choice");
            BigDecimal total=sum(lines.stream().filter(l->!l.kind().equals("Credit")).toList(),Line::amount);
            if(journal)same(r,6,total,sum(lines.stream().filter(l->l.kind().equals("Credit")).toList(),Line::amount));
            var control=amount(r,6,false);if(control!=null)same(r,6,control,total);
            return new Voucher(r.getRowNum()+1,type.toUpperCase(Locale.ROOT),d,desc,party==null?null:party.id(),who,money==null?null:money.choice().id(),total,lines);
        }
        private List<RowForm> openings(List<Row> rows,List<Loan> loans){
            Map<UUID,BigDecimal> loanTotals=new HashMap<>();
            loans.forEach(l->loanTotals.merge(l.principalAccount(),l.outstanding(),BigDecimal::add));
            var result=new ArrayList<RowForm>();var seen=new HashSet<UUID>();BigDecimal dr=ZERO,cr=ZERO;
            for(Row r:rows){
                var a=choice(r,0,accountCodes,true);
                if(!a.opening()||!seen.add(a.choice().id()))throw error(r,0,"choice");
                BigDecimal debit=Objects.requireNonNullElse(amount(r,3,false),ZERO),credit=Objects.requireNonNullElse(amount(r,4,false),ZERO);
                if(debit.signum()==0 && credit.signum()==0)continue;
                if(debit.signum()>0&&credit.signum()>0)throw error(r,3,"amount");
                if(loanTotals.containsKey(a.choice().id()) || "LOAN_PRINCIPAL".equals(a.purpose()))
                    same(r,3,debit.subtract(credit),loanTotals.getOrDefault(a.choice().id(),ZERO));
                else if(Set.of("INTEREST_RECEIVABLE","FEE_RECEIVABLE","ALLOWANCE").contains(a.purpose()))
                    throw error(r,0,"control");
                loanTotals.remove(a.choice().id());dr=dr.add(debit);cr=cr.add(credit);
                result.add(new RowForm(a.choice().code(),debit.toPlainString(),credit.toPlainString()));
            }
            if(result.size()>com.sacco.mvp.accounting.dto.OpeningBalanceDtos.MAX_ROWS)throw invalid("size");
            if(loanTotals.values().stream().anyMatch(v->v.signum()!=0)||dr.signum()==0||dr.compareTo(cr)!=0)
                throw new Invalid("Opening balances",FIRST+1,"Debit (TZS)","reconcile");
            return result;
        }
        private Row loanRef(Row r,int col){Row l=loanRows.get(req(r,col));if(l==null)throw error(r,col,"choice");return l;}
    }
    private static boolean isVoucherHeader(Row row){
        Cell type=row.getCell(0);
        if(type!=null && type.getCellType()==CellType.STRING){
            switch(type.getStringCellValue()){
                case "Voucher": return true;
                case "Line": return false;
            }
        }
        throw invalidRowType(row);
    }
    private static Invalid invalidRowType(Row row){
        int number=row.getRowNum()+1;
        return new Invalid(TRANSACTIONS,number,"A"+number,"rowType");
    }
    private record DueKey(int loan,int n){}
    private record ChargeKey(int loan,String kind,LocalDate date){}
    private record Splits(BigDecimal p,BigDecimal i){}
    private static List<Row> rows(XSSFWorkbook b,String name,String[] labels,int max,Set<Integer> display){
        Sheet s=b.getSheet(name);if(s==null||s.getLastRowNum()>=FIRST+max||s.getRow(HEAD)==null)throw invalid("size");
        for(int i=0;i<labels.length;i++)if(!labels[i].equals(text(s.getRow(HEAD),i)))throw invalid("format");
        var result=new ArrayList<Row>();
        for(Row r:s){
            if(r.getRowNum()<FIRST)continue;
            boolean used=false;
            for(Cell c:r){
                if(display.contains(c.getColumnIndex()))continue;
                if(name.equals("Loans") && c.getColumnIndex()==0 && c.getCellType()==CellType.FORMULA
                    && loanNumberFormula(r.getRowNum()+1).equals(c.getCellFormula()))continue;
                if(c.getCellType()==CellType.BLANK || c.getCellType()==CellType.STRING&&c.getStringCellValue().isBlank())continue;
                if(c.getColumnIndex()>=labels.length)throw invalid("format");
                if(c.getCellType()==CellType.FORMULA){
                    if(TRANSACTIONS.equals(name) && c.getColumnIndex()==0)throw invalidRowType(r);
                    throw error(r,c.getColumnIndex(),"formula");
                }
                used=true;
            }
            if(used)result.add(r);
        }
        return result;
    }
    private static String text(Row r,int col){
        if(r==null)return "";Cell c=r.getCell(col);if(c==null||c.getCellType()==CellType.BLANK)return "";
        if(c.getCellType()!=CellType.STRING)throw error(r,col,"format");
        String value=c.getStringCellValue().strip();if(value.length()>512||value.chars().anyMatch(Character::isISOControl))throw error(r,col,"format");return value;
    }
    private static String req(Row r,int c){String s=text(r,c);if(s.isEmpty())throw error(r,c,"required");return s;}
    private static String option(Row r,int c,String... values){String s=req(r,c);if(!List.of(values).contains(s))throw error(r,c,"choice");return s;}
    private static <T>T choice(Row r,int c,Map<String,T> choices,boolean required){
        String input=text(r,c);if(!required&&input.isEmpty())return null;T v=choices.get(input);if(v==null)throw error(r,c,"choice");return v;
    }
    private static void empty(Row r,int a,int b){for(int i=a;i<=b;i++){Cell c=r.getCell(i);if(c!=null&&c.getCellType()!=CellType.BLANK && !(c.getCellType()==CellType.STRING&&c.getStringCellValue().isBlank()))throw error(r,i,"block");}}
    private static BigDecimal decimal(Row r,int col,boolean required,int places){
        Cell c=r.getCell(col);if(c==null || c.getCellType()==CellType.BLANK){if(required)throw error(r,col,"required");return null;}
        if(c.getCellType()!=CellType.NUMERIC)throw error(r,col,"amount");
        BigDecimal n=new BigDecimal(((XSSFCell)c).getRawValue()).stripTrailingZeros();
        if(n.scale()>places||n.signum()<0||n.compareTo(new BigDecimal("10000000000000000"))>=0)throw error(r,col,"amount");return n;
    }
    private static BigDecimal amount(Row r,int c,boolean required){return decimal(r,c,required,2);}
    private static Integer number(Row r,int c,boolean required){var v=decimal(r,c,required,0);if(v==null)return null;if(v.signum()<1||v.compareTo(BigDecimal.valueOf(DUES))>0)throw error(r,c,"schedule");return v.intValueExact();}
    private static BigDecimal positive(Row r,int col,BigDecimal n){if(n.signum()<=0)throw error(r,col,"amount");return n;}
    private static LocalDate day(Row r,int col,boolean required){
        Cell c=r.getCell(col);if(c==null||c.getCellType()==CellType.BLANK){if(required)throw error(r,col,"required");return null;}
        if(c.getCellType()==CellType.NUMERIC && DateUtil.isCellDateFormatted(c) && c.getNumericCellValue()==Math.rint(c.getNumericCellValue()))return c.getLocalDateTimeCellValue().toLocalDate();
        try{return LocalDate.parse(text(r,col));}catch(java.time.DateTimeException e){throw error(r,col,"date");}
    }
    private static void same(Row r,int c,BigDecimal entered,BigDecimal expected){
        if(entered.compareTo(expected)==0)return;
        var issue=error(r,c,"reconcile");
        issue.entered=entered.toPlainString();
        issue.expected=expected.toPlainString();
        throw issue;
    }
    private static <T>BigDecimal sum(List<T> values,Function<T,BigDecimal> amount){return values.stream().map(amount).reduce(ZERO,BigDecimal::add);}
    private static <T>Map<String,T> index(List<T> values,Function<T,String> key){var m=new HashMap<String,T>();for(var v:values)if(m.put(key.apply(v),v)!=null)throw invalid("duplicate");return m;}
}
