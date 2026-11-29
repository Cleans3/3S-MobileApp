package shelftap.desktop.api;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** {@code MemberDetail} of API.md: the full record (unmasked CCCD) the desk writes into the card profile. */
public record MemberDetail(String memberId, String fullName, String email, LocalDate dateOfBirth, String cccd,
                           String phone, String memberType, String status, boolean mustChangePassword,
                           Instant createdAt, List<MemberCard> cards) {
    public MemberDetail {
        cards = cards == null ? List.of() : List.copyOf(cards);
    }
}
