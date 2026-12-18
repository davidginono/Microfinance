package com.sacco.mvp.config;

import com.sacco.mvp.dashboard.dto.StaffBoard;
import com.sacco.mvp.service.AdminScopeService;
import com.sacco.mvp.staffoffice.model.StaffOffice;
import com.sacco.mvp.web.CurrentUserModelAdvice;
import com.sacco.mvp.web.view.CurrentUserView;
import jakarta.servlet.ServletContext;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnResource;
import org.springframework.context.MessageSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.ResourceUrlProvider;
import org.springframework.web.servlet.resource.VersionResourceResolver;
import tools.jackson.databind.ObjectMapper;

import java.beans.Introspector;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

@Configuration(proxyBeanMethods = false)
@ConditionalOnResource(resources = "classpath:jsp-servlets.xml")
class StaffDashboardStartup implements WebMvcConfigurer {
    // Only public files that are not already loaded by the sign-in form.
    private static final List<String> ASSETS = List.of(
        "/css/shell.css", "/css/print-footer.css", "/css/workspace-resources.css",
        "/css/select-enhancer.css", "/css/staff-board.css",
        "/js/workspace-navigation.js", "/js/ui-loading.js", "/js/select-enhancer.js",
        "/js/live-search.js", "/js/shell.js", "/js/shell-language.js", "/js/staff-board.js"
    );

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        // Spring verifies the content hash before serving a versioned file.
        // Unversioned resources and all application routes retain their existing policy.
        for (String type : List.of("css", "js")) {
            registry.addResourceHandler("/" + type + "/*-" + "?".repeat(32) + "." + type)
                .addResourceLocations("classpath:/static/" + type + "/")
                .setCacheControl(CacheControl.maxAge(Duration.ofDays(7)).cachePrivate())
                .resourceChain(true)
                .addResolver(new VersionResourceResolver().addContentVersionStrategy("/**"));
        }
    }

    @Bean
    ApplicationRunner prepareStaffDashboard(ResourceUrlProvider urls, ServletContext context,
                                            ObjectMapper mapper, MessageSource messages) {
        return args -> {
            // Initialize shared public metadata only. Never fetch a page or build a staff principal.
            for (var type : List.of(StaffOffice.class, CurrentUserView.class,
                    AdminScopeService.AdminScopeView.class, CurrentUserModelAdvice.HeaderStationView.class,
                    StaffBoard.Page.class, StaffBoard.Shortcut.class)) {
                Introspector.getBeanInfo(type);
            }
            for (Locale locale : List.of(Locale.ENGLISH, Locale.forLanguageTag("sw"))) {
                messages.getMessage("menu.dashboard", null, locale);
            }
            mapper.writerFor(StaffBoard.Portfolio.class);
            mapper.writerFor(StaffBoard.Work.class);
            var assets = ASSETS.stream().map(urls::getForLookupPath).filter(Objects::nonNull)
                .filter(path -> path.matches("/(?:js|css)/[a-z-]+-[a-f0-9]{32}\\.(?:js|css)")).toList();
            context.setAttribute("staffDashboardAssets", assets);
        };
    }
}
