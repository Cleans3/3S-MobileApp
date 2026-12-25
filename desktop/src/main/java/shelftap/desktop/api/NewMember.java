package shelftap.desktop.api;

import java.time.LocalDate;
import java.util.List;

/**
 * Body of {@code POST /api/members}. Server rules: {@code cccd} 12 digits, {@code phone} {@code +?\d{8,15}},
 * {@code dateOfBirth} in the past, {@code discounts} from {@link LibraryApi#DISCOUNTS} (empty: none),
 * {@code initialPassword} 8..128 chars (server policy, not a common password) (the member must change it on first login).
 */
public record NewMember(String fullName, String email, LocalDate dateOfBirth, String cccd, String phone,
                        List<String> discounts, String initialPassword) {
    /** Keeps the initial password out of logs and exception messages. */
    @Override
    public String toString() {
        return "NewMember[fullName=" + fullName + ", email=" + email + ", discounts=" + discounts + ", initialPassword=***]";
    }
}
