package shelftap.server.mail;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/** Resend over its REST API (POST /emails, Bearer key) with the JDK HTTP client: 5 s timeout, no retry, never throws. */
public class ResendMailer implements Mailer {
    private static final Logger log = LoggerFactory.getLogger(ResendMailer.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    private final URI endpoint;
    private final String apiKey;
    private final String from;
    private final JsonMapper mapper;

    public ResendMailer(String endpoint, String apiKey, String from, JsonMapper mapper) {
        this.endpoint = URI.create(endpoint);
        this.apiKey = apiKey;
        this.from = from;
        this.mapper = mapper;
    }

    @Override
    public boolean send(String to, String subject, String text, String html) {
        try {
            String body = mapper.writeValueAsString(Map.of("from", from, "to", List.of(to), "subject", subject, "text", text, "html", html));
            HttpRequest request = HttpRequest.newBuilder(endpoint).timeout(TIMEOUT)
                    .header("Authorization", "Bearer " + apiKey).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            int status = http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            if (status / 100 != 2) {
                log.warn("mail provider answered HTTP {}", status); // never the body: it can echo the address
            }
            return status / 100 == 2;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (IOException | RuntimeException e) {
            log.warn("mail send failed: {}", e.getClass().getSimpleName());
            return false;
        }
    }
}
