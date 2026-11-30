package com.example.sessionauth;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionTidValidatorStubTest {
    private final SessionTidValidator stub = new SessionTidValidatorStub();

    @Test
    void rejectsNullEmptyAndBlankValues() {
        assertFalse(stub.matches(null, "1"));
        assertFalse(stub.matches("session", null));
        assertFalse(stub.matches(null, null));
        assertFalse(stub.matches("", "1"));
        assertFalse(stub.matches("session", ""));
        assertFalse(stub.matches("   ", "1"));
        assertFalse(stub.matches("session", " \t "));
    }

    @Test
    void acceptsAnyNonBlankPairUntilTheRealServiceIsWired() {
        assertTrue(stub.matches("session", "1"));
        assertTrue(stub.matches("session", "0"));
        assertTrue(stub.matches("other-session", "abc"));
    }
}
