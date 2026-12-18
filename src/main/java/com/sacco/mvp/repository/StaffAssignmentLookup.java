package com.sacco.mvp.repository;

import java.util.UUID;

public interface StaffAssignmentLookup {
    boolean hasCurrentStaffAssignment(UUID id, String institution, String branch);
}
