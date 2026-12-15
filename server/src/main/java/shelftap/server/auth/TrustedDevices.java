package shelftap.server.auth;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import shelftap.server.config.ShelfTapProperties;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

/**
 * Phones where a member signed in with the password (table {@code trusted_device}). A plain card tap proves only that someone holds
 * the card, and the card refuses PIN entry over NFC, so the server accepts such a tap only from a phone the member already proved
 * with the password, within {@code shelftap.auth.trusted-device-age} (SEC-119).
 */
@Component
public class TrustedDevices {
    private final JdbcClient jdbc;
    private final Clock clock;
    private final Duration maxAge;

    TrustedDevices(JdbcClient jdbc, Clock clock, ShelfTapProperties props) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.maxAge = props.auth().trustedDeviceAge();
    }

    /** After a successful password login from this device. */
    public void trust(UUID memberId, UUID deviceId) {
        jdbc.sql("""
                        insert into trusted_device (member_id, device_id, trusted_at) values (:m, :d, :at)
                        on conflict (member_id, device_id) do update set trusted_at = excluded.trusted_at""")
                .param("m", memberId).param("d", deviceId).param("at", now()).update();
    }

    public boolean isTrusted(UUID memberId, UUID deviceId) {
        return jdbc.sql("select count(*) from trusted_device where member_id = :m and device_id = :d and trusted_at > :since")
                .param("m", memberId).param("d", deviceId).param("since", now().minus(maxAge)).query(Long.class).single() > 0;
    }

    /** The device behind one session (refresh token family) is no longer trusted. */
    public void forgetDeviceOf(UUID memberId, UUID familyId) {
        jdbc.sql("""
                        delete from trusted_device where member_id = :m
                        and device_id in (select device_id from refresh_token where family_id = :f and subject_type = 'MEMBER' and subject_id = :m)""")
                .param("m", memberId).param("f", familyId).update();
    }

    /** Every device except the one behind {@code keepFamily} (null: every device). */
    public void forgetAllBut(UUID memberId, UUID keepFamily) {
        jdbc.sql("""
                        delete from trusted_device where member_id = :m
                        and device_id not in (select device_id from refresh_token where family_id = :f and subject_type = 'MEMBER' and subject_id = :m)""")
                .param("m", memberId).param("f", keepFamily == null ? new UUID(0, 0) : keepFamily).update();
    }

    private OffsetDateTime now() {
        return OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }
}
