package shelftap.desktop.api;

/** {@code MemberSummary} of API.md, one row of a member search. {@code cccdMasked} looks like {@code ********1234}. */
public record MemberSummary(String memberId, String fullName, String email, String memberType, String status,
                            String cccdMasked) {
}
