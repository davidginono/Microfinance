package com.sacco.mvp.accounting.dto;

import lombok.Data;
import java.util.UUID;

/** Only accountant-entered chart metadata; classification and institution are server-derived. */
@Data
public class AccountOnboardingForm {
    private UUID requestKey = UUID.randomUUID();
    private String reason = "";
    private UUID parentId;
    private String code;
    private String name;
    private String nameSw;
    private String normalBalance = "";
    private String kind = "POSTING";
    private String purpose = "OTHER";
    private String description;
        private String cashSection="", equityComponent="", noteText="";
        private Integer note;
    private Boolean incomeTaxExpense;
}
