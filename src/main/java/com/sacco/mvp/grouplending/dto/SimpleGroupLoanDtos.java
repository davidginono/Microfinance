package com.sacco.mvp.grouplending.dto;

import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.multipart.MultipartFile;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

/** Staff-recorded joint borrowing. A person is an obligor, never a second receivable. */
public final class SimpleGroupLoanDtos {
    private SimpleGroupLoanDtos() {}
    @Data public static class SetupForm {
        private int expectedVersion;
        private UUID leaderId;
        private String destinationType="BANK_ACCOUNT",provider="",holder="",identifier="",evidence="";
        private boolean checked;
    }
    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown=true)
    @Data public static class ApplicationForm {
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        private String loanType;
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
        private List<MemberAmount> members=new ArrayList<>();
        private UUID groupId;
        private int expectedVersion;
        @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) private LocalDate signedOn;
        private boolean checked,removeAgreement;
    }
    @Data public static class MemberAmount {
        private UUID clientId;
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        private BigDecimal monthlyPrincipalMinimum;
        private BigDecimal principal;
        private com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.ApplicationDetails details=
            new com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.ApplicationDetails();
        @com.fasterxml.jackson.annotation.JsonIgnore
        private List<MultipartFile> files=new ArrayList<>();
    }
    public record Exposure(int activeLoans,int riskLoans,int guaranteeCount,BigDecimal monthlyDebt,BigDecimal reserved,int missingHistory,int pendingApplications) {}
    public record Person(UUID id,String number,String name) {}
    public record Setup(UUID groupId,int version,String name,UUID leaderId,String leader,
        String destinationType,String provider,String holder,String identifier,String evidence,List<Person> people) {}
    public record Assessment(UUID clientId,UUID profileRevision,String number,String name,BigDecimal income,
        BigDecimal debt,BigDecimal internalDebt,String source,String evidence,BigDecimal expenses,BigDecimal outsideDebt) {}
    public record Prepared(UUID party,Setup setup,List<Assessment> assessments,BigDecimal internalDebt,String destination) {}
    public record Contract(UUID loanId,UUID groupId,String name,String leader,String destination,String reference,
        String language,boolean agreementAvailable,List<Borrower> borrowers) {}
    public record Borrower(UUID id,String number,String name,LocalDate signedOn,BigDecimal income,String evidence,BigDecimal expenses,BigDecimal outsideDebt,BigDecimal recordedDebt) {
        public Borrower(UUID id,String number,String name,LocalDate signedOn,BigDecimal income,String evidence){this(id,number,name,signedOn,income,evidence,null,null,null);}
    }
    public record Draft(UUID id,int version,String data) {}
    public record DraftSummary(UUID id,String actor,java.time.OffsetDateTime updated,BigDecimal amount) {}
    public record DraftFile(String filename,String contentType,byte[] bytes,String title,String purpose,String requirement,boolean agreement,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) UUID clientId,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) Integer slot) {
        public DraftFile(String filename,String contentType,byte[] bytes,String title,String purpose,String requirement,boolean agreement) {
            this(filename,contentType,bytes,title,purpose,requirement,agreement,null,null);
        }
    }
    public record DraftFiles(List<org.springframework.web.multipart.MultipartFile> files,org.springframework.web.multipart.MultipartFile agreement) {}
    public record SignedPaper(String filename,byte[] body,String checksum) {}
    public record HistoricalDocument(UUID id,String kind,String filename,java.time.OffsetDateTime recorded,String reference) {}
}
