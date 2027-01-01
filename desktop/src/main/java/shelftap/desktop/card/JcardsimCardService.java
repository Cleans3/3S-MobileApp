package shelftap.desktop.card;

import com.licel.jcardsim.base.Simulator;
import javacard.framework.AID;
import shelftap.card.LibraryCardApplet;

/**
 * The real ShelfTap applet running in jCardSim 2.2.2, in this JVM. Starts with a freshly installed blank card.
 *
 * <p>Class path: jCardSim bundles a 2014 BouncyCastle. The server isolates it in its own class loader because its
 * Argon2 needs a current BouncyCastle; the desktop has no BouncyCastle of its own, so jCardSim and the applet sit on
 * the plain class path. Revisit this if a BouncyCastle dependency is ever added to the desktop.
 *
 * <p>Persistence: NOT implemented. jCardSim keeps the applet's state (PIN, try counter, AES data key, K_admin, RSA key
 * pair, encrypted profile and photo) only as live Java objects, and offers no save/restore. The options were:
 * <ul>
 *   <li>Serialize the simulator object graph: the applet and jCardSim's key objects are not Serializable, and a
 *       reflective deep-copy (e.g. Kryo) would be brittle across JDK module rules. It would also write the PIN,
 *       K_admin and the data key to disk in clear, which undoes the card's security model.</li>
 *   <li>Record and replay the state-changing APDUs: ISSUE makes a new random data key and a new RSA key pair on
 *       every run, so a replayed card would have a different public key than the one the server stored, and the
 *       journal would again hold the PIN and K_admin in clear.</li>
 * </ul>
 * So a simulated card lives as long as the desktop process. Closing the app loses the card while the server keeps
 * its {@code card} row; for the demo, issue a new card (or revoke the old card ID) after a restart.
 *
 * <p>One card per JVM: jCardSim 2.2.2 keeps its runtime (installed applets, selection, transient memory) in static
 * fields of {@code SimulatorSystem}, and every {@code new Simulator()} resets it. Creating a second instance (or
 * calling {@link #newBlankCard()}) therefore wipes the previous card; an instance that has been replaced throws on use
 * instead of silently talking to the newer card. Create one instance and share it.
 */
public final class JcardsimCardService extends ApduCardService implements SimulatedCard {
    private final AID aid = new AID(Apdu.AID, (short) 0, (byte) Apdu.AID.length);
    private static volatile JcardsimCardService current; // the instance that owns jCardSim's static runtime
    private Simulator simulator;
    private volatile boolean present; // the simulated reader starts empty

    public JcardsimCardService() {
        install();
    }

    private void install() {
        Simulator sim = new Simulator();
        // GlobalPlatform-style install parameters (card-spec §9 quirk 10): AID length, AID, empty privileges, empty
        // applet data. Simulator.installApplet(aid, class) passes none and the applet's register() call fails.
        byte[] params = new byte[Apdu.AID.length + 3];
        params[0] = (byte) Apdu.AID.length;
        System.arraycopy(Apdu.AID, 0, params, 1, Apdu.AID.length);
        sim.installApplet(aid, LibraryCardApplet.class, params, (short) 0, (byte) params.length);
        simulator = sim;
        current = this;
        selectApplet();
    }

    @Override
    protected byte[] transmit(byte[] command) {
        requirePresent();
        requireCurrent();
        return simulator.transmitCommand(command);
    }

    @Override
    protected void select() {
        requirePresent();
        selectApplet();
    }

    private void selectApplet() {
        requireCurrent();
        if (!simulator.selectApplet(aid)) {
            throw new CardException(CardException.NO_SW, "Không chọn được applet ShelfTap trên thẻ giả lập");
        }
    }

    private void requirePresent() {
        if (!present) {
            throw CardException.noCard();
        }
    }

    @Override
    public boolean isPresent() {
        return present;
    }

    @Override
    public void setPresent(boolean present) {
        this.present = present;
    }

    private void requireCurrent() {
        if (current != this) {
            throw new CardException(CardException.NO_SW,
                    "Thẻ giả lập này đã bị thay bằng một thẻ giả lập khác (jCardSim chỉ chạy một thẻ mỗi tiến trình)");
        }
    }

    @Override
    public synchronized void newBlankCard() {
        install();
    }
}
