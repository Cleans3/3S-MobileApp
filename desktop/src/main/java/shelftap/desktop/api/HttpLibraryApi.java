package shelftap.desktop.api;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import java.io.IOException;
import java.math.BigInteger;
import java.net.ConnectException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.cert.CertificateException;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * {@link LibraryApi} over HTTPS with {@link HttpClient} and Jackson, per {@code server/API.md}.
 *
 * <ul>
 *   <li>Tokens live in this object's fields only, never on disk; {@link #logout()} drops them. The {@code deviceId}
 *       the refresh token is bound to is generated per instance, so a restart means a new login.</li>
 *   <li>The access token is refreshed before a call when it expires within {@link #REFRESH_MARGIN}, and once more
 *       after a 401; a second 401 is surfaced. A refresh the server refuses ends the session.</li>
 *   <li>TLS verification and host-name checks stay on; trust comes from the given {@link SSLContext} (see
 *       {@link DevTrust}). Only {@code https} base URLs are accepted, and redirects are not followed.</li>
 *   <li>Nothing is logged: passwords, tokens and admin keys never leave this class except as return values.</li>
 * </ul>
 */
public final class HttpLibraryApi implements LibraryApi {
    public static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    public static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);
    /** Refresh this long before the access token's expiry, so a call does not race it. */
    public static final Duration REFRESH_MARGIN = Duration.ofSeconds(30);

    private static final Pattern HEX_16 = Pattern.compile("[0-9A-F]{16}");
    private static final String JSON = "application/json";

    private final URI base;
    private final HttpClient http;
    private final Clock clock;
    private final String deviceId;
    private final ObjectMapper json = newObjectMapper();

    // Session state, guarded by `lock`. Refreshes run under the lock too: refresh tokens are single use.
    private final Object lock = new Object();
    private String accessToken;
    private Instant accessExpiresAt;
    private String refreshToken;
    // Written under `lock`, read without it: currentStaff() must not wait behind a refresh's network call
    // (it may be called on the JavaFX thread).
    private volatile StaffSession session;

    private record TokenPair(String accessToken, long accessExpiresIn, String refreshToken, boolean mustChangePassword) {
        @Override
        public String toString() {
            return "TokenPair[***]";
        }
    }

    private record Created(String memberId) {
    }

    private record CardIssue(String cardId, String adminKey) {
        @Override
        public String toString() {
            return "CardIssue[" + cardId + ", ***]";
        }
    }

    private record AdminResponse(String response) {
    }

    /** Talks to {@code baseUrl} (https only), trusting what {@code tls} trusts. */
    public HttpLibraryApi(URI baseUrl, SSLContext tls) {
        this(baseUrl, buildHttpClient(tls), Clock.systemUTC(), UUID.randomUUID());
    }

    HttpLibraryApi(URI baseUrl, HttpClient http, Clock clock, UUID deviceId) {
        this.base = normalizeHttpsBase(baseUrl);
        this.http = http;
        this.clock = clock;
        this.deviceId = deviceId.toString();
    }

    static HttpClient buildHttpClient(SSLContext tls) {
        return HttpClient.newBuilder()
                .sslContext(tls)
                .connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    static ObjectMapper newObjectMapper() {
        return new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    }

    static URI normalizeHttpsBase(URI baseUrl) {
        if (!"https".equalsIgnoreCase(baseUrl.getScheme())) {
            throw new IllegalArgumentException("API base URL must be https: " + baseUrl);
        }
        String s = baseUrl.toString();
        return URI.create(s.endsWith("/") ? s.substring(0, s.length() - 1) : s);
    }

    /** Creates a {@link HttpMemberSession} sharing this client's HTTPS configuration and TLS trust. */
    public HttpMemberSession newMemberSession() {
        return new HttpMemberSession(base, http, clock, UUID.randomUUID());
    }

    public URI baseUrl() {
        return base;
    }

    // ---- Auth ----

    @Override
    public void login(String username, String password) {
        // Any rejected input reads as "wrong username or password", never as a hint about which field or rule failed.
        if (username == null || username.isBlank() || password == null || password.isEmpty()) {
            throw new ApiException(401, "INVALID_CREDENTIALS");
        }
        String user = username.strip();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("username", user);
        body.put("password", password);
        body.put("deviceId", deviceId);
        // No X-Device-Integrity header: it is optional (API.md), and the desktop runs no integrity checks, so it has
        // nothing truthful to report; "ok" would be an unverified claim in the audit log.
        HttpResponse<byte[]> r = send(request("POST", "/api/staff/login", body));
        if (r.statusCode() == 400) {
            throw new ApiException(401, "INVALID_CREDENTIALS"); // e.g. a username over the server's 50-char limit
        }
        TokenPair t = read(expect(r, 200), TokenPair.class);
        synchronized (lock) {
            store(t, user);
        }
    }

    @Override
    public Optional<StaffSession> currentStaff() {
        return Optional.ofNullable(session);
    }

    /** Best effort on the server; the local tokens are dropped in any case. */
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
            // Offline logout still ends the local session; the refresh token then just expires on the server.
        }
    }

    // ---- Staff endpoints ----

    @Override
    public String createMember(NewMember m) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("fullName", m.fullName());
        body.put("email", m.email());
        body.put("dateOfBirth", m.dateOfBirth());
        body.put("cccd", m.cccd());
        body.put("phone", m.phone());
        body.put("memberType", m.memberType());
        body.put("initialPassword", m.initialPassword());
        Created c = read(expect(authed("POST", "/api/members", body), 201), Created.class);
        if (c.memberId() == null) {
            throw new ApiException(201, ApiException.UNEXPECTED_RESPONSE);
        }
        return c.memberId();
    }

    @Override
    public Page<MemberSummary> searchMembers(String q, int page, int size) {
        if (page < 0 || size < 1) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        String query = q == null ? "" : q.strip();
        String path = "/api/members?q=" + URLEncoder.encode(query, StandardCharsets.UTF_8)
                + "&page=" + page + "&size=" + Math.min(size, 50);
        return read(expect(authed("GET", path, null), 200), new TypeReference<Page<MemberSummary>>() {
        });
    }

    @Override
    public MemberDetail member(String memberId) {
        return read(expect(authed("GET", "/api/members/" + uuid(memberId), null), 200), MemberDetail.class);
    }

    @Override
    public MemberDetail updateMember(String memberId, MemberUpdate u) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("fullName", u.fullName());
        body.put("email", u.email());
        body.put("dateOfBirth", u.dateOfBirth());
        body.put("cccd", u.cccd());
        body.put("phone", u.phone());
        body.put("memberType", u.memberType());
        body.put("status", u.status());
        return read(expect(authed("PUT", "/api/members/" + uuid(memberId), body), 200), MemberDetail.class);
    }

    @Override
    public IssuedCard createCard(String memberId) {
        CardIssue c = read(expect(authed("POST", "/api/cards", Map.of("memberId", uuid(memberId))), 201), CardIssue.class);
        if (c.cardId() == null || !HEX_16.matcher(c.cardId()).matches()) {
            throw new ApiException(201, ApiException.UNEXPECTED_RESPONSE);
        }
        return new IssuedCard(c.cardId(), decodeKey(c.adminKey(), 201));
    }

    @Override
    public byte[] adminResponse(String cardId, byte[] challenge) {
        String id = cardId(cardId);
        if (challenge == null || challenge.length != 16) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        Map<String, Object> body = Map.of("challenge", Base64.getEncoder().encodeToString(challenge));
        AdminResponse r = read(expect(authed("POST", "/api/cards/" + id + "/admin-response", body), 200), AdminResponse.class);
        return decodeKey(r.response(), 200);
    }

    /** Modulus as exactly 256 unsigned big-endian bytes and exponent without leading zeros, both Base64: what CardService.registerKey parses. */
    @Override
    public void registerPublicKey(String cardId, RSAPublicKey key) {
        String id = cardId(cardId);
        if (key == null || key.getModulus().signum() <= 0 || key.getModulus().bitLength() != 2048) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("modulus", Base64.getEncoder().encodeToString(unsigned(key.getModulus(), 256)));
        body.put("exponent", Base64.getEncoder().encodeToString(unsigned(key.getPublicExponent(), 0)));
        expect(authed("PUT", "/api/cards/" + id + "/public-key", body), 204);
    }

    /** Big-endian unsigned bytes of {@code v}, left-padded to {@code length} (0: minimal length). */
    static byte[] unsigned(BigInteger v, int length) {
        byte[] b = v.toByteArray();
        int skip = b.length > 1 && b[0] == 0 ? 1 : 0;
        int n = b.length - skip;
        int out = Math.max(length, n);
        byte[] r = new byte[out];
        System.arraycopy(b, skip, r, out - n, n);
        return r;
    }

    @Override
    public CardOwner cardOwner(String cardId) {
        return read(expect(authed("GET", "/api/cards/" + cardId(cardId), null), 200), CardOwner.class);
    }

    @Override
    public void setCardStatus(String cardId, String status) {
        if (status == null || !CARD_STATUSES.contains(status)) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        expect(authed("PUT", "/api/cards/" + cardId(cardId) + "/status", Map.of("status", status)), 204);
    }

    @Override
    public List<Loan> memberLoans(String memberId) {
        return read(expect(authed("GET", "/api/members/" + uuid(memberId) + "/loans", null), 200),
                new TypeReference<List<Loan>>() {
                });
    }

    @Override
    public List<Fine> memberFines(String memberId) {
        return read(expect(authed("GET", "/api/members/" + uuid(memberId) + "/fines", null), 200),
                new TypeReference<List<Fine>>() {
                });
    }

    @Override
    public Loan deskCheckout(String memberId, String tagId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("memberId", uuid(memberId));
        body.put("tagId", tagId(tagId));
        return read(expect(authed("POST", "/api/desk/loans", body), 201), Loan.class);
    }

    @Override
    public ReturnResult deskReturn(String tagId) {
        return read(expect(authed("POST", "/api/desk/returns", Map.of("tagId", tagId(tagId))), 200), ReturnResult.class);
    }

    @Override
    public ReturnResult deskReturn(String tagId, long damageVnd) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("tagId", tagId(tagId));
        body.put("damageVnd", damageVnd);
        return read(expect(authed("POST", "/api/desk/returns", body), 200), ReturnResult.class);
    }

    @Override
    public ReturnPreview returnPreview(String tagId) {
        return read(expect(authed("GET", "/api/desk/returns/" + tagId(tagId), null), 200), ReturnPreview.class);
    }

    @Override
    public List<Ticket> tickets(String state) {
        if (state == null || !state.matches("[A-Z]{1,10}")) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        return read(expect(authed("GET", "/api/desk/tickets?state=" + state, null), 200),
                new TypeReference<List<Ticket>>() {
                });
    }

    @Override
    public Loan confirmTicket(String tagId) {
        return read(expect(authed("POST", "/api/desk/tickets/confirm", Map.of("tagId", tagId(tagId))), 200), Loan.class);
    }

    @Override
    public void cancelTicket(String loanId) {
        expect(authed("POST", "/api/desk/tickets/" + uuid(loanId) + "/cancel", null), 204);
    }

    @Override
    public List<StaffAccount> staffAccounts() {
        return read(expect(authed("GET", "/api/admin/staff", null), 200), new TypeReference<List<StaffAccount>>() {
        });
    }

    @Override
    public StaffAccount createStaff(String username, String password) {
        return read(expect(authed("POST", "/api/admin/staff", Map.of("username", username, "password", password)), 201),
                StaffAccount.class);
    }

    @Override
    public StaffAccount updateStaff(String staffId, Boolean active, String password) {
        Map<String, Object> body = new LinkedHashMap<>();
        if (active != null) {
            body.put("active", active);
        }
        if (password != null) {
            body.put("password", password);
        }
        return read(expect(authed("PUT", "/api/admin/staff/" + uuid(staffId), body), 200), StaffAccount.class);
    }

    @Override
    public Fine payFine(String fineId) {
        return read(expect(authed("POST", "/api/fines/" + uuid(fineId) + "/pay", null), 200), Fine.class);
    }

    @Override
    public Wallet memberWallet(String memberId) {
        return read(expect(authed("GET", "/api/members/" + uuid(memberId) + "/wallet", null), 200), Wallet.class);
    }

    @Override
    public Wallet cashTopup(String memberId, long amountVnd) {
        return read(expect(authed("POST", "/api/members/" + uuid(memberId) + "/wallet/cash-topup",
                Map.of("amountVnd", amountVnd)), 200), Wallet.class);
    }

    // ---- Management ----

    @Override
    public List<CatalogTitle> catalogTitles(String query) {
        return getList("/api/catalog/titles?q=" + java.net.URLEncoder.encode(query, java.nio.charset.StandardCharsets.UTF_8),
                new TypeReference<List<CatalogTitle>>() {
                });
    }

    @Override
    public CatalogTitle addTitle(TitleDraft draft) {
        return read(expect(authed("POST", "/api/catalog/titles", draft), 201), CatalogTitle.class);
    }

    @Override
    public CatalogTitle editTitle(String titleId, TitleDraft draft) {
        return read(expect(authed("PUT", "/api/catalog/titles/" + uuid(titleId), draft), 200), CatalogTitle.class);
    }

    @Override
    public List<CatalogCopy> copies(String titleId) {
        return getList("/api/catalog/titles/" + uuid(titleId) + "/copies", new TypeReference<List<CatalogCopy>>() {
        });
    }

    @Override
    public CatalogCopy addCopy(String titleId, String barcode, String shelf) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("barcode", barcode);
        body.put("shelf", shelf);
        return read(expect(authed("POST", "/api/catalog/titles/" + uuid(titleId) + "/copies", body), 201), CatalogCopy.class);
    }

    @Override
    public CatalogCopy editCopy(String copyId, String shelf, String status) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("shelf", shelf);
        body.put("status", status);
        return read(expect(authed("PUT", "/api/catalog/copies/" + uuid(copyId), body), 200), CatalogCopy.class);
    }

    @Override
    public List<OverdueRow> overdueReport() {
        return getList("/api/reports/overdue", new TypeReference<List<OverdueRow>>() {
        });
    }

    @Override
    public List<FineRow> fineReport(boolean unpaidOnly) {
        return getList("/api/reports/fines?unpaid=" + unpaidOnly, new TypeReference<List<FineRow>>() {
        });
    }

    @Override
    public List<TitleCount> popularTitles(int days) {
        return getList("/api/reports/popular-titles?days=" + days, new TypeReference<List<TitleCount>>() {
        });
    }

    @Override
    public List<MemberCount> activeMembers(int days) {
        return getList("/api/reports/active-members?days=" + days, new TypeReference<List<MemberCount>>() {
        });
    }

    @Override
    public LoanTerms loanTerms() {
        return read(expect(authed("GET", "/api/admin/policy", null), 200), LoanTerms.class);
    }

    @Override
    public LoanTerms saveLoanTerms(LoanTerms terms) {
        return read(expect(authed("PUT", "/api/admin/policy", terms), 200), LoanTerms.class);
    }

    @Override
    public List<CardRow> allCards() {
        return getList("/api/admin/cards", new TypeReference<List<CardRow>>() {
        });
    }

    @Override
    public List<AuditRow> recentAudit(int limit) {
        return getList("/api/admin/audit?limit=" + limit, new TypeReference<List<AuditRow>>() {
        });
    }

    @Override
    public List<ShelfBook> shelfBooks() {
        HttpResponse<byte[]> r = send(request("GET", "/api/dev/books", null));
        return r.statusCode() == 200 ? read(r, new TypeReference<List<ShelfBook>>() {
        }) : List.of();
    }

    private <T> T getList(String path, TypeReference<T> type) {
        return read(expect(authed("GET", path, null), 200), type);
    }

    // ---- Tokens ----

    /** Sends an authenticated call; on 401 refreshes once (unless another call already did) and retries once. */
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
            if (!clock.instant().isBefore(accessExpiresAt.minus(REFRESH_MARGIN))) {
                try {
                    refresh();
                } catch (ApiException e) {
                    // An early refresh that failed for a transient reason (network, 429, 5xx) leaves the session in
                    // place; the current token still works until it actually expires.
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
            } // else another thread refreshed meanwhile; retry with its token
            return accessToken;
        }
    }

    /** Caller holds {@code lock}. A refusal from the server ends the session; a network failure does not. */
    private void refresh() {
        if (refreshToken == null) {
            clear();
            throw new ApiException(0, ApiException.NOT_LOGGED_IN);
        }
        String user = session == null ? null : session.username();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("refreshToken", refreshToken);
        body.put("deviceId", deviceId);
        HttpResponse<byte[]> r = send(request("POST", "/api/auth/refresh", body));
        if (r.statusCode() != 200) {
            ApiException e = error(r);
            if (r.statusCode() == 400 || r.statusCode() == 401 || r.statusCode() == 403) {
                clear();
            }
            throw e;
        }
        store(read(r, TokenPair.class), user);
    }

    private void store(TokenPair t, String username) {
        if (t.accessToken() == null || t.refreshToken() == null || t.accessExpiresIn() <= 0) {
            throw new ApiException(200, ApiException.UNEXPECTED_RESPONSE);
        }
        accessToken = t.accessToken();
        accessExpiresAt = clock.instant().plusSeconds(t.accessExpiresIn());
        refreshToken = t.refreshToken();
        JsonNode claims = claims(t.accessToken());
        session = new StaffSession(username, text(claims, "sub"), text(claims, "role"));
    }

    private void clear() {
        accessToken = null;
        accessExpiresAt = null;
        refreshToken = null;
        session = null;
    }

    /** The JWT payload, read for display only (who is logged in); the server is what verifies the signature. */
    private JsonNode claims(String jwt) {
        String[] parts = jwt.split("\\.");
        if (parts.length != 3) {
            return null;
        }
        try {
            return json.readTree(Base64.getUrlDecoder().decode(parts[1]));
        } catch (IOException | IllegalArgumentException e) {
            return null;
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node == null ? null : node.get(field);
        return v == null || !v.isTextual() ? null : v.asText();
    }

    // ---- HTTP plumbing ----

    private HttpRequest.Builder request(String method, String path, Object body) {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path))
                .timeout(REQUEST_TIMEOUT)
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
            throw new ApiException(0, isTlsFailure(e) ? ApiException.TLS_ERROR : ApiException.NETWORK_ERROR, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(0, ApiException.NETWORK_ERROR, e);
        }
    }

    static boolean isTlsFailure(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SSLException || t instanceof CertificateException) {
                return true;
            }
            if (t instanceof ConnectException) {
                return false;
            }
        }
        return false;
    }

    private HttpResponse<byte[]> expect(HttpResponse<byte[]> r, int status) {
        if (r.statusCode() == status) {
            return r;
        }
        if (r.statusCode() >= 200 && r.statusCode() < 300) {
            throw new ApiException(r.statusCode(), ApiException.UNEXPECTED_RESPONSE);
        }
        throw error(r);
    }

    /** Maps a problem+json answer to its {@code code}; falls back on the status when there is none. */
    private ApiException error(HttpResponse<byte[]> r) {
        return mapError(r, json);
    }

    static ApiException mapError(HttpResponse<byte[]> r, ObjectMapper mapper) {
        int status = r.statusCode();
        if (status >= 500) {
            // The server's 500 says INTERNAL_ERROR; the client documents every 5xx as SERVER_ERROR.
            return new ApiException(status, ApiException.SERVER_ERROR);
        }
        String code = null;
        try {
            JsonNode body = mapper.readTree(r.body());
            code = text(body, "code");
        } catch (IOException | RuntimeException ignored) {
            // not JSON: fall through to the status
        }
        if (code == null || !code.matches("[A-Z_]{1,40}")) {
            code = switch (status) {
                case 400 -> "VALIDATION_FAILED";
                case 401 -> "TOKEN_INVALID";
                case 403 -> "FORBIDDEN";
                case 404 -> "NOT_FOUND";
                case 409 -> "CONFLICT";
                case 429 -> "RATE_LIMITED";
                default -> ApiException.UNEXPECTED_RESPONSE;
            };
        }
        return new ApiException(status, code);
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

    /** A 16-byte Base64 value (an admin key at issue, an admin response); anything else is an unexpected response. */
    private static byte[] decodeKey(String base64, int status) {
        try {
            byte[] key = base64 == null ? null : Base64.getDecoder().decode(base64);
            if (key == null || key.length != 16) {
                throw new ApiException(status, ApiException.UNEXPECTED_RESPONSE);
            }
            return key;
        } catch (IllegalArgumentException e) {
            throw new ApiException(status, ApiException.UNEXPECTED_RESPONSE);
        }
    }

    /** Client-side check, so an id can never change the request path. */
    static String uuid(String id) {
        try {
            return UUID.fromString(id == null ? "" : id.strip()).toString();
        } catch (IllegalArgumentException e) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
    }

    static String cardId(String cardId) {
        String id = cardId == null ? "" : cardId.strip().toUpperCase(Locale.ROOT);
        if (!HEX_16.matcher(id).matches()) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        return id;
    }

    static String tagId(String tagId) {
        String id = tagId == null ? "" : tagId.strip().toUpperCase(Locale.ROOT);
        if (!HEX_16.matcher(id).matches()) {
            throw new ApiException(400, "VALIDATION_FAILED");
        }
        return id;
    }
}
