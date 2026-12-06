package com.sacco.mvp.repository;

import com.sacco.mvp.domain.GroupLoanModel;
import com.sacco.mvp.domain.SaccoStationPolicy;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SaccoStationPolicyRepository extends JpaRepository<SaccoStationPolicy, UUID> {
    Optional<SaccoStationPolicy> findBySaccoIdAndStationId(String saccoId, String stationId);

    List<SaccoStationPolicy> findBySaccoIdOrderByStationIdAsc(String saccoId);

    @Query("select p.groupLoanModel from SaccoStationPolicy p where p.saccoId = :institution and p.stationId = :branch")
    Optional<GroupLoanModel> findGroupLoanModel(@Param("institution") String institution, @Param("branch") String branch);

    @Query(value = "select 1 from pg_advisory_xact_lock(hashtextextended('GROUP_LOAN_MODEL/' || :institution || '/' || :branch, 0))", nativeQuery = true)
    int lockPolicyForUpdate(@Param("institution") String institution, @Param("branch") String branch);

    @Query(value = "select 1 from pg_advisory_xact_lock_shared(hashtextextended('GROUP_LOAN_MODEL/' || :institution || '/' || :branch, 0))", nativeQuery = true)
    int lockPolicyForRecording(@Param("institution") String institution, @Param("branch") String branch);
}
