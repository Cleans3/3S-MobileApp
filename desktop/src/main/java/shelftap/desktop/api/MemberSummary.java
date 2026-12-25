package shelftap.desktop.api;

import java.util.List;

/**
 * {@code MemberSummary} of API.md, one row of a member search. {@code cccdMasked} looks like {@code ********1234} and is
 * null for a member who registered in the app and has not been identified at the desk ({@code identityVerified} false).
 */
public record MemberSummary(String memberId, String fullName, String email, String memberType, String status,
                            String cccdMasked, boolean identityVerified, List<String> discounts) {
    public MemberSummary {
        discounts = discounts == null ? List.of() : List.copyOf(discounts);
    }
}
