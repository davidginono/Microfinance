package com.sacco.mvp.config;

import org.junit.jupiter.api.Test;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.mock.web.MockServletContext;
import org.springframework.web.servlet.resource.ResourceUrlProvider;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StaffDashboardStartupTest {
    @Test
    void loginHintsOnlyContainPublicVersionedScriptsAndStyles() throws Exception {
        var context = new MockServletContext();
        var messages = new StaticMessageSource();
        messages.addMessage("menu.dashboard", Locale.ENGLISH, "Dashboard");
        messages.addMessage("menu.dashboard", Locale.forLanguageTag("sw"), "Dashibodi");
        var urls = mock(ResourceUrlProvider.class);
        var hash = "0123456789abcdef0123456789abcdef";
        when(urls.getForLookupPath(anyString())).thenAnswer(call -> {
            String path = call.getArgument(0);
            assertThat(path).matches("/(css|js)/[a-z-]+[.](css|js)");
            return switch(path) {
                case "/js/staff-board.js" -> "/js/staff-board-" + hash + ".js";
                case "/css/staff-board.css" -> "/css/staff-board-" + hash + ".css";
                case "/js/shell.js" -> "/staff/dashboard";
                case "/js/ui-loading.js" -> null;
                default -> path;
            };
        });
        new StaffDashboardStartup().prepareStaffDashboard(urls,context,JsonMapper.builder().build(),messages).run(null);
        assertThat(context.getAttribute("staffDashboardAssets")).isEqualTo(List.of(
            "/css/staff-board-" + hash + ".css", "/js/staff-board-" + hash + ".js"));
    }
}
