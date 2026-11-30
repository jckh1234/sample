package com.example.sessionauth;

/**
 * Decides whether a {@code pSession} cookie and a {@code tId} belong together.
 *
 * <p>Implementations must return false when either value is null, empty, or only whitespace.
 * The filter calls this from concurrent requests, so an implementation must be safe for that.
 */
public interface SessionTidValidator {
    /**
     * @param pSession cookie value, never null or blank when the filter itself calls this
     * @param tId      identifier from the last path segment, never null or blank when the filter itself calls this
     * @return true when the two values match
     */
    boolean matches(String pSession, String tId);
}
