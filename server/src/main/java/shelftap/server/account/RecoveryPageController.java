package shelftap.server.account;

import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

import java.io.IOException;

/**
 * The page the recovery link opens (static HTML, JS and CSS from resources/account). Served by the API because the link must work
 * wherever the API does; Caddy routes /account/* here. The CSP lets scripts and styles come from this origin only, and the page
 * reaches only this origin's API.
 */
@Hidden
@Controller
class RecoveryPageController {
    private static final String CSP = "default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'self'; img-src 'self'; "
            + "base-uri 'none'; form-action 'self'; frame-ancestors 'none'";

    @GetMapping("/account/recover")
    ResponseEntity<byte[]> page() throws IOException {
        return asset("recover.html", MediaType.TEXT_HTML);
    }

    @GetMapping("/account/recover.js")
    ResponseEntity<byte[]> script() throws IOException {
        return asset("recover.js", new MediaType("text", "javascript"));
    }

    @GetMapping("/account/recover.css")
    ResponseEntity<byte[]> style() throws IOException {
        return asset("recover.css", new MediaType("text", "css"));
    }

    private static ResponseEntity<byte[]> asset(String name, MediaType type) throws IOException {
        byte[] body = new ClassPathResource("account/" + name).getContentAsByteArray();
        return ResponseEntity.ok().contentType(new MediaType(type, java.nio.charset.StandardCharsets.UTF_8))
                .cacheControl(CacheControl.noStore()).header("Content-Security-Policy", CSP).body(body);
    }
}
