package shelftap.server.mail;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResendMailerTest {
    final JsonMapper mapper = JsonMapper.builder().build();
    HttpServer server;
    final AtomicReference<String> auth = new AtomicReference<>();
    final AtomicReference<String> path = new AtomicReference<>();
    final AtomicReference<String> body = new AtomicReference<>();
    volatile int status = 200;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            auth.set(ex.getRequestHeaders().getFirst("Authorization"));
            path.set(ex.getRequestMethod() + " " + ex.getRequestURI().getPath());
            body.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] answer = "{\"id\":\"x\"}".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(status, answer.length);
            ex.getResponseBody().write(answer);
            ex.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/emails";
    }

    @Test
    void postsTheMailToResendWithTheBearerKey() throws Exception {
        ResendMailer mailer = new ResendMailer(url(), "re_test_key", "ShelfTap <noreply@example.test>", mapper);
        assertTrue(mailer.send("reader@example.test", "Chào", "plain \"text\"", "<p>html</p>"));
        assertEquals("POST /emails", path.get());
        assertEquals("Bearer re_test_key", auth.get());
        JsonNode sent = mapper.readTree(body.get());
        assertEquals("ShelfTap <noreply@example.test>", sent.get("from").asString());
        assertEquals("reader@example.test", sent.get("to").get(0).asString());
        assertEquals(1, sent.get("to").size());
        assertEquals("Chào", sent.get("subject").asString());
        assertEquals("plain \"text\"", sent.get("text").asString());
        assertEquals("<p>html</p>", sent.get("html").asString());
    }

    @Test
    void aProviderErrorOrAnUnreachableProviderIsFalseNotAnException() {
        status = 422;
        assertFalse(new ResendMailer(url(), "k", "a@b.test", mapper).send("x@y.test", "s", "t", "h"));
        status = 500;
        assertFalse(new ResendMailer(url(), "k", "a@b.test", mapper).send("x@y.test", "s", "t", "h"));
        server.stop(0);
        assertFalse(new ResendMailer(url(), "k", "a@b.test", mapper).send("x@y.test", "s", "t", "h"));
    }

    @Test
    void theLogMailerAcceptsEverything() {
        assertTrue(new LogMailer(false).send("a@b.test", "s", "t", "h"));
        assertTrue(new LogMailer(true).send("a@b.test", "s", "t", "h"));
    }
}
