package com.sacco.mvp.accounting.bankdisbursement.service;

import com.sacco.mvp.accounting.bankdisbursement.dto.BankDisbursements.*;
import com.sacco.mvp.accounting.reports.AccountingPdfDocument;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.*;
import java.io.*;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.springframework.context.MessageSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

@Service @RequiredArgsConstructor
public class BankDisbursementPdf {
    private final BankDisbursementService reports;
    private final ReportExportLimiter limiter;
    private final MessageSource messages;
    private final AuditService audit;
    private String label(String key,Locale locale){return messages.getMessage("bankRecon."+key,null,locale);}
    public byte[] build(AppUserPrincipal a,Filter f,UUID id,Locale locale){
        reports.authorizeExport(a);
        return limiter.run(()->{
            var rows=id==null?reports.export(a,f):List.of(reports.transfer(a,id,f.cutoff()));
            var money=NumberFormat.getNumberInstance(locale);money.setMinimumFractionDigits(2);money.setMaximumFractionDigits(2);
            var context=new ArrayList<String>();
            context.add(reports.scopeLabel(a)+" | TZS");
            if(id==null){
                context.add(ApplicationTimestamps.date(f.from())+" — "+ApplicationTimestamps.date(f.through()));
                context.add(label("account",locale)+" · "+(f.accountId()==null?label("allAccounts",locale):reports.selectedAccount(a,f.accountId()).label()));
                if(!f.search().isBlank())context.add(label("searchReference",locale)+" · "+f.search());
            }
            context.add(label("cutoff",locale)+" "+ApplicationTimestamps.display(f.cutoff()));
            try(var doc=new PDDocument();var out=new ByteArrayOutputStream();var font=new ClassPathResource("report-fonts/NotoSans-Regular.ttf").getInputStream()){
                try(var sheet=new AccountingPdfDocument(doc,PDType0Font.load(doc,font),true,label("title",locale),context)){
                    sheet.text(label("basis",locale));
                    if(id==null){
                        sheet.columns(List.of("date","account","reference","batch","count","totalTzs").stream().map(k->label(k,locale)).toList(),
                            new float[]{.15f,.22f,.19f,.18f,.1f,.16f},new boolean[]{false,false,false,false,true,true});
                        for(var r:rows)sheet.row(List.of(ApplicationTimestamps.date(r.date()),r.account(),r.paymentReference(),
                            batch(r,locale),Integer.toString(r.count()),amount(r.total(),money)),false);
                        if(rows.isEmpty())sheet.text(label("empty",locale));
                        var totals=Totals.of(rows);
                        sheet.row(List.of(label("reportTotal",locale),"","","",Long.toString(totals.vouchers()),amount(totals.payout(),money)),true);
                    }else{
                        var r=rows.getFirst();
                        sheet.text(label("reference",locale)+" · "+r.paymentReference()+"    |    "+label("date",locale)+" · "+ApplicationTimestamps.date(r.date()));
                        sheet.text(label("account",locale)+" · "+r.account()+"    |    "+label("batch",locale)+" · "+batch(r,locale));
                        sheet.columns(List.of("voucher","loan","client","amountTzs").stream().map(k->label(k,locale)).toList(),
                            new float[]{.23f,.21f,.33f,.23f},new boolean[]{false,false,false,true});
                        var vouchers=reports.exportDetails(a,r,f.cutoff());
                        for(var v:vouchers)sheet.row(List.of(v.number()+(v.reversed()?" · "+label("reversed",locale):""),
                            v.loan(),Objects.toString(v.client(),"—"),amount(v.amount(),money)),false);
                        if(vouchers.isEmpty())sheet.text(label("noVouchers",locale));
                        sheet.row(List.of(label("batchTotal",locale),"","",amount(r.total(),money)),true);
                    }
                }
                doc.save(out);
                audit.log("BANK_DISBURSEMENT_REPORT",id,"EXPORT",a.getMemberId(),null,Map.of("saccoId",a.getSaccoId(),"stationId",a.getStationId(),
                    "from",f.from(),"through",f.through(),"cutoff",f.cutoff(),"rows",rows.size()));
                return out.toByteArray();
            }catch(IOException e){throw new UncheckedIOException(e);}
        });
    }
    private String batch(Summary row,Locale locale){
        return (row.historical()?label("historical",locale):row.batchReference())+(row.reversed()?" · "+label("review",locale):"");
    }
    private static String amount(BigDecimal value,NumberFormat format){return value==null?"—":format.format(value);}
}
