package shelftap.server;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The page behind the "Not you?" link: public, Vietnamese, with a CSP that allows this origin's script and nothing inline. */
class RecoveryPageTest extends IntegrationTest {
    org.springframework.mock.web.MockHttpServletResponse raw(String path) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.get(path)).andReturn().getResponse();
    }

    @Test
    void thePageItsScriptAndItsStyleAreServedWithoutALoginUnderAStrictCsp() throws Exception {
        for (String[] asset : new String[][]{{"/account/recover?token=abc", "text/html"}, {"/account/recover.js", "text/javascript"}, {"/account/recover.css", "text/css"}}) {
            var res = raw(asset[0]);
            assertEquals(200, res.getStatus(), asset[0]);
            assertTrue(res.getContentType().startsWith(asset[1]), res.getContentType());
            String csp = res.getHeader("Content-Security-Policy");
            assertNotNull(csp, asset[0]);
            assertTrue(csp.contains("script-src 'self'"), csp);
            assertFalse(csp.contains("unsafe-inline"), csp);
            assertFalse(csp.contains("unsafe-eval"), csp);
            assertTrue(res.getHeader("Cache-Control").contains("no-store"));
        }
        String html = raw("/account/recover").getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(html.contains("Đặt lại mật khẩu"));
        assertTrue(html.contains("<script src=\"/account/recover.js\""));
        assertFalse(html.contains("onclick"), "no inline handlers");
        assertFalse(html.replaceAll("<script src=[^>]*></script>", "").contains("<script"), "no inline script");
    }

    @Test
    void otherAccountPathsStayDenied() throws Exception {
        assertEquals(401, raw("/account/other").getStatus());
    }
}
