package shelftap.server.member;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shelftap.server.audit.AuditService;
import shelftap.server.auth.SessionService;
import shelftap.server.security.PasswordPolicy;
import shelftap.server.security.Passwords;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Admin manages staff accounts; every call here is ADMIN-only (SecurityConfig) except {@link #me}. */
@Service
public class StaffService {
    /** `StaffItem` of API.md. */
    public record StaffItem(UUID staffId, String username, String email, Staff.Role role, boolean active, Instant createdAt) {
        static StaffItem of(Staff s) {
            return new StaffItem(s.id, s.username, s.email, s.role, s.active, s.createdAt);
        }
    }

    /** `POST /api/staff` answer: a `StaffItem` plus whether the password mail went out. */
    public record StaffCreated(UUID staffId, String username, String email, Staff.Role role, boolean active, Instant createdAt,
                               boolean emailSent) {
        static StaffCreated of(StaffItem i, boolean emailSent) {
            return new StaffCreated(i.staffId(), i.username(), i.email(), i.role(), i.active(), i.createdAt(), emailSent);
        }
    }

    /** `StaffMe` of API.md. */
    public record StaffMe(UUID staffId, String username, String email, Staff.Role role, boolean mustChangePassword) {
    }

    private final StaffRepository staff;
    private final Passwords passwords;
    private final SessionService sessions;
    private final AuditService audit;
    private final Clock clock;

    StaffService(StaffRepository staff, Passwords passwords, SessionService sessions, AuditService audit, Clock clock) {
        this.staff = staff;
        this.passwords = passwords;
        this.sessions = sessions;
        this.audit = audit;
        this.clock = clock;
    }

    public StaffMe me(UUID staffId) {
        Staff s = get(staffId);
        return new StaffMe(s.id, s.username, s.email, s.role, s.mustChangePassword);
    }

    public List<StaffItem> list() {
        return staff.findAll(Sort.by(Sort.Order.asc("username").ignoreCase(), Sort.Order.asc("id"))).stream().map(StaffItem::of).toList();
    }

    @Transactional
    public StaffItem create(String username, String email, String password, Staff.Role role) {
        String name = username.strip();
        String mail = email.strip();
        if (staff.findByUsername(name).isPresent()) {
            throw usernameTaken();
        }
        if (staff.emailTaken(mail)) {
            throw emailTaken();
        }
        requireStrong(password, name);
        Staff s = new Staff();
        s.username = name;
        s.email = mail;
        s.passwordHash = passwords.hash(password);
        s.role = role;
        s.active = true;
        s.mustChangePassword = true; // the admin knows this password; the person replaces it at first login
        s.createdAt = clock.instant();
        try {
            staff.saveAndFlush(s);
        } catch (DataIntegrityViolationException e) {
            throw usernameTaken(); // the username or the email index: one answer for both races
        }
        audit.log("STAFF_CREATE", s.id.toString(), "OK");
        return StaffItem.of(s);
    }

    /**
     * An admin cannot demote or deactivate itself (the last admin could lock everyone out). A role change or a deactivation ends the
     * account's sessions: an access token carries the role, so a demoted admin would otherwise keep admin rights until it expires.
     */
    @Transactional
    public StaffItem edit(UUID callerId, UUID staffId, Staff.Role role, boolean active) {
        Staff s = lock(staffId);
        if (callerId.equals(staffId) && (role != Staff.Role.ADMIN || !active)) {
            throw new ApiException(ErrorCode.CONFLICT, "you cannot demote or deactivate your own account");
        }
        boolean endSessions = s.role != role || (s.active && !active);
        s.role = role;
        s.active = active;
        staff.save(s);
        int ended = endSessions ? sessions.revokeAllForStaff(staffId) : 0;
        audit.log("STAFF_EDIT", staffId.toString(), "OK_SESSIONS_ENDED_" + ended);
        return StaffItem.of(s);
    }

    /** An admin-set password skips the policy and the forced change (owner decision for the demo, API.md). */
    @Transactional
    public void setPassword(UUID staffId, String password) {
        Staff s = lock(staffId);
        s.passwordHash = passwords.hash(password);
        s.mustChangePassword = false;
        staff.save(s);
        int ended = sessions.revokeAllForStaff(staffId);
        audit.log("STAFF_PASSWORD", staffId.toString(), "OK_SESSIONS_ENDED_" + ended);
    }

    private Staff get(UUID id) {
        return staff.findById(id).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "staff account not found"));
    }

    private Staff lock(UUID id) {
        return staff.lockById(id).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "staff account not found"));
    }

    /** Length 8..128 is the request's check; the rest is the member password policy, with the username as the context word. */
    private static void requireStrong(String password, String username) {
        String refusal = PasswordPolicy.refusal(password, username, null);
        if (refusal != null) {
            throw new ApiException(ErrorCode.PASSWORD_TOO_WEAK, "password: " + refusal);
        }
    }

    private static ApiException emailTaken() {
        return new ApiException(ErrorCode.CONFLICT, "email: already used by another staff account");
    }

    private static ApiException usernameTaken() {
        return new ApiException(ErrorCode.CONFLICT, "username: already taken");
    }
}
