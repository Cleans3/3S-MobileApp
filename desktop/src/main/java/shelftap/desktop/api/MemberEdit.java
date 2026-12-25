package shelftap.desktop.api;

import java.time.LocalDate;
import java.util.List;

/** Body of {@code PUT /api/members/{memberId}}: the fields of {@link NewMember} without the initial password. */
public record MemberEdit(String fullName, String email, LocalDate dateOfBirth, String cccd, String phone,
                         List<String> discounts) {
}
