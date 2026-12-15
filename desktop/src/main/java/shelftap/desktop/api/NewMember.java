package shelftap.desktop.api;

import java.time.LocalDate;

/**
 * Body of {@code POST /api/members}. Server rules: {@code cccd} 12 digits, {@code phone} {@code +?\d{8,15}},
 * {@code dateOfBirth} in the past, {@code memberType} one of {@link LibraryApi#MEMBER_TYPES},
 * {@code initialPassword} 15..128 chars (server policy, not a common password) (the member must change it on first login).
 */
public record NewMember(String fullName, String email, LocalDate dateOfBirth, String cccd, String phone,
                        String memberType, String initialPassword) {
    /** Keeps the initial password out of logs and exception messages. */
    @Override
    public String toString() {
        return "NewMember[fullName=" + fullName + ", email=" + email + ", memberType=" + memberType + ", initialPassword=***]";
    }
}
