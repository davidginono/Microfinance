package com.sacco.mvp.repository;

import com.sacco.mvp.domain.LoanLedger;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import java.util.Optional;
import java.util.UUID;

public interface LoanLedgerRepository extends JpaRepository<LoanLedger, UUID> {
    @Query(value="""
        select max(event_date) from (select q.effective_date event_date from loan_adjustment_request q
        join loan_adjustment_decision d on d.request_id=q.id
        join gl_journal j on j.id=d.journal_id and j.state='POSTED'
        where q.loan_id=:id and q.sacco_id=:institution and q.station_id=:branch
        union all select payment_date from loan_repayment_transactions where loan_application_id=:id
        and sacco_id=:institution and station_id=:branch and kind in ('SETTLEMENT','SETTLEMENT_UNDO')) movements
        """,nativeQuery=true)
    java.time.LocalDate latestAdjustmentDate(@Param("id") UUID id,@Param("institution") String institution,@Param("branch") String branch);
    record MinimumCycle(UUID id, int number, java.time.LocalDate dueDate, java.math.BigDecimal principal,
                        java.math.BigDecimal interest, java.math.BigDecimal principalPaid, java.math.BigDecimal interestPaid,
                        java.math.BigDecimal openingBalance, java.math.BigDecimal closingBalance,
                        java.math.BigDecimal payoffInterest, java.math.BigDecimal excluded) {}

    @Query(value="""
        select * from loan_monthly_minimum_cycles(:loan,:date,'infinity',cast(:staged as jsonb))
        order by number
        """,nativeQuery=true)
    java.util.List<MinimumCycle> minimumCycles(UUID loan, java.time.LocalDate date, String staged, org.springframework.data.domain.Pageable page);

    @Modifying
    @Query(value="""
        insert into loan_monthly_minimum_allocation(transaction_id,cycle_id,principal,interest,excluded,returned)
        select :movement,cycle_id,principal,interest,excluded,coalesce(returned,0) from jsonb_to_recordset(cast(:parts as jsonb))
        as part(cycle_id uuid,principal numeric,interest numeric,excluded numeric,returned numeric)
        """,nativeQuery=true)
    void recordMinimumAllocations(UUID movement,String parts);

    @Modifying
    @Query(value="""
        insert into loan_monthly_minimum_allocation(transaction_id,cycle_id,principal,interest,excluded,returned)
        select :movement,cycle_id,principal,interest,excluded,returned from loan_monthly_minimum_allocation where transaction_id=:original
        """,nativeQuery=true)
    void reverseMinimumAllocations(UUID movement,UUID original);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from LoanLedger l where l.loanApplicationId = :id and l.saccoId = :institution and l.stationId = :branch")
    Optional<LoanLedger> lockScoped(@Param("id") UUID id, @Param("institution") String institution, @Param("branch") String branch);
}
