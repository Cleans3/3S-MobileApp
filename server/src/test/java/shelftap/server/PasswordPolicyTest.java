package shelftap.server;

import org.junit.jupiter.api.Test;
import shelftap.server.security.PasswordPolicy;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/** The blocklist and pattern rules, without Spring (length is the request's job: 8 to 128). */
class PasswordPolicyTest {
    static final String EMAIL = "nguyen.an@example.vn";
    static final String NAME = "Nguy\u1ec5n V\u0103n An";

    String refusal(String password) {
        return PasswordPolicy.refusal(password, EMAIL, NAME);
    }

    @Test
    void aLongPhraseIsFine() {
        assertNull(refusal("a brand new passphrase"));
        assertNull(refusal("ngày mưa tôi đi mượn sách cũ"));
        assertNull(refusal("correct horse battery"), "short words, not the famous four");
        assertNull(refusal("Tr0ub4dor&3 is a different thing"));
    }

    @Test
    void commonPasswordsAreRefusedWhateverTheCaseSpacesOrPunctuation() {
        assertNotNull(refusal("passwordpassword"));
        assertNotNull(refusal("Password-Password"));
        assertNotNull(refusal("PASSWORD PASSWORD 123"));
        assertNotNull(refusal("I love you, I love you!"));
        assertNotNull(refusal("correct horse battery staple"));
        assertNotNull(refusal("m\u1eadt kh\u1ea9u th\u01b0 vi\u1ec7n 123"));
    }

    @Test
    void trivialPatternsAreRefused() {
        assertNotNull(refusal("aaaaaaaaaaaaaaaa"));
        assertNotNull(refusal("abababababababab"));
        assertNotNull(refusal("abcabcabcabcabcabc"));
        assertNotNull(refusal("1234567890123456"));
        assertNotNull(refusal("abcdefghijklmnopq"));
        assertNotNull(refusal("9876543210987654"));
        assertNotNull(refusal("qwertyuiopasdfgh"));
        assertNotNull(refusal("lkjhgfdsa poiuytrewq"));
    }

    @Test
    void contextWordsAreRefused() {
        assertNotNull(refusal("ShelfTap is my library"));
        assertNotNull(refusal("nguyen.an reads 12 books a year"));
        assertNotNull(refusal("my name is Nguyen and I read"));
        assertNull(refusal("an reads twelve books a year"), "a two-letter word of the name is not a context word");
    }

    @Test
    void eightCharactersCountLettersAndDigitsOnly() {
        assertNull(refusal("plumbus7"));
        assertNotNull(refusal("plumbu-7"), "seven letters and digits once the dash is ignored");
        assertNotNull(refusal("ab cd ef"));
        assertNotNull(refusal("12345678"), "a common password and a run, now reachable at 8");
    }

    @Test
    void aMissingEmailOrNameIsAllowed() {
        assertNull(PasswordPolicy.refusal("a brand new passphrase", null, null));
    }
}
