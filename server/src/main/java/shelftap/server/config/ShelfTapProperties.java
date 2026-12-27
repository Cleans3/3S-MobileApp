package shelftap.server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;
import shelftap.server.member.Member;

import java.time.Duration;
import java.time.ZoneId;
import java.util.Collection;
import java.util.EnumMap;
import java.util.Map;

/** Every tunable of the server. Policy defaults are SPEC.md §6.2; secrets have no default and fail startup when missing. */
@ConfigurationProperties("shelftap")
public record ShelfTapProperties(
        @DefaultValue Jwt jwt,
        @DefaultValue Master master,
        @DefaultValue Gate gate,
        @DefaultValue Pii pii,
        @DefaultValue Loan loan,
        @DefaultValue Auth auth,
        @DefaultValue RateLimit rateLimit,
        @DefaultValue Privacy privacy,
        @DefaultValue RequestLog requestLog,
        @DefaultValue Cccd cccd,
        @DefaultValue Fees fees,
        @DefaultValue Wallet wallet,
        @DefaultValue Mail mail,
        /** Base URL of links in mails (https://host, no path); empty = {@link #webOrigin}. */
        @DefaultValue("") String publicUrl,
        /** The one origin the staff web UI is served from (https://host, no path). Cookie-mode requests must carry exactly this Origin; empty = cookie mode off. */
        @DefaultValue("") String webOrigin,
        @DefaultValue("Asia/Ho_Chi_Minh") ZoneId libraryZone,
        @DefaultValue("16KB") DataSize maxRequestBody) {

    /**
     * The mail provider. Both SMTP values select Gmail SMTP (mail/SmtpMailer); else a non-blank {@code resendApiKey}
     * selects Resend (mail/ResendMailer); else the log mailer (mail/LogMailer).
     */
    public record Mail(@DefaultValue("") String resendApiKey,
                       @DefaultValue("ShelfTap <onboarding@resend.dev>") String from,
                       @DefaultValue("") String smtpUser,
                       @DefaultValue("") String smtpPassword) {
        public Mail {
            resendApiKey = resendApiKey == null ? "" : resendApiKey;
            from = from == null || from.isBlank() ? "ShelfTap <onboarding@resend.dev>" : from;
            smtpUser = smtpUser == null ? "" : smtpUser.strip();
            // Google shows app passwords in groups of four separated by spaces.
            smtpPassword = smtpPassword == null ? "" : smtpPassword.replaceAll("\\s+", "");
        }

        @Override
        public String toString() {
            return "Mail[resendApiKey=" + (resendApiKey.isEmpty() ? "" : "<set>")
                    + ", from=" + from
                    + ", smtpUser=" + (smtpUser.isEmpty() ? "" : "<set>")
                    + ", smtpPassword=" + (smtpPassword.isEmpty() ? "" : "<set>") + "]";
        }
    }

    /** Where links in mails point: SHELFTAP_PUBLIC_URL, else the web origin, without a trailing slash. */
    public String publicBaseUrl() {
        String url = publicUrl.isBlank() ? webOrigin : publicUrl;
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    /** HS256 signing key for access tokens. */
    public record Jwt(String key,
                      @DefaultValue("PT15M") Duration accessTtl,
                      @DefaultValue("P30D") Duration refreshTtl,
                      /** A session ends this long after its login however often it is refreshed (ASVS 10.4.8, NIST SP 800-63B-4 overall timeout). */
                      @DefaultValue("P90D") Duration refreshAbsoluteTtl,
                      @DefaultValue("shelftap") String issuer,
                      /** The service the token is for (RFC 9068 `aud`); a token for another audience is refused. */
                      @DefaultValue("shelftap-api") String audience) {
        public Jwt {
            Secrets.check("SHELFTAP_JWT_KEY", key);
        }

        public byte[] keyBytes() {
            return Secrets.decode(key);
        }
    }

    /** K_master: derives every card's admin key (card-spec §2). */
    public record Master(String key) {
        public Master {
            Secrets.check("SHELFTAP_MASTER_KEY", key);
        }

        public byte[] keyBytes() {
            return Secrets.decode(key);
        }
    }

    /** Shared secret of the gate device, sent as X-Gate-Key. */
    public record Gate(String key) {
        public Gate {
            Secrets.check("SHELFTAP_GATE_KEY", key);
        }
    }

    /** Encrypts personal data at rest: the member's CCCD (AES-256-GCM) and its blind index (HMAC-SHA-256), see PiiCipher. */
    public record Pii(String key) {
        public Pii {
            Secrets.check("SHELFTAP_PII_KEY", key);
        }

        public byte[] keyBytes() {
            return Secrets.decode(key);
        }
    }

    public record Loan(@DefaultValue("14") int days,
                       @DefaultValue("5") int maxLoans,
                       @DefaultValue("1") int maxRenewals,
                       @DefaultValue("1000") int finePerDayVnd,
                       @DefaultValue("P3D") Duration reservationHold,
                       @DefaultValue("P2D") Duration shelfHold,
                       @DefaultValue("5") int maxShelfHolds,
                       /** What a lost or badly damaged book costs when its title has no price of its own. */
                       @DefaultValue("150000") int replacementDefaultVnd,
                       /** Minor damage costs this part of the price. */
                       @DefaultValue("30") int minorDamagePercent,
                       /** A loan this long overdue is reported lost by the maintenance run, once. */
                       @DefaultValue("P30D") Duration suspectLostAfter) {
        public Loan {
            if (replacementDefaultVnd < 1000 || replacementDefaultVnd > 10_000_000 || minorDamagePercent < 0 || minorDamagePercent > 100) {
                throw new IllegalStateException("shelftap.loan: replacement-default-vnd is 1000..10000000 and minor-damage-percent 0..100");
            }
        }

        /** What losing a book costs; {@code titlePrice} null = the title has none. */
        public long replacementVnd(Integer titlePrice) {
            return titlePrice == null ? replacementDefaultVnd : titlePrice;
        }

        /** Rounded to 1000. */
        public long minorDamageVnd(long price) {
            return Math.round(price * minorDamagePercent / 100_000.0) * 1000;
        }
    }

    public record Auth(@DefaultValue("5") int maxFailedLogins,
                       @DefaultValue("PT15M") Duration lockoutWindow,
                       /** Signed-in sessions per member; a login beyond it ends the least recently used one. */
                       @DefaultValue("5") int maxSessions,
                       /** How old the password login behind a token may be for the actions that need a fresh one (history, privacy, ending sessions). */
                       @DefaultValue("PT15M") Duration stepUpAge,
                       /** Staff: a refresh token is good this long after its last use, and a session ends this long after its login (no sliding 30/90 days for staff). */
                       @DefaultValue("PT12H") Duration staffRefreshIdle,
                       @DefaultValue("PT24H") Duration staffRefreshAbsolute,
                       /** How old a staff password login may be for the money, card and staff-admin actions. */
                       @DefaultValue("PT5M") Duration staffStepUpAge,
                       /** Failed logins for one account from all addresses together before it is locked for everybody (the per-address limit is maxFailedLogins). */
                       @DefaultValue("50") int maxFailedLoginsPerAccount,
                       /** A plain card tap logs in only on a phone with a password login of the member this recent (TrustedDevices). */
                       @DefaultValue("P90D") Duration trustedDeviceAge,
                       /** A member changes the password at most this often (the recovery link and a forced first change are exempt). */
                       @DefaultValue("P10D") Duration passwordChangeInterval) {
    }

    public record RateLimit(@DefaultValue("20") int maxRequests,
                            @DefaultValue("PT1M") Duration window,
                            /** Requests a signed-in caller (by token subject) may make per window. */
                            @DefaultValue("120") int userMaxRequests,
                            /** Per address, for GET /api/gate/*: a gate polls often, so more than the credential routes. */
                            @DefaultValue("300") int gateMaxRequests,
                            /** Per address, for the unauthenticated catalog reads (/api/titles, /api/catalog). */
                            @DefaultValue("120") int publicMaxRequests) {
    }

    /** Simulated money. The cap only bites on the dev confirm route, which exists in profile dev only. */
    public record Wallet(@DefaultValue("5000000") long devTopupDailyCap) {
    }

    /** CCCD chip login: resource pattern of the trusted CSCA certificates (PEM). */
    public record Cccd(@DefaultValue("classpath:cccd/csca/*.pem") String csca) {
    }

    /** De-identification (Law 91/2025/QH15 Điều 2 khoản 11; data kept only as long as the purpose needs): returned loans lose their member link after this long. */
    public record Privacy(@DefaultValue("P365D") Duration historyRetention,
                          /** After this long an audit row loses actor, IP, device and a member-id target (the event stays). The database allows it from 30 days. */
                          @DefaultValue("P365D") Duration auditRetention) {
        public Privacy {
            if (auditRetention.compareTo(Duration.ofDays(30)) < 0) {
                throw new IllegalStateException("shelftap.privacy.audit-retention must be at least 30 days (the database refuses to clear younger rows)");
            }
        }
    }

    /** The request log is deleted after this long (API.md "Request log"). */
    public record RequestLog(@DefaultValue("P30D") Duration retention) {
    }

    /** Annual membership fee (VND/year): one base fee less the member's biggest discount, in percent. */
    public record Fees(@DefaultValue("100000") long annualBaseVnd, Map<Member.Discount, Integer> discountPercent) {
        public Fees {
            Map<Member.Discount, Integer> merged = new EnumMap<>(Member.Discount.class);
            merged.put(Member.Discount.STUDENT, 50);
            merged.put(Member.Discount.STAFF, 100);
            if (discountPercent != null) {
                merged.putAll(discountPercent);
            }
            if (annualBaseVnd < 0 || merged.values().stream().anyMatch(v -> v < 0 || v > 100)) {
                throw new IllegalStateException("shelftap.fees: the base fee cannot be negative and a discount is 0..100 percent");
            }
            discountPercent = Map.copyOf(merged);
        }

        /** The biggest of the discounts; they never add up. */
        public int percentFor(Collection<Member.Discount> discounts) {
            return discounts.stream().mapToInt(d -> discountPercent.get(d)).max().orElse(0);
        }

        public long annualFor(Collection<Member.Discount> discounts) {
            return annualBaseVnd * (100 - percentFor(discounts)) / 100;
        }

        public long annualFor(Member member) {
            return annualFor(member.discounts());
        }
    }
}
