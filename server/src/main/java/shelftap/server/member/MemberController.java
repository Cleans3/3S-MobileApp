package shelftap.server.member;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import shelftap.server.account.AccountMails;
import shelftap.server.loan.FineRepository;
import shelftap.server.loan.LoanViews;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;
import shelftap.server.web.PageDto;

import shelftap.server.auth.SessionService;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Staff-only (role check is in SecurityConfig). */
@RestController
@RequestMapping("/api/members")
class MemberController {
    private static final int MAX_SIZE = 50;
    private static final int MAX_QUERY = 100;

    record RegisterRequest(@NotBlank @Size(max = 100) String fullName,
                           @NotBlank @Email @Size(max = 254) String email,
                           @NotNull @Past LocalDate dateOfBirth,
                           @NotBlank @Pattern(regexp = "\\d{12}") String cccd,
                           @NotBlank @Pattern(regexp = "\\+?\\d{8,15}") String phone,
                           List<Member.@NotNull Discount> discounts,
                           Member.Type memberType,
                           @NotBlank @Size(min = 8, max = 128) String initialPassword) {
    }

    record UpdateRequest(@NotBlank @Size(max = 100) String fullName,
                         @NotBlank @Email @Size(max = 254) String email,
                         @NotNull @Past LocalDate dateOfBirth,
                         @NotBlank @Pattern(regexp = "\\d{12}") String cccd,
                         @NotBlank @Pattern(regexp = "\\+?\\d{8,15}") String phone,
                         List<Member.@NotNull Discount> discounts,
                         Member.Type memberType) {
    }

    record PasswordRequest(@NotBlank @Size(max = 128) String password) {
    }

    record Registered(UUID memberId, boolean emailSent) {
    }

    record StatusRequest(@NotNull Member.Status status) {
    }

    private final MemberSearch search;
    private final MemberService members;
    private final SessionService sessions;
    private final LoanViews views;
    private final FineRepository fines;
    private final AccountMails mails;
    private final DataRightsService dataRights;

    MemberController(MemberSearch search, MemberService members, SessionService sessions, LoanViews views, FineRepository fines, AccountMails mails,
                     DataRightsService dataRights) {
        this.search = search;
        this.mails = mails;
        this.dataRights = dataRights;
        this.members = members;
        this.sessions = sessions;
        this.views = views;
        this.fines = fines;
    }

    /** `discounts` wins; a client that predates it sends `memberType` only. */
    private static Set<Member.Discount> discounts(List<Member.Discount> discounts, Member.Type memberType) {
        if (discounts != null) {
            return Set.copyOf(discounts);
        }
        if (memberType == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "discounts or memberType is required");
        }
        return Member.Discount.of(memberType);
    }

    @PutMapping("/{memberId}")
    MemberService.MemberDetail update(@PathVariable UUID memberId, @Valid @RequestBody UpdateRequest r) {
        return members.update(memberId, r.fullName(), r.email(), r.dateOfBirth(), r.cccd(), r.phone(), discounts(r.discounts(), r.memberType()));
    }

    /** ADMIN only (SecurityConfig), fresh login (StaffStepUpFilter). */
    @DeleteMapping("/{memberId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable UUID memberId) {
        dataRights.deleteByStaff(memberId);
    }

    /** ADMIN only (SecurityConfig), fresh login (StaffStepUpFilter). */
    @PostMapping("/{memberId}/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void setPassword(@PathVariable UUID memberId, @Valid @RequestBody PasswordRequest r) {
        members.setPasswordByAdmin(memberId, r.password());
    }

    @PutMapping("/{memberId}/status")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void setStatus(@PathVariable UUID memberId, @Valid @RequestBody StatusRequest request) {
        members.setStatus(memberId, request.status());
    }

    @GetMapping("/{memberId}/sessions")
    List<SessionService.SessionItem> sessions(@PathVariable UUID memberId) {
        return sessions.listFor(memberId);
    }

    @DeleteMapping("/{memberId}/sessions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void endSessions(@PathVariable UUID memberId) {
        sessions.revokeAllFor(memberId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Registered register(@Valid @RequestBody RegisterRequest r) {
        UUID id = members.register(r.fullName(), r.email(), r.dateOfBirth(), r.cccd(), r.phone(), discounts(r.discounts(), r.memberType()),
                r.initialPassword());
        // After the commit: a mail that fails is reported (emailSent false), it never undoes the account.
        return new Registered(id, mails.memberCreated(r.email().strip(), r.fullName().strip(), r.initialPassword()));
    }

    @GetMapping
    PageDto<MemberService.MemberSummary> search(@RequestParam(defaultValue = "") String q,
                                                @RequestParam(defaultValue = "0") int page,
                                                @RequestParam(defaultValue = "20") int size) {
        int capped = Math.min(size, MAX_SIZE);
        // JPA takes the offset as an int: a larger one would fail in Spring Data as a 500, so it is a 400 here.
        if (page < 0 || size < 1 || q.length() > MAX_QUERY || (long) page * capped > Integer.MAX_VALUE) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "page, size or q out of range");
        }
        return search.search(q.strip(), page, capped);
    }

    @GetMapping("/{memberId}")
    MemberService.MemberDetail detail(@PathVariable UUID memberId) {
        return members.detail(memberId);
    }

    @GetMapping("/{memberId}/loans")
    List<LoanViews.LoanDto> loans(@PathVariable UUID memberId) {
        members.auditView(memberId, "MEMBER_LOANS_VIEW");
        return views.current(memberId);
    }

    @GetMapping("/{memberId}/fines")
    List<LoanViews.FineDto> fines(@PathVariable UUID memberId) {
        members.auditView(memberId, "MEMBER_FINES_VIEW");
        return fines.findByMemberIdOrderByAssessedAtDesc(memberId).stream().map(LoanViews.FineDto::of).toList();
    }
}
