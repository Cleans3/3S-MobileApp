package shelftap.desktop.card;

/** A card the desktop can replace on demand: the jCardSim simulator and the in-memory fake. */
public interface SimulatedCard extends CardService {

    /** Puts the card in the reader ({@code true}) or takes it out. A simulated reader starts empty. */
    void setPresent(boolean present);

    /** Throws the current card away and inserts a freshly installed, blank one (state BLANK). */
    void newBlankCard();
}
