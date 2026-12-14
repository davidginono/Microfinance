package com.sacco.mvp.accounting.migration.service;

import com.sacco.mvp.accounting.migration.dto.MigrationData.*;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.util.*;

@Component
public class BranchMigrationWorkbook {
    static final int HEAD=4, FIRST=5, LOANS=500, DUES=4000, FEES=1500, VOUCHERS=4000;
    static final String FORMAT="MF-BRANCH-2";
    static final String[] LOAN_FIELDS={"Workbook loan no.","Loan model","Registered client","Registered group","Product","Disbursed on",
        "Last due date","Original principal","Contract rate","Rate period","Interest method","Frequency","Contract state","History coverage",
        "Principal at cutoff","Interest due at cutoff","Charges due at cutoff","Principal account","Interest account","Charge accounts"};
    static final String[] DUE_FIELDS={"Workbook loan no.","Instalment no.","Due date","Contract principal","Contract interest","Principal unpaid","Interest unpaid"};
    static final String[] CHARGE_FIELDS={"Workbook loan no.","Charge type","Assessed on","Due date","Assessed amount","Unpaid at cutoff"};
    static final String[] VOUCHER_FIELDS={"Row","Voucher type","Voucher date","Description","Voucher party","Cash or bank account","Voucher total",
        "Line kind","Ordinary account","Workbook loan no.","Instalment no.","Charge type","Charge due date","Principal paid","Interest paid","Line amount"};
    static final String[] OPEN_FIELDS={"Account code","Account name","Account type","Debit (TZS)","Credit (TZS)"};

    public byte[] write(Catalog catalog,LocalDate cutoff,UUID ticket,boolean sw) {
        try(var book=new XSSFWorkbook();var out=new ByteArrayOutputStream()) {
            var styles=new Styles(book);
            var start=book.createSheet("Start");
            start.setColumnWidth(0,42*256); start.setColumnWidth(1,105*256);
            String[][] guide={{"Format",FORMAT},{"Institution",catalog.institutionName()},{"Branch",catalog.branchName()},
                {sw?"Taarifa za zamani hadi":"Old records through",cutoff.toString()},
                {sw?"Siku ya kwanza":"First live day",cutoff.plusDays(1).toString()},{"Currency","TZS"},{"Workbook",ticket.toString()},
                {"Loans",sw?"Chagua mteja au kikundi na bidhaa. Weka masharti ya mkataba wa zamani.":"Select a client or group and product. Enter the original contract terms."},
                {"Instalments",sw?"Weka ratiba ya awali. Kwa historia kamili mfumo huhesabu salio.":"Enter the original schedule. For complete history the system calculates unpaid amounts."},
                {"Vouchers",sw?"Chagua aina ya vocha kwenye mstari mpya. Weka mistari yake chini.":"Choose a voucher type to start a new voucher. Place its lines directly below."},
                {"Opening balances",sw?"Weka salio la vitabu vya zamani ili kulinganisha.":"Enter independent closing figures from the old books for comparison."}};
            for(int i=0;i<guide.length;i++) {
                Row row=start.createRow(i); row.setHeightInPoints(26);
                value(row,0,guide[i][0],styles.header);value(row,1,guide[i][1],styles.derived);
            }
            var loans=sheet(book,styles,"Loans",LOAN_FIELDS,LOANS);
            var dues=sheet(book,styles,"Instalments",DUE_FIELDS,DUES);
            var fees=sheet(book,styles,"Charges",CHARGE_FIELDS,FEES);
            var vouchers=sheet(book,styles,"Vouchers",VOUCHER_FIELDS,VOUCHERS);
            var eligible=catalog.accounts().stream().filter(Account::opening).toList();
            var opening=sheet(book,styles,"Opening balances",OPEN_FIELDS,eligible.size());
            var lists=sheet(book,styles,"Choices",new String[]{"Registered client","Registered group","Product","Principal account","Interest account","Charge accounts","Cash or bank account","Ordinary account","Voucher party"},0);
            List<String> clients=catalog.clients().stream().map(Choice::label).toList();
            List<String> groups=catalog.groups().stream().map(Choice::label).toList();
            var parties=new ArrayList<>(clients);parties.addAll(groups);
            lookup(book,lists,0,"Clients",clients,styles);
            lookup(book,lists,1,"Groups",groups,styles);
            lookup(book,lists,2,"Products",catalog.products().stream().map(p->p.choice().label()).toList(),styles);
            for(int i=0;i<catalog.products().size();i++){
                var p=catalog.products().get(i);var row=lists.getRow(FIRST+i);
                value(row,3,p.principal().label(),styles.derived);value(row,4,p.interest().label(),styles.derived);value(row,5,p.charges(),styles.derived);
            }
            lookup(book,lists,6,"MoneyAccounts",catalog.accounts().stream().filter(BranchMigrationWorkbook::money).map(a->a.choice().label()).toList(),styles);
            lookup(book,lists,7,"OrdinaryAccounts",catalog.accounts().stream().filter(Account::ordinary).map(a->a.choice().label()).toList(),styles);
            lookup(book,lists,8,"Parties",parties,styles);
            for(int n=FIRST;n<=lists.getLastRowNum();n++){
                Row row=lists.getRow(n);
                for(int c=0;c<9;c++)if(row.getCell(c)==null)row.createCell(c).setCellStyle(styles.derived);
            }
            name(book,"LoanNumbers","Loans!$A$6:$A$"+(FIRST+LOANS));
            pick(loans,2,LOANS,"Clients");pick(loans,3,LOANS,"Groups");pick(loans,4,LOANS,"Products");
            pick(loans,9,LOANS,"Month","Week","Year");pick(loans,10,LOANS,"Flat","Reducing balance");
            pick(loans,11,LOANS,"Monthly","Weekly","Biweekly");pick(loans,12,LOANS,"Active","Settled");
            pick(loans,13,LOANS,"From disbursement","Cutoff only");
            String productCells="Choices!$C$6:$F$"+(FIRST+Math.max(1,catalog.products().size()));
            for(int i=0;i<LOANS;i++) {
                Row row=loans.getRow(FIRST+i);int n=row.getRowNum()+1;
                formula(row,0,loanNumberFormula(n),styles.derived);
                formula(row,1,"IF(C"+n+"=\"\",IF(D"+n+"=\"\",\"\",\"Shared group\"),IF(D"+n+"=\"\",\"Individual\",\"Group member\"))",styles.derived);
                for(int col=17;col<20;col++)
                    formula(row,col,"IF(E"+n+"=\"\",\"\",IFERROR(VLOOKUP(E"+n+","+productCells+","+(col-15)+",FALSE)&\"\",\"\"))",styles.derived);
            }
            pick(dues,0,DUES,"LoanNumbers");pick(fees,0,FEES,"LoanNumbers");
            pick(fees,1,FEES,"Application","Processing","Insurance");
            pick(vouchers,1,VOUCHERS,"Receipt","Payment","Journal");pick(vouchers,4,VOUCHERS,"Parties");pick(vouchers,5,VOUCHERS,"MoneyAccounts");
            pick(vouchers,7,VOUCHERS,"Loan allocation","Charge","Ordinary","Debit","Credit");pick(vouchers,8,VOUCHERS,"OrdinaryAccounts");
            pick(vouchers,9,VOUCHERS,"LoanNumbers");pick(vouchers,11,VOUCHERS,"Application","Processing","Insurance");
            for(int i=0;i<VOUCHERS;i++) {
                Row row=vouchers.getRow(FIRST+i);int n=row.getRowNum()+1;
                formula(row,0,"IF(B"+n+"<>\"\",\"Voucher\",IF(H"+n+"<>\"\",\"Line\",\"\"))",styles.derived);
            }
            for(int i=0;i<eligible.size();i++) {
                var a=eligible.get(i);Row row=opening.getRow(FIRST+i);
                value(row,0,a.choice().code(),styles.derived);value(row,1,a.choice().name(),styles.derived);value(row,2,a.type(),styles.derived);
            }
            setFormats(loans,styles.text,0);setFormats(dues,styles.text,0);setFormats(fees,styles.text,0);setFormats(vouchers,styles.text,9);
            setFormats(loans,styles.date,5,6);setFormats(dues,styles.date,2);setFormats(fees,styles.date,2,3);setFormats(vouchers,styles.date,2,12);
            setFormats(loans,styles.amount,7,14,15,16);setFormats(loans,styles.rate,8);setFormats(dues,styles.amount,3,4,5,6);
            setFormats(fees,styles.amount,4,5);setFormats(vouchers,styles.amount,6,13,14,15);setFormats(opening,styles.amount,3,4);
            String[] notes=sw?new String[]{"Chagua mteja au kikundi. Akaunti hujazwa ukichagua bidhaa.","Weka tarehe na kiasi. Namba ya awamu inaweza kujazwa kwa mpangilio.",
                "Weka tozo zilizokubaliwa tu.","Chagua aina ya vocha au aina ya mstari. Jumla inaweza kuhesabiwa.","Weka kiasi cha kila akaunti kutoka kwenye vitabu vya zamani."}
                :new String[]{"Select a client or group. The product supplies its accounts. The last due date can be left blank.",
                "Enter each due date and amount. Leave the instalment number blank to number in loan order.",
                "Enter assessed charges only. With complete history, unpaid amounts can be left blank.",
                "Select a voucher type or a line kind. Leave the header total blank to use the line total.",
                "Enter the independent closing debit or credit from the old books."};
            for(int i=0;i<notes.length;i++){
                Sheet s=book.getSheetAt(i+1);Row row=s.createRow(2);row.setHeightInPoints(24);
                value(row,0,notes[i],styles.derived);
                s.addMergedRegion(new CellRangeAddress(2,2,0,s.getRow(HEAD).getLastCellNum()-1));
            }
            String[] titles=sw?new String[]{"Jumla ya debiti (TZS)","Jumla ya krediti (TZS)","Tofauti (TZS)"}:
                new String[]{"Opening debits (TZS)","Opening credits (TZS)","Difference (TZS)"};
            for(int i=0;i<titles.length;i++){
                int index=guide.length+i;Row row=start.createRow(index);row.setHeightInPoints(24);
                value(row,0,titles[i],styles.header);row.createCell(1);
                String column=i==0?"D":"E";
                String expression=i==2?"B"+(guide.length+1)+"-B"+(guide.length+2):
                    "SUM('Opening balances'!"+column+"6:"+column+(FIRST+Math.max(1,eligible.size()))+")";
                formula(row,1,expression,styles.amount);
            }
            book.setForceFormulaRecalculation(true);book.write(out);return out.toByteArray();
        } catch(IOException e) {throw new IllegalStateException("Workbook generation failed",e);}
    }
    static boolean money(Account a){return a.ordinary() && "ASSET".equals(a.type()) && Set.of("CASH","BANK","MOBILE_MONEY").contains(a.purpose());}
    static String loanNumberFormula(int n) {
        return "IF(COUNTA(C"+n+":D"+n+")=0,\"\",\"L-\"&TEXT(ROW()-5,\"000\"))";
    }
    private static Sheet sheet(XSSFWorkbook book,Styles styles,String name,String[] labels,int count) {
        var sheet=book.createSheet(name);sheet.setDisplayGridlines(true);sheet.createFreezePane(labels.length>6?1:0,FIRST);
        Row title=sheet.createRow(0);title.setHeightInPoints(26);value(title,0,name,styles.header);
        sheet.addMergedRegion(new CellRangeAddress(0,0,0,labels.length-1));
        Row head=sheet.createRow(HEAD);head.setHeightInPoints(32);
        for(int c=0;c<labels.length;c++){
            value(head,c,labels[c],styles.header);
            sheet.setColumnWidth(c,256*Math.max(20,Math.min(42,labels[c].length()+10)));
        }
        for(int i=0;i<count;i++){
            Row row=sheet.createRow(FIRST+i);row.setHeightInPoints(20);
            for(int c=0;c<labels.length;c++)row.createCell(c).setCellStyle(styles.input);
        }
        return sheet;
    }
    private static void value(Row r,int c,String text,CellStyle style){Cell cell=r.getCell(c,Row.MissingCellPolicy.CREATE_NULL_AS_BLANK);cell.setCellValue(text);cell.setCellStyle(style);}
    private static void formula(Row r,int c,String expr,CellStyle style){Cell cell=r.getCell(c);cell.setCellFormula(expr);cell.setCellStyle(style);}
    private static void setFormats(Sheet s,CellStyle style,int... cols){for(int i=FIRST;i<=s.getLastRowNum();i++)for(int c:cols)s.getRow(i).getCell(c).setCellStyle(style);}
    private static void name(XSSFWorkbook w,String label,String ref){var n=w.createName();n.setNameName(label);n.setRefersToFormula(ref);}
    private static void lookup(XSSFWorkbook w,Sheet s,int col,String name,List<String> items,Styles styles){
        for(int i=0;i<items.size();i++){
            int index=FIRST+i;Row row=s.getRow(index);if(row==null)row=s.createRow(index);
            value(row,col,items.get(i),styles.derived);
        }
        String letter=CellReference.convertNumToColString(col);
        name(w,name,"Choices!$"+letter+"$6:$"+letter+"$"+(FIRST+Math.max(1,items.size())));
    }
    private static void pick(Sheet s,int col,int count,String... values){
        var helper=s.getDataValidationHelper();var rule=values.length==1?helper.createFormulaListConstraint(values[0]):helper.createExplicitListConstraint(values);
        var v=helper.createValidation(rule,new CellRangeAddressList(FIRST,FIRST+count-1,col,col));
        v.setShowErrorBox(true);v.setEmptyCellAllowed(true);s.addValidationData(v);
    }
    private static class Styles {
        final CellStyle input,header,derived,amount,rate,date,text;
        Styles(XSSFWorkbook book){
            input=book.createCellStyle();input.setVerticalAlignment(VerticalAlignment.CENTER);
            input.setBorderLeft(BorderStyle.THIN);input.setBorderRight(BorderStyle.THIN);input.setBorderTop(BorderStyle.THIN);input.setBorderBottom(BorderStyle.THIN);
            short grey=IndexedColors.GREY_40_PERCENT.getIndex();
            input.setLeftBorderColor(grey);input.setRightBorderColor(grey);input.setTopBorderColor(grey);input.setBottomBorderColor(grey);
            derived=book.createCellStyle();derived.cloneStyleFrom(input);derived.setFillForegroundColor(IndexedColors.LIGHT_TURQUOISE.getIndex());derived.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            header=book.createCellStyle();header.cloneStyleFrom(input);header.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());header.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            var f=book.createFont();f.setBold(true);f.setColor(IndexedColors.WHITE.getIndex());header.setFont(f);header.setWrapText(true);
            amount=format(book,"#,##0.00");rate=format(book,"0.00%");date=format(book,"yyyy-mm-dd");text=format(book,"@");
        }
        private CellStyle format(XSSFWorkbook book,String code){var s=book.createCellStyle();s.cloneStyleFrom(input);s.setDataFormat(book.createDataFormat().getFormat(code));return s;}
    }
}
