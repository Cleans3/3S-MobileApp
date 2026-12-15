package shelftap.server.card;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import shelftap.server.audit.AuditService;
import shelftap.server.auth.RefreshToken;
import shelftap.server.auth.RefreshTokenRepository;
import shelftap.server.auth.TokenService;
import shelftap.server.member.MemberRepository;
import shelftap.server.wallet.FeeService;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Unit tests for CardService.blockOwnCard (kiosk "3 wrong PINs" report); run without Docker. */
class CardBlockedUnitTest {
    private static final String CARD_ID = "00000000000104E0";

    private CardRepository cards;
    private RefreshTokenRepository refreshTokens;
    private CardService service;
    private UUID memberId;
    private UUID family;
    private Card card;

    @BeforeEach
    void setUp() {
        cards = mock(CardRepository.class);
        refreshTokens = mock(RefreshTokenRepository.class);
        service = new CardService(cards, mock(CardChallengeRepository.class), mock(MemberRepository.class), refreshTokens,
                mock(TokenService.class), mock(CardCrypto.class), mock(AuditService.class),
                Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), ZoneOffset.UTC), mock(FeeService.class),
                mock(shelftap.server.auth.TrustedDevices.class));
        memberId = UUID.randomUUID();
        family = UUID.randomUUID();
        card = new Card();
        card.cardId = CARD_ID;
        card.memberId = memberId;
        card.status = Card.Status.ACTIVE;
        RefreshToken token = new RefreshToken();
        token.cardId = CARD_ID;
        when(refreshTokens.findFirstByFamilyIdAndCardIdIsNotNull(family)).thenReturn(Optional.of(token));
        when(cards.findById(CARD_ID)).thenReturn(Optional.of(card));
    }

    @Test
    void blocksTheCardOfThisSessionAndRevokesItsTokens() {
        service.blockOwnCard(memberId, family);
        assertEquals(Card.Status.BLOCKED, card.status);
        verify(refreshTokens).revokeForCard(any(), any());
    }

    @Test
    void passwordSessionWithoutACardIsForbidden() {
        UUID pwdFamily = UUID.randomUUID();
        when(refreshTokens.findFirstByFamilyIdAndCardIdIsNotNull(pwdFamily)).thenReturn(Optional.empty());
        ApiException ex = assertThrows(ApiException.class, () -> service.blockOwnCard(memberId, pwdFamily));
        assertEquals(ErrorCode.FORBIDDEN, ex.code);
        assertEquals(Card.Status.ACTIVE, card.status);
        verify(cards, never()).save(any());
    }

    @Test
    void cannotBlockSomeoneElsesCard() {
        ApiException ex = assertThrows(ApiException.class, () -> service.blockOwnCard(UUID.randomUUID(), family));
        assertEquals(ErrorCode.FORBIDDEN, ex.code);
        assertEquals(Card.Status.ACTIVE, card.status);
    }
}
