package shelftap.desktop.card;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.security.SecureRandom;
import java.security.Signature;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The CardService behaviour the UI relies on, run against every implementation that can run without hardware. */
abstract class CardServiceContract {
    static final byte[] CARD_ID = HexFormat.of().parseHex("0102030405060708");
    static final byte[] K_ADMIN = HexFormat.of().parseHex("00112233445566778899AABBCCDDEEFF");
    static final String DEFAULT_PIN = "650293";
    static final String PIN = "482913";
    static final String NEW_PIN = "703154";
    static final String WRONG = "111111";

    SimulatedCard card;

    abstract SimulatedCard newCard();

    @BeforeEach
    void freshCard() {
        card = newCard();
        assertFalse(card.isPresent(), "a simulated reader starts empty");
        card.setPresent(true);
    }

    @Test
    void noCardInTheReaderRefusesEveryCommand() {
        issue();
        card.setPresent(false);
        assertFalse(card.isPresent());
        for (org.junit.jupiter.api.function.Executable cmd : new org.junit.jupiter.api.function.Executable[]{
                card::status, () -> card.verifyPin(PIN), card::reinsert, card::adminChallenge, card::readProfile,
                card::publicKey, () -> card.authenticate(new byte[32])}) {
            CardException e = assertThrows(CardException.class, cmd);
            assertEquals("Chưa có thẻ", e.getMessage());
        }
        card.setPresent(true);
        assertEquals(CardStatus.State.ACTIVE, card.status().state()); // the card kept its state while out
    }

    @Test
    void newBlankCardWorksWithNothingInTheReader() {
        issue();
        card.setPresent(false);
        card.newBlankCard();
        card.setPresent(true);
        assertEquals(CardStatus.State.BLANK, card.status().state());
    }

    @Test
    void blankCardThenIssue() {
        CardStatus blank = card.status();
        assertEquals(CardStatus.State.BLANK, blank.state());
        assertArrayEquals(new byte[8], blank.cardId());

        issue();
        CardStatus s = card.status();
        assertEquals(CardStatus.State.ACTIVE, s.state());
        assertEquals("0102030405060708", s.cardIdHex());
        assertEquals(3, s.triesLeft());
        assertTrue(s.pinOk());
        assertTrue(s.keyPairPresent());
        assertEquals(0x6985, assertThrows(CardException.class, () -> card.issue(CARD_ID, PIN, K_ADMIN)).sw());
    }

    @Test
    void issueThenReadProfileBack() {
        issue();
        assertEquals(0x6A88, assertThrows(CardException.class, card::readProfile).sw());
        card.writeProfile(ProfileTlvTest.FULL);
        card.reinsert();
        assertEquals(0x6982, assertThrows(CardException.class, card::readProfile).sw());
        assertEquals(PinResult.ok(), card.verifyPin(PIN));
        assertEquals(ProfileTlvTest.FULL, card.readProfile());
    }

    @Test
    void multiChunkPhotoRoundTrips() {
        issue();
        assertArrayEquals(new byte[0], card.readPhoto());
        for (int size : new int[]{1000, ApduCardService.MAX_PHOTO}) {
            byte[] jpeg = new byte[size];
            new SecureRandom().nextBytes(jpeg);
            jpeg[size - 2] = (byte) 0xFF;
            jpeg[size - 1] = (byte) 0xD9; // valid JPEG EOI marker (non-zero, safe under zero-padding)
            card.writePhoto(jpeg);
            card.reinsert();
            assertEquals(PinResult.ok(), card.verifyPin(PIN));
            CardStatus s = card.status();
            assertTrue(s.photoComplete());
            assertEquals(((size + 15) / 16) * 16, s.photoLength());
            assertArrayEquals(jpeg, card.readPhoto());
        }
        assertThrows(IllegalArgumentException.class, () -> card.writePhoto(new byte[8192]));
    }

    @Test
    void threeWrongPinsBlock() {
        issue();
        card.reinsert();
        assertEquals(PinResult.wrong(2), card.verifyPin(WRONG));
        assertEquals(PinResult.wrong(1), card.verifyPin(WRONG));
        assertEquals(PinResult.blocked(), card.verifyPin(WRONG));
        assertEquals(PinResult.blocked(), card.verifyPin(PIN));
        CardStatus s = card.status();
        assertEquals(CardStatus.State.BLOCKED, s.state());
        assertEquals(0, s.triesLeft());
    }

    @Test
    void adminUnlockAndResetRestoresThreeTries() {
        issue();
        card.writeProfile(ProfileTlvTest.FULL);
        card.reinsert();
        for (int i = 0; i < 3; i++) {
            card.verifyPin(WRONG);
        }
        assertEquals(0x6982, assertThrows(CardException.class, () -> card.resetPin(NEW_PIN)).sw());
        byte[] wrongKey = K_ADMIN.clone();
        wrongKey[0] ^= 1;
        assertEquals(0x6982, assertThrows(CardException.class, () -> adminLogin(wrongKey)).sw());

        adminLogin(K_ADMIN);
        assertTrue(card.status().adminOk());
        assertEquals(0x6982, assertThrows(CardException.class, () -> card.resetPin(NEW_PIN)).sw(),
                "a staff admin login may not reset the PIN");
        card.adminRespond(ApduCardService.adminResponse(K_ADMIN, card.adminChallenge(true)));
        card.resetPin(NEW_PIN);
        card.reinsert();
        CardStatus s = card.status();
        assertEquals(CardStatus.State.ACTIVE, s.state());
        assertEquals(3, s.triesLeft());
        assertTrue(s.mustChangePin(), "a reset PIN must be changed");
        assertEquals(PinResult.wrong(2), card.verifyPin(PIN));
        assertEquals(PinResult.ok(), card.verifyPin(NEW_PIN));
        assertEquals(3, card.status().triesLeft());
        assertEquals(0x6984, assertThrows(CardException.class, card::readProfile).sw());
        assertEquals(PinResult.ok(), card.changePin(NEW_PIN, PIN));
        assertEquals(ProfileTlvTest.FULL, card.readProfile());
    }

    @Test
    void adminSetLockAndUnlockKeepsOldPin() {
        issue();
        card.writeProfile(ProfileTlvTest.FULL);
        card.reinsert();
        assertEquals(0x6982, assertThrows(CardException.class, () -> card.setLock(true)).sw());

        // Proactive lock by librarian
        adminLogin(K_ADMIN);
        card.setLock(true);
        CardStatus locked = card.status();
        assertEquals(CardStatus.State.BLOCKED, locked.state());
        assertTrue(locked.locked());
        assertFalse(locked.pinOk());
        assertEquals(3, locked.triesLeft());
        assertEquals(PinResult.blocked(), card.verifyPin(PIN));
        assertEquals(3, card.status().triesLeft());

        // Lock survives reinsert
        card.reinsert();
        assertTrue(card.status().locked());

        // Unlock without changing PIN
        adminLogin(K_ADMIN);
        card.setLock(false);
        card.reinsert();
        CardStatus unlocked = card.status();
        assertEquals(CardStatus.State.ACTIVE, unlocked.state());
        assertFalse(unlocked.locked());
        assertEquals(3, unlocked.triesLeft());
        assertEquals(PinResult.ok(), card.verifyPin(PIN));
        assertEquals(ProfileTlvTest.FULL, card.readProfile());

        // Also unlocks a card blocked by 3 wrong PINs while keeping the old PIN
        card.reinsert();
        for (int i = 0; i < 3; i++) {
            card.verifyPin(WRONG);
        }
        assertEquals(CardStatus.State.BLOCKED, card.status().state());
        assertFalse(card.status().locked());
        adminLogin(K_ADMIN);
        card.setLock(false);
        card.reinsert();
        assertEquals(CardStatus.State.ACTIVE, card.status().state());
        assertEquals(3, card.status().triesLeft());
        assertEquals(PinResult.ok(), card.verifyPin(PIN));
    }

    /** ISSUE with the default PIN, then the member's first CHANGE PIN to {@link #PIN} in the issuing session. */
    void issue() {
        card.issue(CARD_ID, DEFAULT_PIN, K_ADMIN);
        assertEquals(PinResult.ok(), card.changePin(DEFAULT_PIN, PIN));
    }

    @Test
    void theDefaultPinMustBeChangedBeforeTheCardIsUsed() {
        card.issue(CARD_ID, DEFAULT_PIN, K_ADMIN);
        assertTrue(card.status().mustChangePin());
        card.writeProfile(ProfileTlvTest.FULL); // the issuing session writes the profile
        card.reinsert();
        assertEquals(PinResult.ok(), card.verifyPin(DEFAULT_PIN));
        assertEquals(0x6984, assertThrows(CardException.class, card::readProfile).sw());
        assertEquals(0x6A80, assertThrows(CardException.class, () -> card.changePin(DEFAULT_PIN, DEFAULT_PIN)).sw());
        assertEquals(PinResult.ok(), card.changePin(DEFAULT_PIN, PIN));
        assertFalse(card.status().mustChangePin());
        assertEquals(ProfileTlvTest.FULL, card.readProfile());
    }

    @Test
    void aPinResetChallengeSaysSoInByteZero() {
        issue();
        assertEquals(0, card.adminChallenge()[0]);
        assertEquals(1, card.adminChallenge(true)[0]);
    }

    /** C4 as the desk runs it, with the server's half (AES-128-ECB(K_admin, challenge)) computed here. */
    void adminLogin(byte[] kAdmin) {
        card.adminRespond(ApduCardService.adminResponse(kAdmin, card.adminChallenge()));
    }

    @Test
    void adminChallengeIsSingleUse() {
        issue();
        card.reinsert();
        byte[] challenge = card.adminChallenge();
        byte[] response = ApduCardService.adminResponse(K_ADMIN, challenge);
        card.adminRespond(response);
        assertEquals(0x6985, assertThrows(CardException.class, () -> card.adminRespond(response)).sw());
    }

    @Test
    void changePin() {
        issue();
        card.writeProfile(ProfileTlvTest.FULL);
        card.reinsert();
        assertEquals(PinResult.wrong(2), card.changePin(WRONG, NEW_PIN));
        assertEquals(PinResult.ok(), card.changePin(PIN, NEW_PIN));
        card.reinsert();
        assertEquals(PinResult.wrong(2), card.verifyPin(PIN));
        assertEquals(PinResult.ok(), card.verifyPin(NEW_PIN));
        assertEquals(ProfileTlvTest.FULL, card.readProfile());
        assertEquals(0x6A80, assertThrows(CardException.class, () -> card.changePin(NEW_PIN, "12a456")).sw());
    }

    @Test
    void reinsertRequiresPinAgain() {
        issue();
        card.writeProfile(ProfileTlvTest.FULL);
        assertTrue(card.status().pinOk());
        card.reinsert();
        assertFalse(card.status().pinOk());
        assertEquals(0x6982, assertThrows(CardException.class, card::readProfile).sw());
        assertEquals(0x6982, assertThrows(CardException.class, card::readPhoto).sw());
        card.verifyPin(PIN);
        assertEquals(ProfileTlvTest.FULL, card.readProfile());
    }

    @Test
    void newBlankCardStartsOver() {
        issue();
        card.newBlankCard();
        assertEquals(CardStatus.State.BLANK, card.status().state());
        card.issue(CARD_ID, NEW_PIN, K_ADMIN);
        assertEquals(CardStatus.State.ACTIVE, card.status().state());
    }

    @Test
    void blockedCardStillAuthenticates() throws Exception {
        issue();
        card.reinsert();
        for (int i = 0; i < 3; i++) {
            card.verifyPin(WRONG);
        }
        byte[] nonce = new byte[32];
        Signature v = Signature.getInstance("SHA256withRSA");
        v.initVerify(card.publicKey());
        v.update(CARD_ID);
        v.update(nonce);
        assertTrue(v.verify(card.authenticate(nonce))); // card-spec §3: the desk still recognises a blocked card
        assertEquals(0x6982, assertThrows(CardException.class, card::readProfile).sw());
    }

    @Test
    void wrongLengthAdminResponseIsRejectedAndConsumesChallenge() {
        issue();
        card.reinsert();
        card.adminChallenge();
        assertEquals(0x6700, assertThrows(CardException.class, () -> card.adminRespond(new byte[15])).sw());
        assertEquals(0x6985, assertThrows(CardException.class, () -> card.adminRespond(new byte[16])).sw());
    }

    @Test
    void signatureVerifiesWithCardPublicKey() throws Exception {
        issue();
        card.reinsert();
        byte[] nonce = new byte[32];
        new SecureRandom().nextBytes(nonce);
        byte[] sig = card.authenticate(nonce);
        Signature v = Signature.getInstance("SHA256withRSA");
        v.initVerify(card.publicKey());
        v.update(CARD_ID);
        v.update(nonce);
        assertTrue(v.verify(sig));
    }
}
