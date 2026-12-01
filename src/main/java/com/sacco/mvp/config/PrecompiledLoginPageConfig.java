package com.sacco.mvp.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.web.servlet.ServletContextInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnClass(name = PrecompiledLoginPageConfig.LOGIN_SERVLET)
class PrecompiledLoginPageConfig {
    static final String LOGIN_SERVLET = "com.sacco.jsp.WEB_002dINF.jsp.LoginPage";

    @Bean
    ServletContextInitializer precompiledLoginPage() {
        return context -> context.addServlet("precompiledLogin", LOGIN_SERVLET)
                .addMapping("/WEB-INF/jsp/login.jsp");
    }
}
