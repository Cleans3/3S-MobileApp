package shelftap.server.member;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.DynamicUpdate;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Persistence row, public fields on purpose: no logic lives here, services own the rules.
 * {@link DynamicUpdate}: an update writes only the columns that changed, so a profile/password/privacy update that
 * loaded the row without a lock never writes back a stale {@code balanceVnd} or {@code feePaidUntil} over a concurrent
 * wallet change (those are only changed under {@code MemberRepository.lockById}).
 */
@DynamicUpdate
@Entity
@EntityListeners(CccdIndexListener.class)
@Table(name = "member")
public class Member {
    /** The deprecated `memberType` of API.md, derived from the discounts ({@link #memberType()}). */
    public enum Type { STUDENT, STAFF, PUBLIC }

    /** An add-on staff grant to a member; it discounts the annual fee and nothing else. */
    public enum Discount {
        STUDENT, STAFF;

        /** What an old client means by its `memberType`. */
        public static Set<Discount> of(Type type) {
            return switch (type) {
                case STUDENT -> EnumSet.of(STUDENT);
                case STAFF -> EnumSet.of(STAFF);
                case PUBLIC -> EnumSet.noneOf(Discount.class);
            };
        }
    }

    public enum Status { ACTIVE, SUSPENDED }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    public UUID id;
    public String fullName;
    public String email;
    public LocalDate dateOfBirth;
    /** Stored encrypted in {@code cccd_enc} (CccdConverter); never in plaintext since migration V10. */
    @Convert(converter = CccdConverter.class)
    @Column(name = "cccd_enc")
    public String cccd;
    /** Blind index of {@link #cccd} (HMAC-SHA-256), unique; set by CccdIndexListener on every save. */
    public byte[] cccdIdx;
    public String phone;
    public boolean discountStudent;
    public boolean discountStaff;
    @Enumerated(EnumType.STRING)
    public Status status;
    public String passwordHash;
    public boolean mustChangePassword;
    public boolean historyEnabled;
    public Instant createdAt;
    public long balanceVnd;
    public LocalDate feePaidUntil;
    /** False for a member who registered in the app until the desk checks the ID and saves the profile; no loans before. */
    public boolean identityVerified = true;
    /** When the password last changed by the member's own action (null: never, may change now). */
    public Instant passwordChangedAt;

    public List<Discount> discounts() {
        List<Discount> list = new ArrayList<>(2);
        if (discountStudent) {
            list.add(Discount.STUDENT);
        }
        if (discountStaff) {
            list.add(Discount.STAFF);
        }
        return list;
    }

    public void setDiscounts(Collection<Discount> discounts) {
        discountStudent = discounts.contains(Discount.STUDENT);
        discountStaff = discounts.contains(Discount.STAFF);
    }

    /** STAFF before STUDENT: the bigger discount of the two. */
    public Type memberType() {
        return discountStaff ? Type.STAFF : discountStudent ? Type.STUDENT : Type.PUBLIC;
    }
}
