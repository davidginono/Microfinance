package com.sacco.mvp.clients.onboarding.controller;

import com.sacco.mvp.clients.onboarding.dto.OnboardingDtos.*;
import com.sacco.mvp.clients.onboarding.service.OnboardingService;
import com.sacco.mvp.security.AppUserPrincipal;
import lombok.RequiredArgsConstructor;
import jakarta.servlet.http.HttpServletResponse;
import com.sacco.mvp.web.WorkspaceDenial;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import java.util.*;

@Controller
@RequiredArgsConstructor
@RequestMapping("/finance/clients/onboarding")
public class OnboardingController {
    private static final String ROOT="/finance/clients/onboarding";
    private final OnboardingService service;

    @InitBinder("createForm") void createBinder(WebDataBinder b) {b.setAutoGrowCollectionLimit(DocumentForm.MAX_FILES);b.setAllowedFields(fields("requestKey","enrollGroupId","profile.firstName","profile.middleName","profile.lastName","profile.phone","profile.email","documents[*].category","documents[*].expiresOn","documents[*].file"));}
    @InitBinder("profileForm") void profileBinder(WebDataBinder b) {b.setAllowedFields(fields("requestKey","expectedSequence","action","profile.firstName","profile.middleName","profile.lastName","profile.phone","profile.email","profile.legalHoldReference"));}
    @InitBinder("documentForm") void documentBinder(WebDataBinder b) {b.setAllowedFields("requestKey","revisionId","category","expiresOn");}

    private static String[] fields(String... base) {return java.util.stream.Stream.concat(Arrays.stream(base),Arrays.stream(OnboardingService.PERSONAL_FIELDS).map(f->"profile."+f)).toArray(String[]::new);}
    @PostMapping("/contact-check") @ResponseBody public ResponseEntity<ContactCheck> contactCheck(@AuthenticationPrincipal AppUserPrincipal a,@RequestParam(required=false) UUID clientId,@RequestParam String field,@RequestParam String value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.checkContact(a,clientId,field,value));
    }
    @GetMapping("/groups") @ResponseBody public ResponseEntity<List<GroupChoice>> groups(@AuthenticationPrincipal AppUserPrincipal a,@RequestParam(required=false) UUID clientId,@RequestParam(defaultValue="") String search,@RequestParam(defaultValue="0") int page) {return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.groups(a,clientId,search,page));}
    @GetMapping("/{id}/photos/{document}") public ResponseEntity<byte[]> photo(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,@PathVariable UUID document) {var f=service.photo(a,id,document);return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Content-Type-Options","nosniff").header("Content-Security-Policy","sandbox").contentType(MediaType.parseMediaType(f.contentType())).body(f.bytes());}
    @GetMapping("/notice") public String retiredNotice(@AuthenticationPrincipal AppUserPrincipal a) {service.authorize(a,"VIEW");return "redirect:"+ROOT;}

    @GetMapping("/group-filter-choices") @ResponseBody
    public ResponseEntity<List<GroupChoice>> groupFilterChoices(@AuthenticationPrincipal AppUserPrincipal actor,
            @RequestParam(defaultValue="") String search,@RequestParam(defaultValue="0") int page) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.registryGroups(actor,search,page));
    }

    @GetMapping public String register(@AuthenticationPrincipal AppUserPrincipal a,@RequestParam(defaultValue="") String search,
            @RequestParam(defaultValue="") String status,@RequestParam(required=false) UUID groupId,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="number_asc") String sort,
            @RequestHeader(value=WorkspaceDenial.REQUEST_HEADER,defaultValue="") String workspace,
            @RequestHeader(value="X-Requested-With",defaultValue="") String requestedWith,HttpServletResponse response,Model m) {
        boolean fragment = "XMLHttpRequest".equals(requestedWith);
        boolean pending = "1".equals(workspace) && !fragment;
        response.setHeader(HttpHeaders.VARY,WorkspaceDenial.REQUEST_HEADER+", X-Requested-With");
        response.setHeader(HttpHeaders.CACHE_CONTROL,"no-store");
        var result=service.registry(a,search,status,groupId,page,sort,!pending);
        m.addAttribute("pending",pending);
        m.addAttribute("page",page);
        m.addAttribute("records",result.records());
        m.addAttribute("selectedGroup",result.selectedGroup());
        m.addAttribute("search",search);m.addAttribute("status",status);m.addAttribute("sort",sort);
        return fragment ? "onboarding/register-rows" : "onboarding/register";
    }
    @GetMapping("/new") public String create(@AuthenticationPrincipal AppUserPrincipal a,@RequestParam(required=false) UUID groupId,Model m) {
        service.authorize(a,"CREATE");var f=new CreateForm();f.setEnrollGroupId(groupId);f.getProfile().setGroupId(groupId);m.addAttribute("createForm",f);return form(m,"create");
    }
    @PostMapping("/new") public String create(@AuthenticationPrincipal AppUserPrincipal a,@ModelAttribute("createForm") CreateForm f,BindingResult errors,@RequestParam(defaultValue="CREATE") String action,Model m,RedirectAttributes flash) {
        service.authorize(a,"CREATE");if(!errors.hasErrors())try{
            if(!action.equals("CREATE"))throw new IllegalArgumentException("kyc.error.action");
            UUID id=service.create(a,f);
            flash.addFlashAttribute("successMessageCode",f.getEnrollGroupId()==null?"kyc.clientCreated":"simpleGroup.clientAdded");
            if(f.getEnrollGroupId()!=null)return "redirect:/finance/groups/"+f.getEnrollGroupId();
            return service.canBrowseBranch(a)?"redirect:"+ROOT+"/"+id:"redirect:"+ROOT;
        }catch(IllegalArgumentException e){reject(errors,e);}catch(org.springframework.dao.DataIntegrityViolationException e){errors.reject("kyc.error.registration");}
        return form(m,"create");
    }
    @GetMapping({"/{id}","/{id}/versions/{sequence}"})
    public String details(@AuthenticationPrincipal AppUserPrincipal actor, @PathVariable UUID id,
            @PathVariable(required=false) Integer sequence, @RequestParam(required=false) String detailTab,
            @RequestParam(required=false) Integer page, HttpServletResponse response, Model model) {
        response.addHeader(HttpHeaders.VARY,"X-Requested-With");
        var details = service.details(actor,id,sequence);
        model.addAttribute("client",details.client());
        model.addAttribute("revision",details.revision());
        model.addAttribute("duplicate",details.duplicate());
        model.addAttribute("exitState",details.exitState());
        model.addAttribute("historical",sequence != null);
        if (details.historicalState() != null) {
            model.addAttribute("viewState",details.historicalState().state());
            model.addAttribute("viewReviewDue",details.historicalState().reviewDue());
        }
        // Direct links and native pagination can explicitly open one section.
        String selected = detailTab == null && page != null ? "client-history" : detailTab;
        if ("client-history".equals(selected) || ("client-documents".equals(selected) && details.revision() != null)) {
            populatePanel(actor,id,sequence,selected,page == null ? 0 : page,model);
        }
        return "onboarding/details";
    }
    @GetMapping(value={"/{id}","/{id}/versions/{sequence}"}, params="detailTab", headers="X-Requested-With=XMLHttpRequest")
    public String panel(@AuthenticationPrincipal AppUserPrincipal actor, @PathVariable UUID id,
            @PathVariable(required=false) Integer sequence, @RequestParam String detailTab,
            @RequestParam(defaultValue="0") int page, HttpServletResponse response, Model model) {
        response.addHeader(HttpHeaders.VARY,"X-Requested-With");
        response.setHeader(HttpHeaders.CACHE_CONTROL,"no-store");
        populatePanel(actor,id,sequence,detailTab,page,model);
        return "onboarding/detail-panel";
    }

    private void populatePanel(AppUserPrincipal actor, UUID id, Integer sequence, String panel, int page, Model model) {
        switch (panel) {
            case "client-documents" -> model.addAttribute("documents",sequence == null
                ? service.documents(actor,id) : service.versionDocuments(actor,id,sequence));
            case "client-history" -> {
                var history = service.history(actor,id,sequence,page);
                model.addAttribute("decisions",history.decisions());
                model.addAttribute("history",history.entries());
            }
            default -> throw new IllegalArgumentException("kyc.error.query");
        }
        model.addAttribute("clientId",id);
        model.addAttribute("historical",sequence != null);
        model.addAttribute("loadedPanel",panel);
    }
    @GetMapping({"/{id}/loan","/{id}/loan/edit","/{id}/loan/products","/{id}/loan/continue"}) public String retiredLoan(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id) {
        service.client(a,id);return "redirect:"+ROOT+"/"+id;
    }
    @GetMapping("/{id}/edit") public String edit(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,Model m) {
        var f=service.profileForm(a,id);m.addAttribute("profileForm",f);m.addAttribute("notice",service.staffNotice(a));context(a,id,m);return form(m,"profile");
    }
    @PostMapping("/{id}/edit") public String edit(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,@ModelAttribute("profileForm") ProfileForm f,BindingResult errors,Model m,RedirectAttributes flash) {
        service.authorize(a,"UPDATE");if(!errors.hasErrors())try{
            service.save(a,id,f);
            flash.addFlashAttribute("successMessageCode","kyc.profileSaved");
            return "redirect:"+ROOT+"/"+id;
        }catch(IllegalArgumentException e){reject(errors,e);}
        m.addAttribute("notice",service.staffNotice(a));context(a,id,m);return form(m,"profile");
    }
    @GetMapping("/{id}/documents/new") public String document(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,@RequestParam(defaultValue="IDENTITY") String category,Model m) {
        var f=service.documentForm(a,id);if(OnboardingService.DOCUMENT_CATEGORIES.contains(category))f.setCategory(category);m.addAttribute("documentForm",f);context(a,id,m);return form(m,"document");
    }
    @PostMapping("/{id}/documents/new") public String document(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,@ModelAttribute("documentForm") DocumentForm f,BindingResult errors,@RequestParam(required=false) MultipartFile file,Model m) {
        service.authorize(a,"UPDATE");if(!errors.hasErrors())try{service.attach(a,id,f,file);return "redirect:"+ROOT+"/"+id;}catch(IllegalArgumentException e){reject(errors,e);}
        context(a,id,m);return form(m,"document");
    }
    @GetMapping("/{id}/documents/{document}") public ResponseEntity<byte[]> download(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,@PathVariable UUID document) {
        var file=service.download(a,id,document);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Content-Type-Options","nosniff").header("Content-Security-Policy","sandbox")
            .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(file.name()).build().toString()).contentType(MediaType.parseMediaType(file.contentType())).body(file.bytes());
    }
    private void context(AppUserPrincipal a,UUID id,Model m) {m.addAttribute("client",service.client(a,id));m.addAttribute("revision",service.latest(a,id).orElse(null));m.addAttribute("documents",service.documents(a,id));}
    private String form(Model m,String kind) {
        m.addAttribute("formKind",kind);m.addAttribute("profileValidationDate",service.today());
        if (kind.equals("create")) m.addAttribute("creationDocumentLimits",new DocumentForm());
        return "onboarding/form";
    }
    private static void reject(BindingResult errors,IllegalArgumentException e) {
        String key=key(e);
        if(Set.of("createForm","profileForm").contains(errors.getObjectName())) {
            String field=key.substring("kyc.error.".length());if(field.equals("identityExpiry"))field="identityExpiresOn";if(field.equals("nameParts")||field.equals("name"))field="firstName";
            if(Arrays.asList(fields("profile.firstName","profile.middleName","profile.lastName","profile.phone","profile.email")).contains("profile."+field)){errors.rejectValue("profile."+field,key);return;}
        }
        errors.reject(key);
    }
    private static String key(IllegalArgumentException e) {return Objects.toString(e.getMessage(),"").matches("kyc\\.error\\.[A-Za-z]+")?e.getMessage():"kyc.error.invalid";}
    @ExceptionHandler(IllegalArgumentException.class) @ResponseStatus(HttpStatus.BAD_REQUEST) public String invalid(IllegalArgumentException e,Model m) {m.addAttribute("onboardingError",key(e));return "onboarding/error";}
}
