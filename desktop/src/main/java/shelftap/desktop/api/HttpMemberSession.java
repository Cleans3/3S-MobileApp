package shelftap.desktop.api;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * {@link MemberSession} over HTTPS with {@link HttpClient} and Jackson, reusing {@link DevTrust} and the same
 * TLS/hostname-checked {@link HttpClient} setup as {@link HttpLibraryApi}.
 *
 * <p>Tokens live strictly in RAM (never written to disk). {@link #logout()} wipes them immediately and sends
 * {@code POST /api/auth/logout} best-effort.
 */
public final class HttpMemberSession implements MemberSession {
    private static final String JSON = "application/json";

    private final URI base;
    private final HttpClient http;
    private final Clock clock;
    private final String deviceId;
    private final ObjectMapper json = HttpLibraryApi.newObjectMapper();

    private final Object lock = new Object();
    private String accessToken;
    private Instant accessExpiresAt;
    private String refreshToken;
    private volatile boolean active;

    private record ChallengeResponse(String nonce) {
    }

    private record TokenPair(String accessToken, long accessExpiresIn, String refreshToken, boolean mustChangePassword) {
        @Override
        public String toString() {
            return "TokenPair[***]";
        }
    }

    /** Talks to {@code baseUrl} (https only), trusting what {@code tls} trusts (same as {@link HttpLibraryApi}). */
    public HttpMemberSession(URI baseUrl, SSLContext tls) {
        this(baseUrl, HttpLibraryApi.buildHttpClient(tls), Clock.systemUTC(), UUID.randomUUID());
    }

    HttpMemberSession(URI baseUrl, HttpClient http, Clock clock, UUID deviceId) {
        this.base = HttpLibraryApi.normalizeHttpsBase(baseUrl);
        this.http = http;
        this.clock = clock;
        this.deviceId = deviceId.toString();
    }

    @Override
    public byte[] cardChallenge(String cardId) {
        String id = HttpLibraryApi.cardId(cardId);
        ChallengeResponse res = read(expect(send(request("POST", "/api/cards/" + id + "/challenge", null)), 200),
                ChallengeResponse.class);
        try {
            byte[] nonce = res.nonce() == null ? null : Base64.getDecoder().decode(res.nonce());
            if (nonce == null || nonce.length != 32) {
                throw new ApiException(200, ApiException.UNEXPECTED_RESPONSE);
            }
            return nonce;
        } catch (IllegalArgumentException e) {
            throw new ApiException(200, ApiException.UNEXPECTED_RESPONSE, e);
        }
    }

    @Override
    public void cardAuth(String cardId, byte[] nonce, byte[] signature) {
        String id = HttpLibraryApi.cardId(cardId);
        if (nonce == null || nonce.length != 32 || signature == null || signature.length != 256) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("nonce", Base64.getEncoder().encodeToString(nonce));
        body.put("signature", Base64.getEncoder().encodeToString(signature));
        body.put("deviceId", deviceId);
        TokenPair tokens = read(expect(send(request("POST", "/api/cards/" + id + "/auth", body)), 200), TokenPair.class);
        synchronized (lock) {
            store(tokens);
        }
    }

    @Override
    public boolean isActive() {
        return active;
    }

    @Override
    public Me me() {
        return read(expect(authed("GET", "/api/me", null), 200), Me.class);
    }

    @Override
    public List<Loan> myLoans() {
        return read(expect(authed("GET", "/api/me/loans", null), 200), new TypeReference<List<Loan>>() {
        });
    }

    @Override
    public List<Fine> myFines() {
        return read(expect(authed("GET", "/api/me/fines", null), 200), new TypeReference<List<Fine>>() {
        });
    }

    @Override
    public Loan borrow(String tagId) {
        return read(expect(authed("POST", "/api/loans", Map.of("tagId", HttpLibraryApi.tagId(tagId))), 201), Loan.class);
    }

    @Override
    public Loan renew(String loanId) {
        return read(expect(authed("POST", "/api/loans/" + HttpLibraryApi.uuid(loanId) + "/renew", null), 200), Loan.class);
    }

    @Override
    public BookOffer bookOffer(String tagId) {
        return read(expect(authed("GET", "/api/me/books/" + HttpLibraryApi.tagId(tagId), null), 200), BookOffer.class);
    }

    @Override
    public List<Loan> requestLoans(List<String> tagIds, byte[] nonce, byte[] signature) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("tagIds", tagIds.stream().map(HttpLibraryApi::tagId).toList());
        body.put("cardNonce", Base64.getEncoder().encodeToString(nonce));
        body.put("cardSignature", Base64.getEncoder().encodeToString(signature));
        return read(expect(authed("POST", "/api/me/loan-requests", body), 201), new TypeReference<List<Loan>>() {
        });
    }

    private record GateAnswer(String tagId, boolean onLoan) {
    }

    @Override
    public boolean bookMayLeave(String gateKey, String tagId) {
        if (gateKey == null || gateKey.isBlank()) {
            throw new ApiException(0, "GATE_KEY_MISSING");
        }
        return read(expect(send(request("GET", "/api/gate/" + HttpLibraryApi.tagId(tagId), null).header("X-Gate-Key", gateKey)), 200),
                GateAnswer.class).onLoan();
    }

    @Override
    public void reportBlocked() {
        expect(authed("POST", "/api/me/card/blocked", null), 204);
    }

    @Override
    public Wallet wallet() {
        return read(expect(authed("GET", "/api/me/wallet", null), 200), Wallet.class);
    }

    @Override
    public Topup createTopup(long amountVnd) {
        return read(expect(authed("POST", "/api/me/topups", Map.of("amountVnd", amountVnd)), 201), Topup.class);
    }

    @Override
    public Topup topupStatus(String topupId) {
        return read(expect(authed("GET", "/api/me/topups/" + HttpLibraryApi.uuid(topupId), null), 200), Topup.class);
    }

    /** Dev profile only; sent without a bearer token because the real thing is a bank webhook, not a member call. */
    @Override
    public Topup devConfirmTopup(String topupId) {
        return read(expect(send(request("POST", "/api/dev/topups/" + HttpLibraryApi.uuid(topupId) + "/confirm", null)), 200),
                Topup.class);
    }

    @Override
    public Topup createTopup(long amountVnd, byte[] nonce, byte[] signature) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("amountVnd", amountVnd);
        body.put("cardNonce", Base64.getEncoder().encodeToString(nonce));
        body.put("cardSignature", Base64.getEncoder().encodeToString(signature));
        return read(expect(authed("POST", "/api/me/topups", body), 201), Topup.class);
    }

    @Override
    public Fine payFineFromBalance(String fineId, byte[] nonce, byte[] signature) {
        Map<String, Object> body = Map.of("cardNonce", Base64.getEncoder().encodeToString(nonce),
                "cardSignature", Base64.getEncoder().encodeToString(signature));
        return read(expect(authed("POST", "/api/me/fines/" + HttpLibraryApi.uuid(fineId) + "/pay-from-balance", body), 200),
                Fine.class);
    }

    @Override
    public Fine payFineFromBalance(String fineId) {
        return read(expect(authed("POST", "/api/me/fines/" + HttpLibraryApi.uuid(fineId) + "/pay-from-balance", null), 200),
                Fine.class);
    }

    @Override
    public void logout() {
        String refresh;
        synchronized (lock) {
            refresh = refreshToken;
            clear();
        }
        if (refresh == null) {
            return;
        }
        try {
            send(request("POST", "/api/auth/logout", Map.of("refreshToken", refresh)));
        } catch (ApiException ignored) {
            // Local tokens are already wiped; server token will simply expire if offline.
        }
    }

    // ---- Tokens ----

    private HttpResponse<byte[]> authed(String method, String path, Object body) {
        String token = freshAccessToken();
        HttpResponse<byte[]> r = send(request(method, path, body).header("Authorization", "Bearer " + token));
        if (r.statusCode() == 401) {
            String retryToken = refreshAfter401(token);
            r = send(request(method, path, body).header("Authorization", "Bearer " + retryToken));
        }
        return r;
    }

    private String freshAccessToken() {
        synchronized (lock) {
            if (accessToken == null) {
                throw new ApiException(0, ApiException.NOT_LOGGED_IN);
            }
            if (!clock.instant().isBefore(accessExpiresAt.minus(HttpLibraryApi.REFRESH_MARGIN))) {
                try {
                    refresh();
                } catch (ApiException e) {
                    if (accessToken == null || !clock.instant().isBefore(accessExpiresAt)) {
                        throw e;
                    }
                }
            }
            return accessToken;
        }
    }

    private String refreshAfter401(String rejected) {
        synchronized (lock) {
            if (accessToken == null) {
                throw new ApiException(401, "TOKEN_INVALID");
            }
            if (accessToken.equals(rejected)) {
                refresh();
            }
            return accessToken;
        }
    }

    private void refresh() {
        if (refreshToken == null) {
            clear();
            throw new ApiException(0, ApiException.NOT_LOGGED_IN);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("refreshToken", refreshToken);
        body.put("deviceId", deviceId);
        HttpResponse<byte[]> r = send(request("POST", "/api/auth/refresh", body));
        if (r.statusCode() != 200) {
            ApiException e = HttpLibraryApi.mapError(r, json);
            if (r.statusCode() == 400 || r.statusCode() == 401 || r.statusCode() == 403) {
                clear();
            }
            throw e;
        }
        store(read(r, TokenPair.class));
    }

    private void store(TokenPair t) {
        if (t.accessToken() == null || t.refreshToken() == null || t.accessExpiresIn() <= 0) {
            throw new ApiException(200, ApiException.UNEXPECTED_RESPONSE);
        }
        accessToken = t.accessToken();
        accessExpiresAt = clock.instant().plusSeconds(t.accessExpiresIn());
        refreshToken = t.refreshToken();
        active = true;
    }

    private void clear() {
        accessToken = null;
        accessExpiresAt = null;
        refreshToken = null;
        active = false;
    }

    // ---- HTTP plumbing ----

    private HttpRequest.Builder request(String method, String path, Object body) {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path))
                .timeout(HttpLibraryApi.REQUEST_TIMEOUT)
                .header("Accept", JSON + ", application/problem+json");
        if (body == null) {
            return b.method(method, HttpRequest.BodyPublishers.noBody());
        }
        try {
            return b.header("Content-Type", JSON)
                    .method(method, HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body)));
        } catch (IOException e) {
            throw new IllegalStateException("cannot encode request body", e);
        }
    }

    private HttpResponse<byte[]> send(HttpRequest.Builder request) {
        try {
            return http.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
        } catch (HttpTimeoutException e) {
            throw new ApiException(0, ApiException.TIMEOUT, e);
        } catch (IOException e) {
            throw new ApiException(0, HttpLibraryApi.isTlsFailure(e) ? ApiException.TLS_ERROR : ApiException.NETWORK_ERROR, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(0, ApiException.NETWORK_ERROR, e);
        }
    }

    private HttpResponse<byte[]> expect(HttpResponse<byte[]> r, int status) {
        if (r.statusCode() == status) {
            return r;
        }
        if (r.statusCode() >= 200 && r.statusCode() < 300) {
            throw new ApiException(r.statusCode(), ApiException.UNEXPECTED_RESPONSE);
        }
        throw HttpLibraryApi.mapError(r, json);
    }

    private <T> T read(HttpResponse<byte[]> r, Class<T> type) {
        try {
            T value = json.readValue(r.body(), type);
            if (value == null) {
                throw new ApiException(r.statusCode(), ApiException.UNEXPECTED_RESPONSE);
            }
            return value;
        } catch (IOException e) {
            throw new ApiException(r.statusCode(), ApiException.UNEXPECTED_RESPONSE, e);
        }
    }

    private <T> T read(HttpResponse<byte[]> r, TypeReference<T> type) {
        try {
            T value = json.readValue(r.body(), type);
            if (value == null) {
                throw new ApiException(r.statusCode(), ApiException.UNEXPECTED_RESPONSE);
            }
            return value;
        } catch (IOException e) {
            throw new ApiException(r.statusCode(), ApiException.UNEXPECTED_RESPONSE, e);
        }
    }
}
