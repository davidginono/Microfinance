package com.sacco.mvp.staffoffice.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import com.sacco.mvp.staffoffice.model.StaffOffice;
import org.springframework.web.util.UriComponentsBuilder;

/** Small, read-only cross-workspace view. Null amounts mean no monetary total is available. */
public final class OfficeWork {
    private OfficeWork() {}
    public record Task(String number, String name, String stateKey, BigDecimal amount, String href, String reviewGroup,
                       ReviewFields review) {
        public Task(String number,String name,String stateKey,BigDecimal amount,String href,String reviewGroup) {
            this(number,name,stateKey,amount,href,reviewGroup,null);
        }
        public Task(String number,String name,String stateKey,BigDecimal amount,String href) {
            this(number,name,stateKey,amount,href,null);
        }
    }
    public record ReviewFields(UUID loanId,String groupName,String product,BigDecimal requested,Integer tenure,
                               String tenureUnit,String frequency,BigDecimal installment,LocalDate applied,
                               OffsetDateTime recorded,String recorder,int approved,int required,boolean verification) {
        public ReviewFields(UUID loanId,String groupName,String product,BigDecimal requested,Integer tenure,
                            String tenureUnit,String frequency,BigDecimal installment,LocalDate applied,
                            OffsetDateTime recorded,String recorder,int approved,int required) {
            this(loanId,groupName,product,requested,tenure,tenureUnit,frequency,installment,applied,recorded,recorder,approved,required,false);
        }
    }
    public record ReviewFilter(String product,LocalDate from,LocalDate to,String recorder) {
        public ReviewFilter(String product,LocalDate from,LocalDate to) { this(product,from,to,""); }
        public static final ReviewFilter EMPTY=new ReviewFilter("",null,null);
        public ReviewFilter {
            if(recorder==null || recorder.length()>100 || product==null || product.length()>160 || (from!=null && to!=null && from.isAfter(to)))
                throw new IllegalArgumentException("office.invalidFilter");
        }
    }
    public static final Set<String> REVIEW_SORTS=Set.of("number","number_desc","newest","oldest","name_asc","name_desc",
        "product_asc","product_desc","amount_asc","amount_desc","recorded_asc","recorded_desc","recorder_asc","recorder_desc");
    public record Page(List<Task> rows, int page, boolean hasNext) {
        public static Page empty(int page) { return new Page(List.of(),page,false); }
    }
    public record Navigation(StaffOffice office,String search,String sort,int page,ReviewFilter filter) {
        public Navigation(StaffOffice office,String search,String sort,int page) {
            this(office,search,sort,page,ReviewFilter.EMPTY);
        }
        public Map<String,String> parameters() {
            var parameters=new LinkedHashMap<>(Map.of("office",office.getSlug(),"officeSource","loan-reviews",
                "officeSearch",search,"officeSort",sort,"officePage",Integer.toString(page)));
            if(!filter.product().isBlank())parameters.put("officeProduct",filter.product());
            if(!filter.recorder().isBlank())parameters.put("officeRecorder",filter.recorder());
            if(filter.from()!=null)parameters.put("officeFrom",filter.from().toString());
            if(filter.to()!=null)parameters.put("officeTo",filter.to().toString());
            return Map.copyOf(parameters);
        }
        public Map<String,String> getParameters() { return parameters(); }
        public String href() {
            var url=UriComponentsBuilder.fromPath(office.getBase()+"/queue")
                .queryParam("search",search).queryParam("sort",sort).queryParam("page",page);
            if(!filter.product().isBlank())url.queryParam("product",filter.product());
            if(!filter.recorder().isBlank())url.queryParam("recorder",filter.recorder());
            if(filter.from()!=null)url.queryParam("from",filter.from());
            if(filter.to()!=null)url.queryParam("to",filter.to());
            return url.build().encode().toUriString();
        }
        public String getHref() { return href(); }
        public String attach(String path) {
            var url=UriComponentsBuilder.fromUriString(path);
            getParameters().forEach(url::replaceQueryParam);
            return url.build().encode().toUriString();
        }
    }
}
