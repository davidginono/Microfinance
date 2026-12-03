package com.sacco.mvp.grouplending.controller;

import com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.Choice;
import com.sacco.mvp.accounting.loans.service.LoanRecordingService;
import com.sacco.mvp.grouplending.dto.GroupCollectionDtos.Form;
import com.sacco.mvp.grouplending.dto.GroupCollectionDtos.Preview;
import com.sacco.mvp.grouplending.service.GroupCollectionService;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.ApplicationClock;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.*;

@Controller
@RequestMapping("/finance/vouchers/receipts/group-repayment")
@RequiredArgsConstructor
public class MemberGroupReceiptController {
    private final GroupCollectionService receipts;
    private final LoanRecordingService loans;
    private final ApplicationClock clock;

    @InitBinder("receiptForm")
    public void binder(WebDataBinder binder) {
        binder.setAutoGrowCollectionLimit(50);
        binder.setAllowedFields("requestKey","effectiveDate","moneyAccountId","payerId","received",
            "reference","evidence","previewHash","rows[*].loanId","rows[*].amount");
    }

    @GetMapping
    public String open(@AuthenticationPrincipal AppUserPrincipal actor,
            @RequestParam(required=false) UUID groupId,@RequestParam(defaultValue="") String search,
            @RequestParam(defaultValue="0") int page,Model model) {
        if(groupId==null){
            var groups=receipts.memberReceiptGroups(actor,search,page);
            model.addAttribute("groups",groups.stream().limit(25).toList());
            model.addAttribute("moreGroups",groups.size()>25);
            model.addAttribute("page",page);
            model.addAttribute("search",search);
        }else{
            var form=new Form();
            form.setEffectiveDate(clock.today());
            model.addAttribute("receiptForm",form);
            context(actor,groupId,form,null,model);
        }
        return "accounting/loans/member-group-receipt";
    }

    @GetMapping("/accounts") @ResponseBody
    public List<Choice> accounts(@AuthenticationPrincipal AppUserPrincipal actor,
            @RequestParam(defaultValue="") String search,@RequestParam(defaultValue="0") int page) {
        receipts.authorize(actor,"POST");
        return loans.memberReceiptAccounts(actor,search,page);
    }

    @PostMapping
    public String post(@AuthenticationPrincipal AppUserPrincipal actor,@RequestParam UUID groupId,
            @ModelAttribute("receiptForm") Form form,BindingResult errors,Model model) {
        receipts.authorize(actor,"POST");
        Preview preview=null;
        if(!errors.hasErrors())try{
            if(!form.getPreviewHash().isBlank()){
                var posted=receipts.post(actor,groupId,form);
                return "redirect:/finance/vouchers/receipts/"+posted.header().id();
            }
            preview=receipts.preview(actor,groupId,form);
        }catch(IllegalArgumentException ex){
            String key=Objects.toString(ex.getMessage(),"");
            model.addAttribute("groupError",key.matches("(group|recording|repayment|charges|voucher)\\.error\\.[A-Za-z]+")?key:"group.error.form");
        }catch(DataIntegrityViolationException ex){
            model.addAttribute("groupError","recording.error.duplicate");
        }
        context(actor,groupId,form,preview,model);
        return "accounting/loans/member-group-receipt";
    }

    private void context(AppUserPrincipal actor,UUID id,Form form,Preview preview,Model model) {
        model.addAttribute("choices",receipts.memberReceiptChoices(actor,id));
        model.addAttribute("receiptPreview",preview);
        var amounts=new LinkedHashMap<UUID,BigDecimal>();
        form.getRows().stream().filter(r->r!=null&&r.getLoanId()!=null&&r.getAmount()!=null)
            .forEach(row->amounts.put(row.getLoanId(),row.getAmount()));
        model.addAttribute("allocations",amounts);
        model.addAttribute("accounts",loans.memberReceiptAccounts(actor,"",0));
        if(form.getMoneyAccountId()!=null)model.addAttribute("selectedAccount",loans.receiptMoneyAccount(actor,form.getMoneyAccountId()));
    }
}
