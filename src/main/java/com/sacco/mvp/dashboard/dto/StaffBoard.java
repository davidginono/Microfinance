package com.sacco.mvp.dashboard.dto;

import java.time.LocalDate;
import java.util.List;

public final class StaffBoard {
    private StaffBoard() {}
    public record Shortcut(String key, String href) {}
    public record Page(String home, String branch, boolean all, boolean readOnly, List<String> branches,
                       boolean branchPortfolio, boolean institutionPortfolio, List<Shortcut> shortcuts) {}
    public record Item(String key, String group, long count, Long days, String href) {}
    public record Branch(String id, long count) {}
    public record Work(List<Item> mine, List<Item> team, List<Branch> branches, List<Shortcut> shortcuts,
                       boolean canFilter, String updated) {}
    // Money crosses the JSON boundary as decimal strings, including entire TZS amounts.

    public record Portfolio(LocalDate today, long active, long overdue, long missing, String principal,
                            String interest, String accrued, String fees, String penalties, String outstanding,
                            String arrears, String disbursed, String collected, String received, boolean personal, String updated) {}
}
