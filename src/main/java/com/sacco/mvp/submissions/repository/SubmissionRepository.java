package com.sacco.mvp.submissions.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class SubmissionRepository {
    private final JdbcClient jdbc;

    public boolean reserve(UUID id, String owner, String state) {
        return jdbc.sql("""
                insert into workspace_submission_receipt(submission_id,owner_hash,state)
                values (:id,:owner,:state) on conflict (submission_id) do nothing
                """)
            .param("id", id).param("owner", owner).param("state", state).update() == 1;
    }

    public Optional<String> state(UUID id, String owner) {
        return jdbc.sql("""
                select state from workspace_submission_receipt
                where submission_id=:id and owner_hash=:owner
                """)
            .param("id", id).param("owner", owner).query(String.class).optional();
    }

    public void finish(UUID id, String owner, String state) {
        jdbc.sql("""
                update workspace_submission_receipt set state=:state, finished_at=current_timestamp
                where submission_id=:id and owner_hash=:owner and state='PENDING'
                """)
            .param("id", id).param("owner", owner).param("state", state).update();
    }
}
