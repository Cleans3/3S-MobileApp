package shelftap.server.security;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import shelftap.server.member.Member;
import shelftap.server.member.MemberRepository;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Unit tests for PasswordChangeGateFilter (amr=card exemption); runs without Docker. */
class PasswordChangeGateFilterUnitTest {
    private MemberRepository members;
    private PasswordChangeGateFilter filter;
    private UUID memberId;

    @BeforeEach
    void setUp() {
        members = mock(MemberRepository.class);
        filter = new PasswordChangeGateFilter(members, JsonMapper.builder().build());
        memberId = UUID.randomUUID();
        Member m = new Member();
        m.id = memberId;
        m.mustChangePassword = true;
        when(members.findById(memberId)).thenReturn(Optional.of(m));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void authenticate(String amr) {
        Jwt jwt = Jwt.withTokenValue("tok")
                .header("alg", "HS256")
                .subject(memberId.toString())
                .claim("role", "MEMBER")
                .claim("amr", List.of(amr))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(600))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    private static MockHttpServletRequest req(String method, String path) {
        MockHttpServletRequest r = new MockHttpServletRequest(method, path);
        r.setServletPath(path);
        return r;
    }

    @Test
    void cardTokenBypassesPasswordChangeGateOnKioskCirculationRoutes() throws Exception {
        authenticate("card");
        String[][] allowed = {
                {"GET", "/api/me"},
                {"GET", "/api/me/loans"},
                {"GET", "/api/me/fines"},
                {"POST", "/api/loans"},
                {"POST", "/api/loans/" + UUID.randomUUID() + "/renew"},
                {"GET", "/api/me/wallet"},
                {"POST", "/api/me/topups"},
                {"GET", "/api/me/topups/" + UUID.randomUUID()},
                {"POST", "/api/me/fines/" + UUID.randomUUID() + "/pay-from-balance"},
                {"POST", "/api/me/card/blocked"},
                // Passed through so MeController returns STEP_UP_REQUIRED instead of PASSWORD_CHANGE_REQUIRED.
                {"GET", "/api/me/history"},
                {"PUT", "/api/me/privacy"}
        };
        for (String[] route : allowed) {
            MockHttpServletRequest req = req(route[0], route[1]);
            MockHttpServletResponse res = new MockHttpServletResponse();
            FilterChain chain = mock(FilterChain.class);
            filter.doFilter(req, res, chain);
            verify(chain).doFilter(req, res);
            assertEquals(200, res.getStatus(), route[0] + " " + route[1]);
        }
    }

    @Test
    void cardPinTokenBypassesPasswordChangeGateOnReturnRouteButPlainCardDoesNot() throws Exception {
        authenticate("card");
        MockHttpServletRequest plainReq = req("POST", "/api/me/returns");
        MockHttpServletResponse plainRes = new MockHttpServletResponse();
        FilterChain plainChain = mock(FilterChain.class);
        filter.doFilter(plainReq, plainRes, plainChain);
        verify(plainChain, never()).doFilter(plainReq, plainRes);
        assertEquals(403, plainRes.getStatus());
        assertTrue(plainRes.getContentAsString().contains("PASSWORD_CHANGE_REQUIRED"));

        Jwt pinJwt = Jwt.withTokenValue("tok")
                .header("alg", "HS256")
                .subject(memberId.toString())
                .claim("role", "MEMBER")
                .claim("amr", List.of("card", "pin"))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(600))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(pinJwt));
        MockHttpServletRequest pinReq = req("POST", "/api/me/returns");
        MockHttpServletResponse pinRes = new MockHttpServletResponse();
        FilterChain pinChain = mock(FilterChain.class);
        filter.doFilter(pinReq, pinRes, pinChain);
        verify(pinChain).doFilter(pinReq, pinRes);
        assertEquals(200, pinRes.getStatus());
    }

    @Test
    void cardTokenStillBlockedOnNonExemptMemberRoutesWhenMustChangePassword() throws Exception {
        authenticate("card");
        String[][] blocked = {
                {"GET", "/api/me/reservations"},
                {"POST", "/api/reservations"},
                {"DELETE", "/api/reservations/" + UUID.randomUUID()}
        };
        for (String[] route : blocked) {
            MockHttpServletRequest req = req(route[0], route[1]);
            MockHttpServletResponse res = new MockHttpServletResponse();
            FilterChain chain = mock(FilterChain.class);
            filter.doFilter(req, res, chain);
            verify(chain, never()).doFilter(req, res);
            assertEquals(403, res.getStatus(), route[0] + " " + route[1]);
            assertTrue(res.getContentAsString().contains("PASSWORD_CHANGE_REQUIRED"), route[0] + " " + route[1]);
        }
    }

    @Test
    void passwordTokenStillBlockedOnAllRoutesExceptMeAndChangePassword() throws Exception {
        authenticate("pwd");
        String[][] blocked = {
                {"GET", "/api/me/loans"},
                {"GET", "/api/me/fines"},
                {"POST", "/api/loans"},
                {"POST", "/api/loans/" + UUID.randomUUID() + "/renew"},
                {"POST", "/api/me/returns"},
                {"GET", "/api/me/wallet"},
                {"POST", "/api/me/topups"},
                {"POST", "/api/me/card/blocked"},
                {"POST", "/api/me/fines/" + UUID.randomUUID() + "/pay-from-balance"},
                {"GET", "/api/me/history"},
                {"PUT", "/api/me/privacy"}
        };
        for (String[] route : blocked) {
            MockHttpServletRequest req = req(route[0], route[1]);
            MockHttpServletResponse res = new MockHttpServletResponse();
            FilterChain chain = mock(FilterChain.class);
            filter.doFilter(req, res, chain);
            verify(chain, never()).doFilter(req, res);
            assertEquals(403, res.getStatus(), route[0] + " " + route[1]);
            assertTrue(res.getContentAsString().contains("PASSWORD_CHANGE_REQUIRED"), route[0] + " " + route[1]);
        }
        for (String[] ok : new String[][]{{"GET", "/api/me"}, {"POST", "/api/me/password"}, {"POST", "/api/me/password/code"}}) {
            MockHttpServletRequest req = req(ok[0], ok[1]);
            MockHttpServletResponse res = new MockHttpServletResponse();
            FilterChain chain = mock(FilterChain.class);
            filter.doFilter(req, res, chain);
            verify(chain).doFilter(req, res);
        }
    }
}
