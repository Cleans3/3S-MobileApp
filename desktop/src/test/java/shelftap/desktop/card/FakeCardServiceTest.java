package shelftap.desktop.card;

/** The fake must behave like the applet, or UI built against it breaks on the real card. */
class FakeCardServiceTest extends CardServiceContract {
    @Override
    SimulatedCard newCard() {
        return new FakeCardService();
    }
}
