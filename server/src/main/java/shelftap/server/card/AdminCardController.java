package shelftap.server.card;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Role ADMIN only (SecurityConfig): every issued card and whether its public key is registered. No key material
 * leaves the server here; revoking a card is {@code PUT /api/cards/{cardId}/status}.
 */
@RestController
@RequestMapping("/api/admin/cards")
class AdminCardController {
    record CardRow(String cardId, UUID memberId, String fullName, String status, boolean keyRegistered, Instant issuedAt) {
    }

    private final JdbcClient jdbc;

    AdminCardController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping
    List<CardRow> cards() {
        return jdbc.sql("""
                        select c.card_id, m.id as member_id, m.full_name, c.status,
                               c.public_key_modulus is not null as has_key, c.issued_at
                        from card c join member m on m.id = c.member_id order by c.issued_at desc, c.card_id limit 1000""")
                .query((rs, n) -> new CardRow(rs.getString("card_id"), rs.getObject("member_id", UUID.class),
                        rs.getString("full_name"), rs.getString("status"), rs.getBoolean("has_key"),
                        rs.getObject("issued_at", OffsetDateTime.class).toInstant()))
                .list();
    }
}
