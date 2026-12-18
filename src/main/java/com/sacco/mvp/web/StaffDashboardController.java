package com.sacco.mvp.web;

import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.dashboard.service.StaffBoardService;
import com.sacco.mvp.dashboard.dto.StaffBoard;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.*;
import org.springframework.ui.Model;
import jakarta.servlet.http.HttpServletResponse;

@Controller @RequiredArgsConstructor
@PreAuthorize("@access.staffDashboardAccess(principal)")
public class StaffDashboardController {
    private final StaffBoardService boards;

    @ModelAttribute
    void noStore(HttpServletResponse response){response.setHeader("Cache-Control","no-store");}

    @GetMapping("/staff/dashboard")
    public String view(@AuthenticationPrincipal AppUserPrincipal actor,Model model,
                       @RequestParam(required=false) String branch,@RequestParam(defaultValue="false") boolean all){
        var dashboard=boards.page(actor,branch,all);
        model.addAttribute("board",dashboard);
        return "staff/dashboard";
    }

    @GetMapping("/api/dashboard/staff/work") @ResponseBody
    public StaffBoard.Work work(@AuthenticationPrincipal AppUserPrincipal actor,
                    @RequestParam(required=false) String branch,@RequestParam(defaultValue="false") boolean all){
        return boards.work(actor,branch,all);
    }

    @GetMapping("/api/dashboard/staff/portfolio") @ResponseBody
    public StaffBoard.Portfolio portfolio(@AuthenticationPrincipal AppUserPrincipal actor,
                    @RequestParam(required=false) String branch,@RequestParam(defaultValue="false") boolean all){
        return boards.portfolio(actor,branch,all);
    }
}
