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
            var context=new ArrayList<>(List.of(a.getSaccoId()+" / "+a.getStationId()+" | TZS",f.from()+" — "+f.through(),
                label("cutoff",locale)+" "+ApplicationTimestamps.display(f.cutoff())));
            if(!f.search().isBlank())context.add(label("reference",locale)+" "+f.search());
            try(var doc=new PDDocument();var out=new ByteArrayOutputStream();var font=new ClassPathResource("report-fonts/NotoSans-Regular.ttf").getInputStream()){
                try(var sheet=new AccountingPdfDocument(doc,PDType0Font.load(doc,font),true,label("title",locale),context)){
                    sheet.columns(List.of("date","account","batch","reference","count","total","status").stream().map(k->label(k,locale)).toList(),
                        new float[]{.10f,.18f,.24f,.14f,.08f,.13f,.13f},new boolean[]{false,false,false,false,true,true,false});
                    for(var r:rows)sheet.row(List.of(r.date().toString(),r.account(),r.batchReference(),r.historical()?"—":r.reference(),
                        Integer.toString(r.count()),amount(r.total(),money),label(r.status(),locale)),false);
                    if(rows.isEmpty())sheet.text(label("empty",locale));
                    if(id!=null){
                        var r=rows.getFirst();sheet.endTable();
                        if(r.historical())sheet.text(label("evidence",locale)+" "+r.evidence());
                        sheet.columns(List.of("voucher","date","loan","client","amount","reversal").stream().map(k->label(k,locale)).toList(),
                            new float[]{.2f,.14f,.16f,.21f,.15f,.14f},new boolean[]{false,false,false,false,true,false});
                        for(var v:reports.exportDetails(a,r,f.cutoff()))sheet.row(List.of(v.number(),v.date().toString(),v.loan(),Objects.toString(v.client(),"—"),
                            amount(v.amount(),money),v.reversed()?label("reversed",locale):"—"),false);
                    }
                }
                doc.save(out);
                audit.log("BANK_DISBURSEMENT_REPORT",id,"EXPORT",a.getMemberId(),null,Map.of("saccoId",a.getSaccoId(),"stationId",a.getStationId(),
                    "from",f.from(),"through",f.through(),"cutoff",f.cutoff(),"rows",rows.size()));
                return out.toByteArray();
            }catch(IOException e){throw new UncheckedIOException(e);}
        });
    }
    private static String amount(BigDecimal value,NumberFormat format){return value==null?"—":format.format(value);}
}
