package com.example.sessionauth;

/**
 * Stand-in for the session service used by {@link SessionAuthFilter}.
 *
 * <p>Null, empty, and whitespace-only values return false. Any other pair returns true so the
 * filter can be registered and exercised before a real service exists.
 */
public final class SessionTidValidatorStub implements SessionTidValidator {
    @Override
    public boolean matches(String pSession, String tId) {
        if (isBlank(pSession) || isBlank(tId)) {
            return false;
        }
        // TODO: replace this stub with a real service call that checks whether pSession and tId match.
        return true;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
