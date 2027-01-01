package shelftap.desktop.api;

import java.time.LocalDate;

/**
 * Body of {@code PUT /api/members/{memberId}}. Same field rules as {@link NewMember}; {@code status} is {@code ACTIVE} or
 * {@code SUSPENDED}. The password, wallet and fee date are not part of it.
 */
public record MemberUpdate(String fullName, String email, LocalDate dateOfBirth, String cccd, String phone,
                           String memberType, String status) {
    public static final String ACTIVE = "ACTIVE";
    public static final String SUSPENDED = "SUSPENDED";
}
