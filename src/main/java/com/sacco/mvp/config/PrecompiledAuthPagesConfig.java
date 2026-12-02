package com.sacco.mvp.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.web.servlet.ServletContextInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnClass(name = {PrecompiledAuthPagesConfig.LOGIN_SERVLET, PrecompiledAuthPagesConfig.SETUP_SERVLET})
class PrecompiledAuthPagesConfig {
    static final String LOGIN_SERVLET = "com.sacco.jsp.WEB_002dINF.jsp.login_jsp";
    static final String SETUP_SERVLET = "com.sacco.jsp.WEB_002dINF.jsp.auth.admin_002dsetup_jsp";

    @Bean
    ServletContextInitializer precompiledAuthPages() {
        return context -> {
            context.addServlet("precompiledLogin", LOGIN_SERVLET).addMapping("/WEB-INF/jsp/login.jsp");
            context.addServlet("precompiledAdminSetup", SETUP_SERVLET).addMapping("/WEB-INF/jsp/auth/admin-setup.jsp");
        };
    }
}
