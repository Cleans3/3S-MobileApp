package shelftap.desktop.api;

/**
 * Answer of {@code POST /api/members}: the new id and whether the server mailed the initial password to the member.
 * {@code emailSent == false} is not an error: the desk hands the password over instead.
 */
public record CreatedMember(String memberId, boolean emailSent) {
}
