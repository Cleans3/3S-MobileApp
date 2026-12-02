package shelftap.desktop.card;

/** A card the desktop can replace on demand: the jCardSim simulator and the in-memory fake. */
public interface SimulatedCard extends CardService {

    /** Throws the current card away and inserts a freshly installed, blank one (state BLANK). */
    void newBlankCard();
}
