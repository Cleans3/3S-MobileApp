package shelftap.server.security;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Which routes ask for a fresh staff login, and which gate lets a forced-change account through. */
class StaffStepUpFilterUnitTest {
    @Test
    void exactlyTheDangerousRoutesNeedAFreshLogin() {
        String staff = UUID.randomUUID().toString();
        for (String[] route : new String[][] {{"POST", "/api/staff"}, {"PUT", "/api/staff/" + staff}, {"POST", "/api/staff/" + staff + "/password"},
                {"POST", "/api/cards"}, {"PUT", "/api/cards/0123456789ABCDEF/public-key"}, {"POST", "/api/members/" + staff + "/wallet/cash-topup"},
                {"DELETE", "/api/members/" + staff}, {"POST", "/api/members/" + staff + "/password"}}) {
            assertTrue(StaffStepUpFilter.needsFreshLogin(route[0], route[1]), route[0] + " " + route[1]);
        }
        for (String[] route : new String[][] {{"GET", "/api/staff"}, {"POST", "/api/staff/login"}, {"POST", "/api/staff/reauth"},
                {"POST", "/api/staff/me/password"}, {"GET", "/api/staff/me"}, {"PUT", "/api/cards/0123456789ABCDEF/status"},
                {"POST", "/api/cards/0123456789ABCDEF/admin-response"}, {"POST", "/api/cards/0123456789ABCDEF/auth"},
                {"POST", "/api/members"}, {"PUT", "/api/members/" + staff}, {"POST", "/api/fines/" + staff + "/pay"}, {"DELETE", "/api/staff/" + staff}, {"DELETE", "/api/members/" + staff + "/sessions"}}) {
            assertFalse(StaffStepUpFilter.needsFreshLogin(route[0], route[1]), route[0] + " " + route[1]);
        }
    }

    @Test
    void aForcedChangeAccountMayOnlyReadItselfChangeItsPasswordAndUseAuth() {
        assertTrue(StaffPasswordGateFilter.allowed("GET", "/api/staff/me"));
        assertTrue(StaffPasswordGateFilter.allowed("POST", "/api/staff/me/password"));
        assertTrue(StaffPasswordGateFilter.allowed("POST", "/api/auth/logout"));
        assertTrue(StaffPasswordGateFilter.allowed("POST", "/api/auth/refresh"));
        assertFalse(StaffPasswordGateFilter.allowed("GET", "/api/members"));
        assertFalse(StaffPasswordGateFilter.allowed("POST", "/api/staff/reauth"));
        assertFalse(StaffPasswordGateFilter.allowed("PUT", "/api/staff/me"));
        assertFalse(StaffPasswordGateFilter.allowed("GET", "/api/authors"));
        assertEquals(false, StaffPasswordGateFilter.allowed("POST", "/api/staff"));
    }
}
