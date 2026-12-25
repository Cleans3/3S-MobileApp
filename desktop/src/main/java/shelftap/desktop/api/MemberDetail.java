package shelftap.desktop.api;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * {@code MemberDetail} of API.md: the full record (unmasked CCCD) the desk writes into the card profile.
 * {@code dateOfBirth}, {@code cccd} and {@code phone} are null until a member who registered in the app is identified at
 * the desk ({@code identityVerified}).
 */
public record MemberDetail(String memberId, String fullName, String email, LocalDate dateOfBirth, String cccd,
                           String phone, String memberType, String status, boolean mustChangePassword,
                           Instant createdAt, List<MemberCard> cards, boolean identityVerified, List<String> discounts) {
    public MemberDetail {
        discounts = discounts == null ? List.of() : List.copyOf(discounts);
        cards = cards == null ? List.of() : List.copyOf(cards);
    }
}
