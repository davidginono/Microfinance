package com.sacco.mvp.staffoffice.controller;

import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.staffoffice.model.StaffOffice;
import com.sacco.mvp.staffoffice.dto.OfficeWork.Navigation;
import com.sacco.mvp.staffoffice.dto.OfficeWork.ReviewFilter;
import com.sacco.mvp.staffoffice.dto.OfficeWork;
import jakarta.servlet.http.*;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.*;
import java.util.*;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;

/** Allowlisted navigation context only; destination services still authorize every read and command. */
public class OfficeNavigation implements HandlerInterceptor {
    public static Navigation context(HttpServletRequest request,AppUserPrincipal actor) {
        if(actor==null||!actor.isStaffSession())return null;
        var office=StaffOffice.fromSlug(Objects.toString(request.getParameter("office"),"")).orElse(null);
        String source=Objects.toString(request.getParameter("officeSource"),"");
        String search=Objects.toString(request.getParameter("officeSearch"),"");
        String sort=Objects.toString(request.getParameter("officeSort"),"number");
        int page;
        try {page=Integer.parseInt(Objects.toString(request.getParameter("officePage"),"0"));}catch(NumberFormatException invalid){return null;}
        if(office==null||!StaffOffice.assigned(actor.getStaffRoles()).contains(office)||!"loan-reviews".equals(source)
            ||search.length()>100||!OfficeWork.REVIEW_SORTS.contains(sort)||page<0||page>10000)return null;
        try {
            return new Navigation(office,search,sort,page,new ReviewFilter(Objects.toString(request.getParameter("officeProduct"),""),
                date(request.getParameter("officeFrom")),date(request.getParameter("officeTo")),Objects.toString(request.getParameter("officeRecorder"),"")));
        } catch(DateTimeParseException | IllegalArgumentException invalid) {
            return null;
        }
    }
    private static LocalDate date(String value) { return value==null||value.isBlank()?null:LocalDate.parse(value); }
    @Override public void postHandle(HttpServletRequest request,HttpServletResponse response,Object handler,ModelAndView view) {
        if(view==null||view.getViewName()==null||!view.getViewName().startsWith("redirect:/")||view.getViewName().startsWith("redirect://"))return;
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        var context=context(request,authentication!=null&&authentication.getPrincipal() instanceof AppUserPrincipal a?a:null);
        if(context!=null)view.setViewName("redirect:"+context.attach(view.getViewName().substring("redirect:".length())));
    }
}
