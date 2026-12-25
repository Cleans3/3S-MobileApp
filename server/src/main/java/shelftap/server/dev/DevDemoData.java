package shelftap.server.dev;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import shelftap.server.catalog.Copy;
import shelftap.server.catalog.CopyRepository;
import shelftap.server.config.ShelfTapProperties;
import shelftap.server.loan.Fine;
import shelftap.server.loan.FineRepository;
import shelftap.server.loan.Loan;
import shelftap.server.loan.LoanRepository;
import shelftap.server.loan.Reservation;
import shelftap.server.loan.ReservationRepository;
import shelftap.server.member.Member;
import shelftap.server.member.MemberRepository;
import shelftap.server.wallet.Topup;
import shelftap.server.wallet.TopupRepository;
import shelftap.server.wallet.WalletService;
import shelftap.server.wallet.WalletTx;
import shelftap.server.wallet.WalletTxRepository;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Dev profile only: a demo library on top of {@link DevSeed}'s accounts, so every screen has something to show: a catalog of
 * real books with covers and copies, current / overdue / returned loans, paid and unpaid fines, reservations, a wallet ledger and
 * top-ups. Called by DevSeed after the accounts exist; safe to run on a database that already holds titles and members.
 *
 * <ul>
 *   <li>Catalog ({@code seed/titles.json}): a title is added only when its id, ISBN and title text are all unused, so the dev
 *       catalog of V100 and anything staff added by hand stay as they are. Copies have a fixed barcode {@code DEMO-<isbn>-<n>}
 *       and a tag id derived from it, and are inserted with {@code on conflict do nothing}. Titles of V100 without a cover get
 *       one ({@code coverPatches}); a cover that is already set is never replaced.</li>
 *   <li>Activity (loans, fines, reservations, wallet): written once, in one transaction, when no loan on a demo copy exists
 *       yet and all six accounts are there. Times are backdated from now by writing the rows directly, because the services
 *       stamp the current time.</li>
 * </ul>
 * Members who already have a wallet balance keep it: their demo ledger nets to zero and sits before their first real entry.
 * No member with identityVerified = false is seeded (the field does not exist until migration V14).
 */
@Component
@Profile("dev")
public class DevDemoData {
    record SeedTitle(String isbn, String title, List<String> authors, List<String> subjects, String coverUrl, String shelf, int copies) {
    }

    record CoverPatch(String title, String coverUrl) {
    }

    record SeedFile(List<SeedTitle> titles, List<CoverPatch> coverPatches) {
    }

    private enum Pay { UNPAID, DESK, WALLET }

    /** A wallet ledger entry before it is written; the amount is signed. */
    private record Ev(Instant at, WalletTx.Kind kind, long amount, UUID refId) {
    }

    static final String BARCODE_PREFIX = "DEMO-";
    private static final Logger log = LoggerFactory.getLogger(DevDemoData.class);

    private final JdbcClient jdbc;
    private final CopyRepository copies;
    private final MemberRepository members;
    private final LoanRepository loans;
    private final FineRepository fines;
    private final ReservationRepository reservations;
    private final WalletTxRepository txs;
    private final TopupRepository topups;
    private final WalletService wallet;
    private final ShelfTapProperties props;
    private final Clock clock;
    private final JsonMapper json;
    private final shelftap.server.loan.TicketStore tickets;

    DevDemoData(JdbcClient jdbc, CopyRepository copies, MemberRepository members, LoanRepository loans, FineRepository fines,
                ReservationRepository reservations, WalletTxRepository txs, TopupRepository topups, WalletService wallet,
                ShelfTapProperties props, Clock clock, JsonMapper json, shelftap.server.loan.TicketStore tickets) {
        this.tickets = tickets;
        this.jdbc = jdbc;
        this.copies = copies;
        this.members = members;
        this.loans = loans;
        this.fines = fines;
        this.reservations = reservations;
        this.txs = txs;
        this.topups = topups;
        this.wallet = wallet;
        this.props = props;
        this.clock = clock;
        this.json = json;
    }

    @Transactional
    public void seed() {
        SeedFile data = load();
        int added = seedCatalog(data.titles());
        int covered = data.coverPatches().stream().mapToInt(p -> jdbc.sql("update title set cover_url = :u where title = :t and cover_url is null")
                .param("u", p.coverUrl()).param("t", p.title()).update()).sum();
        boolean activity = seedActivity(data.titles());
        if (activity) {
            loans.flush(); // openMissing reads the rows with SQL
            tickets.openMissing();
        }
        log.info("dev demo data: {} titles added, {} covers set, activity {}", added, covered, activity ? "written" : "already there or accounts missing");
    }

    private SeedFile load() {
        try (InputStream in = new ClassPathResource("seed/titles.json").getInputStream()) {
            return json.readValue(in, SeedFile.class);
        } catch (IOException e) {
            throw new IllegalStateException("seed/titles.json unreadable", e);
        }
    }

    // --- catalog ---

    private static UUID titleId(String isbn) {
        return UUID.nameUUIDFromBytes(("shelftap-demo-title:" + isbn).getBytes(StandardCharsets.UTF_8));
    }

    private static String barcode(SeedTitle t, int n) {
        return BARCODE_PREFIX + t.isbn() + "-" + n;
    }

    /** 16 upper-case hex characters, stable per barcode. */
    private static String tagId(String barcode) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(barcode.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().withUpperCase().formatHex(hash, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A Postgres text[] literal, bound as text and cast in SQL. */
    private static String pgArray(List<String> values) {
        StringBuilder sb = new StringBuilder("{");
        for (int i = 0; i < values.size(); i++) {
            sb.append(i == 0 ? "" : ",").append('"').append(values.get(i).replace("\\", "\\\\").replace("\"", "\\\"")).append('"');
        }
        return sb.append('}').toString();
    }

    private long count(String sql, Object... params) {
        JdbcClient.StatementSpec spec = jdbc.sql(sql);
        for (int i = 0; i < params.length; i += 2) {
            spec = spec.param((String) params[i], params[i + 1]);
        }
        return spec.query(Long.class).single();
    }

    private int seedCatalog(List<SeedTitle> titles) {
        int added = 0;
        for (SeedTitle t : titles) {
            UUID id = titleId(t.isbn());
            if (count("select count(*) from title where id = :id", "id", id) == 0) {
                if (count("select count(*) from title where isbn = :isbn or title = :title", "isbn", t.isbn(), "title", t.title()) > 0) {
                    continue; // somebody else's row (V100 or staff): leave it and give it no demo copies
                }
                jdbc.sql("insert into title (id, isbn, title, authors, subjects, cover_url) values (:id, :isbn, :title, cast(:authors as text[]), cast(:subjects as text[]), :cover)")
                        .param("id", id).param("isbn", t.isbn()).param("title", t.title())
                        .param("authors", pgArray(t.authors())).param("subjects", pgArray(t.subjects())).param("cover", t.coverUrl()).update();
                added++;
            }
            for (int n = 1; n <= t.copies(); n++) {
                String barcode = barcode(t, n);
                jdbc.sql("insert into copy (id, title_id, barcode, tag_id, shelf, status) values (:id, :title, :barcode, :tag, :shelf, 'LENDABLE') on conflict do nothing")
                        .param("id", UUID.nameUUIDFromBytes(("shelftap-demo-copy:" + barcode).getBytes(StandardCharsets.UTF_8)))
                        .param("title", id).param("barcode", barcode).param("tag", tagId(barcode)).param("shelf", t.shelf()).update();
            }
        }
        return added;
    }

    // --- activity ---

    private boolean seedActivity(List<SeedTitle> catalog) {
        if (count("select count(*) from loan l join copy c on c.id = l.copy_id where c.barcode like :p", "p", BARCODE_PREFIX + "%") > 0) {
            return false;
        }
        List<Member> accounts = new ArrayList<>();
        accounts.add(members.findByEmail(DevSeed.MEMBER_EMAIL).orElse(null));
        for (DevSeed.Sample s : DevSeed.SAMPLES) {
            accounts.add(members.findByEmail(s.email()).orElse(null));
        }
        if (accounts.stream().anyMatch(m -> m == null)) {
            return false;
        }
        new Run(catalog, accounts).plan();
        return true;
    }

    /** One pass of the demo activity. Member order is DevSeed's: the demo member, then An, Bình, Cường, Dung, Đức. */
    private final class Run {
        static final String HOA_VANG = "Tôi thấy hoa vàng trên cỏ xanh";
        static final String CAM_ON = "Cảm ơn người lớn";
        static final String ATOMIC = "Atomic Habits";
        static final String MAT_BIEC = "Mắt biếc";
        static final String SAPIENS = "Sapiens: A Brief History of Humankind";

        final Instant now = clock.instant();
        final long loanDays = props.loan().days();
        final int finePerDay = props.loan().finePerDayVnd();
        final Map<String, List<Copy>> copiesOf = new HashMap<>();
        final Map<String, UUID> titleIds = new HashMap<>();
        final Map<String, Integer> rotation = new HashMap<>();
        final Set<UUID> out = new HashSet<>();
        final Map<UUID, List<Ev>> debits = new HashMap<>();
        final Member demo, an, binh, cuong, dung, duc;
        int jitter;

        Run(List<SeedTitle> catalog, List<Member> a) {
            demo = a.get(0);
            an = a.get(1);
            binh = a.get(2);
            cuong = a.get(3);
            dung = a.get(4);
            duc = a.get(5);
            for (SeedTitle t : catalog) {
                List<Copy> cs = new ArrayList<>();
                for (int n = 1; n <= t.copies(); n++) {
                    copies.findByTagId(tagId(barcode(t, n))).ifPresent(cs::add);
                }
                if (!cs.isEmpty()) {
                    copiesOf.put(t.title(), cs);
                    titleIds.put(t.title(), cs.get(0).titleId);
                }
            }
        }

        /** Now minus whole days, plus a little spread so rows do not share one timestamp. */
        Instant ago(int days) {
            return now.minus(Duration.ofDays(days)).minus(Duration.ofMinutes(37L * (++jitter % 17)));
        }

        /** A loan out {@code outDays} ago; {@code retDays} null = still out. Null when the title has no demo copy left. */
        Loan lend(Member m, String title, int outDays, Integer retDays, int renewals) {
            List<Copy> cs = copiesOf.get(title);
            if (cs == null) {
                return null;
            }
            Copy copy;
            if (retDays != null) {
                copy = cs.get(rotation.merge(title, 1, Integer::sum) % cs.size());
            } else {
                copy = cs.stream().filter(c -> !out.contains(c.id)).findFirst().orElse(null);
                if (copy == null) {
                    return null;
                }
                out.add(copy.id);
            }
            Loan l = new Loan();
            l.copyId = copy.id;
            l.memberId = m.id;
            l.outAt = ago(outDays);
            l.dueAt = l.outAt.plus(Duration.ofDays(loanDays * (1 + renewals)));
            l.renewals = renewals;
            l.returnedAt = retDays == null ? null : ago(retDays);
            return loans.save(l);
        }

        /** Every demo copy of the title out at once, one per borrower. */
        void lendAll(String title, Member[] borrowers, int[] outDays) {
            for (int i = 0; i < borrowers.length; i++) {
                lend(borrowers[i], title, outDays[i], null, 0);
            }
        }

        /** Charges the fine a late return would (days late, rounded up, times the daily rate); nothing when the loan was on time or is null. */
        void fine(Loan l, Pay pay) {
            if (l == null || l.returnedAt == null || !l.returnedAt.isAfter(l.dueAt)) {
                return;
            }
            long late = (Duration.between(l.dueAt, l.returnedAt).toSeconds() + 86_399) / 86_400;
            Fine f = new Fine();
            f.loanId = l.id;
            f.memberId = l.memberId;
            f.amountVnd = Math.toIntExact(late * finePerDay);
            f.assessedAt = l.returnedAt;
            if (pay != Pay.UNPAID) {
                Instant paid = l.returnedAt.plus(Duration.ofDays(pay == Pay.WALLET ? 2 : 1));
                f.paidAt = paid.isAfter(now) ? now.minus(Duration.ofHours(1)) : paid;
            }
            f = fines.save(f);
            if (pay == Pay.WALLET) {
                debits.computeIfAbsent(l.memberId, k -> new ArrayList<>()).add(new Ev(f.paidAt, WalletTx.Kind.FINE_PAYMENT, -f.amountVnd, f.id));
            }
        }

        void reserve(Member m, String title, Reservation.Status status, int placedDays, Integer readyDays, Integer holdIndex) {
            UUID titleId = titleIds.get(title);
            if (titleId == null) {
                return;
            }
            Reservation r = new Reservation();
            r.titleId = titleId;
            r.memberId = m.id;
            r.placedAt = ago(placedDays);
            r.status = status;
            if (readyDays != null) {
                r.readyAt = ago(readyDays);
            }
            if (holdIndex != null) {
                r.heldCopyId = copiesOf.get(title).get(holdIndex).id;
            }
            reservations.save(r);
        }

        Topup topup(Member m, long amount, Topup.Status status, Instant created) {
            Topup t = new Topup();
            t.memberId = m.id;
            t.amountVnd = amount;
            t.status = status;
            t.createdAt = created;
            t.expiresAt = created.plus(Duration.ofMinutes(10));
            t.paidAt = status == Topup.Status.PAID ? created.plusSeconds(90) : null;
            return topups.save(t);
        }

        /**
         * Writes the wallet history of one member: the annual fee, the fines paid from the wallet, and the QR and cash top-ups
         * that fund them, all dated before the first debit so the balance never goes negative. The history ends at
         * {@code target}, or at zero net when the member already had a balance (it stays as it is).
         */
        void ledger(Member m, long target, int feeDays) {
            List<Ev> all = new ArrayList<>(debits.getOrDefault(m.id, List.of()));
            long fee = wallet.annualFeeFor(m);
            if (fee > 0) {
                all.add(new Ev(ago(feeDays), WalletTx.Kind.ANNUAL_FEE, -fee, null));
            }
            long spend = -all.stream().mapToLong(Ev::amount).sum();
            long needed = spend + (m.balanceVnd > 0 ? 0 : target);
            Instant base = all.stream().map(Ev::at).min(Comparator.naturalOrder()).orElse(ago(25));
            Instant qrAt = base.minus(Duration.ofHours(26));
            OffsetDateTime firstReal = jdbc.sql("select min(at) from wallet_tx where member_id = :m").param("m", m.id)
                    .query((rs, n) -> rs.getObject(1, OffsetDateTime.class)).list().get(0);
            if (firstReal != null && !qrAt.isBefore(firstReal.toInstant())) {
                log.warn("dev demo data: wallet history of {} skipped, a real entry is older than the demo one", m.email);
                return;
            }
            long qr = needed >= 10_000 ? Math.max(10_000, needed * 6 / 10 / 10_000 * 10_000) : 0;
            long cash = needed - qr;
            if (qr > 0) {
                Topup paid = topup(m, qr, Topup.Status.PAID, qrAt.minus(Duration.ofMinutes(2)));
                all.add(new Ev(qrAt, WalletTx.Kind.TOPUP_QR, qr, paid.id));
            }
            if (cash > 0) {
                all.add(new Ev(qrAt.plus(Duration.ofHours(1)), WalletTx.Kind.TOPUP_CASH, cash, null));
            }
            all.sort(Comparator.comparing(Ev::at));
            long running = 0;
            for (Ev e : all) {
                running += e.amount();
                WalletTx tx = new WalletTx();
                tx.memberId = m.id;
                tx.amountVnd = e.amount();
                tx.kind = e.kind();
                tx.refId = e.refId();
                tx.balanceAfter = running;
                tx.at = e.at();
                txs.save(tx);
            }
            m.balanceVnd += running;
            members.save(m);
        }

        void plan() {
            // Three popular titles with every copy out, so each has a queue of waiting reservations below.
            lendAll(HOA_VANG, new Member[]{an, duc}, new int[]{4, 19}); // Đức 5 days overdue
            lendAll(CAM_ON, new Member[]{cuong, duc}, new int[]{8, 29}); // Đức 15 days overdue
            lendAll(ATOMIC, new Member[]{binh, cuong}, new int[]{17, 2}); // Bình 3 days overdue

            // Demo member: three books out (one renewed), recent history, no fine owed so self-checkout works.
            lend(demo, "Design Patterns", 5, null, 0);
            lend(demo, "Kotlin in Action", 9, null, 1);
            lend(demo, "Nhà giả kim", 2, null, 0);
            lend(demo, "Effective Java", 29, 19, 0);
            lend(demo, "Cho tôi xin một vé đi tuổi thơ", 26, 14, 0);
            lend(demo, MAT_BIEC, 15, 8, 0);
            fine(lend(demo, "1984", 28, 10, 0), Pay.DESK);

            // An: one overdue, one fine owed, one fine paid from the wallet.
            lend(an, "Refactoring", 11, null, 0);
            lend(an, "Code Complete", 1, null, 0);
            lend(an, "Dune", 21, null, 0); // 7 days overdue
            fine(lend(an, "The Alchemist", 30, 12, 0), Pay.UNPAID);
            fine(lend(an, "Animal Farm", 29, 13, 0), Pay.WALLET);
            lend(an, "Deep Learning", 25, 18, 0);
            lend(an, SAPIENS, 20, 11, 0);

            // Bình: one overdue (above), two fines owed.
            lend(binh, "Norwegian Wood", 6, null, 0);
            fine(lend(binh, "The Great Gatsby", 27, 9, 0), Pay.UNPAID);
            fine(lend(binh, "The Selfish Gene", 24, 6, 0), Pay.UNPAID);
            lend(binh, "Operating System Concepts", 22, 16, 0);

            // Cường: heavy reader, so the popular and active-member reports have a clear top.
            lend(cuong, "The Hobbit", 3, null, 0);
            lend(cuong, MAT_BIEC, 28, 21, 0);
            lend(cuong, "Effective Java", 27, 20, 0);
            lend(cuong, "Design Patterns", 25, 17, 0);
            lend(cuong, SAPIENS, 23, 15, 0);
            lend(cuong, "Rich Dad Poor Dad", 18, 7, 0);
            lend(cuong, HOA_VANG, 12, 3, 0);
            lend(cuong, "Nhà giả kim", 9, 1, 0);
            fine(lend(cuong, "Crime and Punishment", 29, 10, 0), Pay.DESK);

            // Dung: one fine owed.
            lend(dung, "Pride and Prejudice", 5, null, 0);
            lend(dung, "Thinking, Fast and Slow", 10, null, 0);
            fine(lend(dung, "Hiểu về trái tim", 27, 9, 0), Pay.UNPAID);
            lend(dung, "Nếu biết trăm năm là hữu hạn", 15, 8, 0);
            lend(dung, "Ngồi khóc trên cây", 21, 11, 0);
            lend(dung, "Có hai con mèo ngồi bên cửa sổ", 6, 2, 0);

            // Đức: two overdue (above).
            lend(duc, "Harry Potter and the Philosopher's Stone", 3, null, 0);
            lend(duc, "Kotlin in Action", 20, 13, 0);
            lend(duc, "Refactoring", 14, 5, 0);

            // Reservations: waiting ones sit on titles with every copy out; ready ones hold a returned copy.
            reserve(demo, HOA_VANG, Reservation.Status.WAITING, 3, null, null);
            reserve(dung, HOA_VANG, Reservation.Status.WAITING, 2, null, null);
            reserve(binh, CAM_ON, Reservation.Status.WAITING, 4, null, null);
            reserve(dung, ATOMIC, Reservation.Status.WAITING, 1, null, null);
            reserve(demo, MAT_BIEC, Reservation.Status.READY, 6, 1, 1);
            reserve(cuong, SAPIENS, Reservation.Status.READY, 5, 1, 1);
            reserve(demo, "Nhà giả kim", Reservation.Status.FULFILLED, 12, 10, null);
            reserve(demo, "Dune", Reservation.Status.CANCELLED, 20, null, null);
            reserve(an, "Cosmos", Reservation.Status.CANCELLED, 15, null, null);
            reserve(duc, "The Hobbit", Reservation.Status.EXPIRED, 14, 9, null);

            // Wallet: annual fee, wallet-paid fine, QR and cash top-ups; plus an open and two lapsed QR requests.
            ledger(demo, 0, 70);
            ledger(an, 35_000, 60);
            ledger(binh, 12_000, 55);
            ledger(cuong, 80_000, 0);
            ledger(dung, 5_000, 65);
            ledger(duc, 150_000, 50);
            topup(demo, 50_000, Topup.Status.PENDING, now.minus(Duration.ofMinutes(1)));
            topup(an, 20_000, Topup.Status.EXPIRED, now.minus(Duration.ofDays(2)));
            topup(dung, 50_000, Topup.Status.EXPIRED, now.minus(Duration.ofDays(5)));
        }
    }
}
