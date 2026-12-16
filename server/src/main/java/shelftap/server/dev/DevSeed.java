package shelftap.server.dev;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import shelftap.server.member.Member;
import shelftap.server.member.MemberRepository;
import shelftap.server.member.Staff;
import shelftap.server.member.StaffRepository;
import shelftap.server.security.Passwords;
import shelftap.server.wallet.WalletService;
import shelftap.server.wallet.WalletTx;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

/**
 * Dev profile only: one librarian, one demo member and a few sample members without cards, passwords from env.
 * Every row is created only when missing, so restarts are idempotent. The small demo catalog is db/dev/V100; the rest of the
 * demo library (real books with covers, loans, fines, reservations, wallet) is {@link DevDemoData}, run after the accounts.
 */
@Component
@Profile("dev")
class DevSeed implements ApplicationRunner {
    static final String LIBRARIAN = "librarian";
    static final String MEMBER_EMAIL = "member@shelftap.test";
    /** Looks like a phone self-registration: identity not yet checked at the desk, no dob/CCCD/phone, annual fee due. */
    static final String SELF_REGISTERED_EMAIL = "moi.dangky@shelftap.test";
    /** Sample members for the desktop search and card-issue screens: Vietnamese names, no cards yet. */
    record Sample(String fullName, String email, LocalDate dateOfBirth, String cccd, String phone, Member.Type type) {
    }

    static final List<Sample> SAMPLES = List.of(
            new Sample("Nguyễn Văn An", "an.nguyen@shelftap.test", LocalDate.of(2004, 5, 17), "079204000101", "0912000101", Member.Type.STUDENT),
            new Sample("Trần Thị Bình", "binh.tran@shelftap.test", LocalDate.of(2003, 9, 2), "079303000102", "0912000102", Member.Type.STUDENT),
            new Sample("Lê Hoàng Cường", "cuong.le@shelftap.test", LocalDate.of(1985, 11, 20), "001085000103", "0912000103", Member.Type.STAFF),
            new Sample("Phạm Thu Dung", "dung.pham@shelftap.test", LocalDate.of(1992, 3, 8), "031192000104", "0912000104", Member.Type.PUBLIC),
            new Sample("Võ Minh Đức", "duc.vo@shelftap.test", LocalDate.of(2005, 1, 25), "048205000105", "0912000105", Member.Type.STUDENT));

    private static final Logger log = LoggerFactory.getLogger(DevSeed.class);

    private final StaffRepository staff;
    private final MemberRepository members;
    private final Passwords passwords;
    private final Clock clock;
    private final shelftap.server.config.LibraryCalendar calendar;
    private final WalletService wallet;
    private final shelftap.server.member.PiiCipher pii;
    private final DevDemoData demoData;
    private final String librarianPassword;
    private final String memberPassword;

    DevSeed(StaffRepository staff, MemberRepository members, Passwords passwords, Clock clock, shelftap.server.config.LibraryCalendar calendar, WalletService wallet,
            shelftap.server.member.PiiCipher pii, DevDemoData demoData,
            @Value("${SHELFTAP_DEV_LIBRARIAN_PASSWORD:}") String librarianPassword,
            @Value("${SHELFTAP_DEV_MEMBER_PASSWORD:}") String memberPassword) {
        this.staff = staff;
        this.members = members;
        this.passwords = passwords;
        this.clock = clock;
        this.calendar = calendar;
        this.wallet = wallet;
        this.pii = pii;
        this.demoData = demoData;
        this.librarianPassword = librarianPassword;
        this.memberPassword = memberPassword;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (librarianPassword.isBlank() || memberPassword.isBlank()) {
            log.warn("SHELFTAP_DEV_LIBRARIAN_PASSWORD / SHELFTAP_DEV_MEMBER_PASSWORD not set: no dev accounts created");
            return;
        }
        if (staff.findByUsername(LIBRARIAN).isEmpty()) {
            Staff librarian = new Staff();
            librarian.username = LIBRARIAN;
            librarian.passwordHash = passwords.hash(librarianPassword);
            librarian.role = Staff.Role.LIBRARIAN;
            librarian.active = true;
            librarian.createdAt = clock.instant();
            staff.save(librarian);
            log.info("dev librarian '{}' created", LIBRARIAN);
        }
        if (members.findByEmail(MEMBER_EMAIL).isEmpty()) {
            Member member = new Member();
            member.fullName = "Demo Member";
            member.email = MEMBER_EMAIL;
            member.dateOfBirth = LocalDate.of(2000, 1, 1);
            member.cccd = "000000000001";
            member.phone = "0900000001";
            member.memberType = Member.Type.PUBLIC;
            member.status = Member.Status.ACTIVE;
            member.passwordHash = passwords.hash(memberPassword);
            member.mustChangePassword = false;
            member.historyEnabled = true;
            member.createdAt = clock.instant();
            member.feePaidUntil = calendar.today().plusYears(1);
            members.save(member);
            log.info("dev member '{}' created", MEMBER_EMAIL);
        }
        Member demo = members.findByEmail(MEMBER_EMAIL).orElseThrow();
        if (wallet.walletFor(demo.id).transactions().isEmpty()) {
            wallet.credit(demo.id, 20_000, WalletTx.Kind.TOPUP_CASH, null);
        }
        for (Sample s : SAMPLES) {
            if (members.findByEmail(s.email()).isPresent() || members.existsByCccdIdx(pii.index(s.cccd()))) {
                continue;
            }
            Member member = new Member();
            member.fullName = s.fullName();
            member.email = s.email();
            member.dateOfBirth = s.dateOfBirth();
            member.cccd = s.cccd();
            member.phone = s.phone();
            member.memberType = s.type();
            member.status = Member.Status.ACTIVE;
            member.passwordHash = passwords.hash(memberPassword);
            member.mustChangePassword = false;
            member.historyEnabled = true;
            member.createdAt = clock.instant();
            member.feePaidUntil = calendar.today().plusYears(1);
            members.save(member);
            log.info("dev sample member '{}' created", s.email());
        }
        if (members.findByEmail(SELF_REGISTERED_EMAIL).isEmpty()) {
            Member member = new Member();
            member.fullName = "Hoàng Thị Mới";
            member.email = SELF_REGISTERED_EMAIL;
            member.memberType = Member.Type.PUBLIC;
            member.status = Member.Status.ACTIVE;
            member.passwordHash = passwords.hash(memberPassword);
            member.mustChangePassword = false;
            member.historyEnabled = true;
            member.identityVerified = false;
            member.createdAt = clock.instant();
            member.feePaidUntil = calendar.today();
            members.save(member);
            log.info("dev self-registered member '{}' created", SELF_REGISTERED_EMAIL);
        }
        demoData.seed();
    }
}
