package com.sacco.mvp.config;

import jakarta.servlet.ServletException;
import org.apache.el.lang.ExpressionBuilder;
import org.springframework.boot.autoconfigure.condition.ConditionalOnResource;
import org.springframework.boot.web.servlet.ServletContextInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.w3c.dom.Element;
import org.xml.sax.SAXException;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.StringEntry;

// Only packaged builds contain Jasper's descriptor. Development keeps normal JSP reloading.
@Configuration(proxyBeanMethods = false)
@ConditionalOnResource(resources = "classpath:jsp-servlets.xml")
class PrecompiledJspConfig {
    @Bean
    ServletContextInitializer precompiledPages() {
        return context -> {
            try (var descriptor = new ClassPathResource("jsp-servlets.xml").getInputStream()) {
                var factory = DocumentBuilderFactory.newInstance();
                factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
                factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
                var mappings = factory.newDocumentBuilder().parse(descriptor).getElementsByTagName("servlet-mapping");
                for (int i = 0; i < mappings.getLength(); i++) {
                    var mapping = (Element) mappings.item(i);
                    // JspC uses the generated servlet's fully qualified class name as its name.
                    String name = mapping.getElementsByTagName("servlet-name").item(0).getTextContent();
                    String path = mapping.getElementsByTagName("url-pattern").item(0).getTextContent();
                    if (!path.startsWith("/WEB-INF/jsp/") || !path.endsWith(".jsp")) {
                        throw new ServletException("Unexpected JSP mapping " + path);
                    }
                    var servlet = context.addServlet(name, name);
                    if (servlet == null || !servlet.addMapping(path).isEmpty()) {
                        throw new ServletException("Duplicate JSP mapping " + path);
                    }
                    // Initialize the two entry servlets and their tag pools before accepting traffic.
                    // No JSP is rendered and no user or session is needed.
                    if (path.equals("/WEB-INF/jsp/login.jsp") || path.equals("/WEB-INF/jsp/staff/dashboard.jsp")) {
                        servlet.setLoadOnStartup(1);
                        prepareExpressions(name);
                    }
                }
            } catch (IOException | ParserConfigurationException | SAXException error) {
                throw new ServletException("Cannot read precompiled JSP mappings", error);
            }
        };
    }

    // JspC compiles the servlet but leaves EL parsing to the first request. Populate
    // Jasper's syntax cache from the servlet's literal expressions. Never evaluate them.
    private static void prepareExpressions(String servletName) throws IOException {
        var resource = new ClassPathResource(servletName.replace('.', '/') + ".class");
        for (var entry : ClassFile.of().parse(resource.getContentAsByteArray()).constantPool()) {
            if (entry instanceof StringEntry literal && literal.stringValue().startsWith("${")) {
                try {
                    ExpressionBuilder.createNode(literal.stringValue());
                } catch (jakarta.el.ELException ignored) {
                    // A literal in client-side code can also start with ${. Jasper
                    // remains responsible for validating the actual JSP expressions.
                }
            }
        }
    }
}
