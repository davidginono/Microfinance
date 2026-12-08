package com.sacco.mvp.repository;

import com.sacco.mvp.domain.GuarantorRequest;
import com.sacco.mvp.domain.LoanStatus;
import com.sacco.mvp.domain.LoanType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public interface GuarantorRequestRepository extends JpaRepository<GuarantorRequest, UUID> {
    List<GuarantorRequest> findByLoanApplicationId(UUID loanApplicationId);

    @Query("""
        select count(g)
        from GuarantorRequest g, LoanApplication l
        where g.loanApplicationId = l.id
          and g.status = com.sacco.mvp.domain.GuarantorRequestStatus.PENDING
          and l.saccoId = :saccoId
          and (cast(:status as string) is null or l.status = :status)
          and (cast(:loanType as string) is null or l.loanType = :loanType)
          and (cast(:createdFrom as timestamp) is null or l.createdAt >= :createdFrom)
          and (cast(:createdToExclusive as timestamp) is null or l.createdAt < :createdToExclusive)
        """)
    long countPendingForReport(@Param("saccoId") String saccoId,
                               @Param("status") LoanStatus status,
                               @Param("loanType") LoanType loanType,
                               @Param("createdFrom") OffsetDateTime createdFrom,
                               @Param("createdToExclusive") OffsetDateTime createdToExclusive);
}
