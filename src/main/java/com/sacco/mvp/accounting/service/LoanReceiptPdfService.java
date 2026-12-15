package com.sacco.mvp.accounting.service;

import com.sacco.mvp.accounting.dto.VoucherDtos.LoanReceipt;
import com.sacco.mvp.accounting.loans.service.LoanRecordingPdfService;
import com.sacco.mvp.accounting.reports.VoucherPdfDocument.*;
import lombok.RequiredArgsConstructor;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.format.DateTimeFormatter;
import java.util.*;

@Service @RequiredArgsConstructor
public class LoanReceiptPdfService {
    private final LoanRecordingPdfService renderer;
    private final MessageSource messages;
    public byte[] render(LoanReceipt receipt,Locale locale,byte[] logo){
        var v=receipt.header();var rows=new ArrayList<List<String>>();
        if(receipt.group()!=null){
            var references=new HashMap<UUID,String>();
            for(var r:receipt.rows())references.put(r.loanId(),receipt.lineReference(r));
            for(var r:receipt.group().contributions()){
                String description=(r.sourceLineNo()==null?"":label("group.contribution",locale)+" "+r.sourceLineNo()+"\n")+label("group.payer",locale)+": "+r.payerNumber()+" - "+r.payer()+"\n"+label("group.paidFor",locale)+": "+r.beneficiaryNumber()+" - "+r.beneficiary()+"\n"+label("loan.loanId",locale)+": "+r.loanNumber()+"\n"+r.description()+"\n"+
                    label("recording.principal",locale)+": "+money(r.principal(),locale)+"; "+label("recording.interest",locale)+": "+money(r.interest(),locale)+"; "+label("charges.title",locale)+": "+money(r.charges(),locale);
                rows.add(List.of(Integer.toString(r.lineNo()),description,references.getOrDefault(r.loanId(),""),money(r.amount(),locale)));
            }
        }else for(var r:receipt.rows()){
            String reference=receipt.lineReference(r);
            if(r.sharedBenefits().isEmpty()){
                String description=receipt.displayDescription(r.description(),locale)+"\n"+label("loan.loanId",locale)+": "+r.loanNumber();
                if(r.penalties().signum()>0)description+="\n"+label("penalty.fees",locale)+" "+money(r.getOrdinaryFees(),locale)
                    +" / "+label("penalty.paid",locale)+" "+money(r.penalties(),locale);
                rows.add(List.of(Integer.toString(rows.size()+1),description,reference,money(r.amount(),locale)));
            }else for(var b:r.sharedBenefits()){
                String description=label("sharedReceipt.title",locale)+"\n"+label("group.paidFor",locale)+": "+b.clientNumber()+" - "+b.clientName()+"\n"+label("loan.loanId",locale)+": "+r.loanNumber()+"\n"+receipt.displayDescription(r.description(),locale)+"\n"+label("recording.principal",locale)+": "+money(b.principal(),locale)+"; "+label("recording.interest",locale)+": "+money(b.interest(),locale)+"; "+label("charges.title",locale)+": "+money(b.charges(),locale);
                if(b.excludedInterest()!=null&&b.excludedInterest().signum()>0)description+="\n"+label(v.reversesId()==null?"sharedReceipt.excluded":"sharedReceipt.restored",locale)+": "+money(b.excludedInterest(),locale);
                rows.add(List.of(Integer.toString(rows.size()+1),description,reference,money(b.amount(),locale)));
            }
        }
        var principal=receipt.rows().stream().map(r->r.principal()).reduce(BigDecimal.ZERO,BigDecimal::add);
        var interest=receipt.rows().stream().map(r->r.interest()).reduce(BigDecimal.ZERO,BigDecimal::add);
        var date=v.effectiveDate().format(DateTimeFormatter.ofPattern("dd/MM/uuuu"));
        var payerFields=new ArrayList<Field>();payerFields.add(field("voucher.print.name",v.party(),locale));
        if(receipt.payer()!=null&&!receipt.payer().isBlank())payerFields.add(field("voucher.receivedFrom",receipt.payer(),locale));
        if(receipt.group()==null)payerFields.add(field(receipt.hasSharedBenefits()?"group.code":"voucher.print.clientNumber",receipt.clientNumber(),locale));
        else payerFields.add(field("group.group",receipt.group().code()+" - "+receipt.group().name(),locale));
        var details=new ArrayList<Field>();
        if(receipt.hasSeparateReference())details.add(field("voucher.print.reference",v.reference(),locale));
        details.add(field("voucher.date",date,locale));
        if(receipt.linkedReceiptNumber()!=null&&!receipt.linkedReceiptNumber().isBlank())
            details.add(field(v.reversedBy()==null?"voucher.reversal":"voucher.status.REVERSAL",receipt.linkedReceiptNumber(),locale));
        return renderer.renderPosting(new Source(label("voucher.title.RECEIPT",locale),v.institutionName(),v.branchName(),v.number(),label("voucher.status."+v.status(),locale),
            List.of(field("voucher.print.number",v.number(),locale),field("voucher.print.receiptDate",date,locale),field("voucher.print.branch",v.branchName(),locale)),
            label("voucher.print.payerDetails",locale),payerFields,
            label("voucher.print.receiptDetails",locale),details,
            new ReceiptTable(List.of(label("voucher.print.no",locale),label("voucher.print.particulars",locale),label("voucher.lineReference",locale),label("voucher.amount",locale)+" (TZS)"),new float[]{.06f,.49f,.25f,.20f},rows),
            label("voucher.print.amountWords",locale),VoucherPdfService.amountInWords(v.total(),locale),List.of(field("recording.principal",money(principal,locale),locale),field("recording.interest",money(interest,locale),locale),field("charges.title",money(v.total().subtract(principal).subtract(interest),locale),locale),field("voucher.print.totalAmount",money(v.total(),locale),locale)),
            label("voucher.print.narration",locale),receipt.displayDescription(v.description(),locale)+"\n"+label("voucher.evidence",locale)+": "+v.evidence(),label("voucher.print.postingRecord",locale),
            List.of(field("voucher.postedBy",v.postedByName(),locale),field("voucher.postedAt",v.postedAt().atZoneSameInstant(java.time.ZoneId.of("Africa/Dar_es_Salaam")).format(DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm:ss z")),locale),field("voucher.status",label("voucher.status."+v.status(),locale),locale)),
            label("voucher.page",locale),label("voucher.continued",locale),logo,label("voucher.print.method",locale),List.of()));
    }
    private String label(String key,Locale locale){return messages.getMessage(key,null,locale);}
    private Field field(String key,String value,Locale locale){return new Field(label(key,locale),value);}
    private String money(BigDecimal value,Locale locale){var f=NumberFormat.getNumberInstance(locale);f.setMinimumFractionDigits(2);f.setMaximumFractionDigits(2);return f.format(value);}
}
