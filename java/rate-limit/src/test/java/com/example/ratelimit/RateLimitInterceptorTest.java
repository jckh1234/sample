package com.example.ratelimit;

import org.junit.jupiter.api.Test;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RateLimitInterceptorTest {
    @Test
    void sixtyRequestsAreAllowedAndTheNextIsRejected() {
        RateLimitInterceptor interceptor = new RateLimitInterceptor(() -> 1_000L);
        HttpServletRequest request = request("203.0.113.5", "/api/xyz");
        HttpServletResponse response = mock(HttpServletResponse.class);

        try (LogCapture logs = new LogCapture(RateLimitInterceptor.class)) {
            for (int i = 0; i < RateLimitInterceptor.LIMIT; i++) {
                assertTrue(interceptor.preHandle(request, response, new Object()));
            }
            assertEquals(1, interceptor.windowCount());
            assertTrue(logs.messages.isEmpty());

            assertFalse(interceptor.preHandle(request, response, new Object()));
            assertEquals(List.of("RATE_LIMIT key=203.0.113.5 path=/api/xyz"), logs.messages);
        }

        verify(response).setStatus(429);
        verify(response).setHeader("Retry-After", "60");
    }

    @Test
    void anotherAddressHasItsOwnWindow() {
        RateLimitInterceptor interceptor = new RateLimitInterceptor(() -> 1_000L);
        HttpServletResponse response = mock(HttpServletResponse.class);
        HttpServletRequest first = request("203.0.113.5", "/api/xyz");
        HttpServletRequest second = request("203.0.113.6", "/api/xyz/child");

        try (LogCapture logs = new LogCapture(RateLimitInterceptor.class)) {
            for (int i = 0; i < RateLimitInterceptor.LIMIT; i++) {
                assertTrue(interceptor.preHandle(first, response, new Object()));
            }
            assertTrue(interceptor.preHandle(second, response, new Object()));
            assertFalse(interceptor.preHandle(first, response, new Object()));
            assertEquals(List.of("RATE_LIMIT key=203.0.113.5 path=/api/xyz"), logs.messages);
        }
        assertEquals(2, interceptor.windowCount());
    }

    @Test
    void windowResetsWhenItIsWindowMsOld() {
        ManualClock clock = new ManualClock(5_000L);
        RateLimitInterceptor interceptor = new RateLimitInterceptor(clock);
        HttpServletRequest request = request("203.0.113.5", "/api/xyz");
        HttpServletResponse response = mock(HttpServletResponse.class);

        try (LogCapture logs = new LogCapture(RateLimitInterceptor.class)) {
            for (int i = 0; i < RateLimitInterceptor.LIMIT; i++) {
                assertTrue(interceptor.preHandle(request, response, new Object()));
            }
            assertFalse(interceptor.preHandle(request, response, new Object()));

            clock.set(5_000L + RateLimitInterceptor.WINDOW_MS - 1);
            assertFalse(interceptor.preHandle(request, response, new Object()));

            clock.set(5_000L + RateLimitInterceptor.WINDOW_MS);
            assertTrue(interceptor.preHandle(request, response, new Object()));
            assertEquals(List.of(
                    "RATE_LIMIT key=203.0.113.5 path=/api/xyz",
                    "RATE_LIMIT key=203.0.113.5 path=/api/xyz"), logs.messages);
        }
        assertEquals(1, interceptor.windowCount());
    }

    @Test
    void evictExpiredRemovesOnlyStaleWindows() {
        ManualClock clock = new ManualClock(5_000L);
        RateLimitInterceptor interceptor = new RateLimitInterceptor(clock);
        HttpServletResponse response = mock(HttpServletResponse.class);

        assertTrue(interceptor.preHandle(request("203.0.113.5", "/api/xyz"), response, new Object()));
        clock.set(5_000L + RateLimitInterceptor.WINDOW_MS - 1);
        interceptor.evictExpired();
        assertTrue(interceptor.tracked("203.0.113.5"));

        clock.set(5_000L + RateLimitInterceptor.WINDOW_MS);
        assertTrue(interceptor.preHandle(request("203.0.113.6", "/api/xyz"), response, new Object()));
        interceptor.evictExpired();

        assertFalse(interceptor.tracked("203.0.113.5"));
        assertTrue(interceptor.tracked("203.0.113.6"));
        assertEquals(1, interceptor.windowCount());
    }

    @Test
    void missingAddressSharesOneBucket() {
        RateLimitInterceptor interceptor = new RateLimitInterceptor(() -> 1_000L);
        HttpServletResponse response = mock(HttpServletResponse.class);
        HttpServletRequest missing = request(null, "/api/xyz");
        HttpServletRequest empty = request("", "/api/xyz");

        try (LogCapture logs = new LogCapture(RateLimitInterceptor.class)) {
            for (int i = 0; i < RateLimitInterceptor.LIMIT; i++) {
                assertTrue(interceptor.preHandle(missing, response, new Object()));
            }
            assertFalse(interceptor.preHandle(empty, response, new Object()));
            assertEquals(List.of("RATE_LIMIT key=unknown path=/api/xyz"), logs.messages);
        }
        assertEquals(1, interceptor.windowCount());
        assertTrue(interceptor.tracked("unknown"));
    }

    @Test
    void nullPathIsLoggedEmpty() {
        RateLimitInterceptor interceptor = new RateLimitInterceptor(() -> 1_000L);
        HttpServletRequest request = request("203.0.113.5", null);
        HttpServletResponse response = mock(HttpServletResponse.class);

        try (LogCapture logs = new LogCapture(RateLimitInterceptor.class)) {
            for (int i = 0; i < RateLimitInterceptor.LIMIT; i++) {
                interceptor.preHandle(request, response, new Object());
            }
            assertFalse(interceptor.preHandle(request, response, new Object()));
            assertEquals(List.of("RATE_LIMIT key=203.0.113.5 path="), logs.messages);
        }
    }

    @Test
    void committedResponseIsLoggedAndNotRewritten() {
        RateLimitInterceptor interceptor = new RateLimitInterceptor(() -> 1_000L);
        HttpServletRequest request = request("203.0.113.5", "/api/xyz");
        HttpServletResponse response = mock(HttpServletResponse.class);
        when(response.isCommitted()).thenReturn(true);

        try (LogCapture logs = new LogCapture(RateLimitInterceptor.class)) {
            for (int i = 0; i < RateLimitInterceptor.LIMIT; i++) {
                assertTrue(interceptor.preHandle(request, response, new Object()));
            }
            assertFalse(interceptor.preHandle(request, response, new Object()));
            assertEquals(List.of("RATE_LIMIT key=203.0.113.5 path=/api/xyz"), logs.messages);
        }

        verify(response, never()).setStatus(anyInt());
        verify(response, never()).setHeader(anyString(), anyString());
    }

    @Test
    void nullClockIsRejected() {
        assertThrows(NullPointerException.class, () -> new RateLimitInterceptor(null));
    }

    @Test
    void limitsMatchTheFilter() {
        assertEquals(60, RateLimitInterceptor.LIMIT);
        assertEquals(60000L, RateLimitInterceptor.WINDOW_MS);
        assertEquals(RateLimitFilter.LIMIT, RateLimitInterceptor.LIMIT);
        assertEquals(RateLimitFilter.WINDOW_MS, RateLimitInterceptor.WINDOW_MS);
    }

    private static HttpServletRequest request(String address, String path) {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getRemoteAddr()).thenReturn(address);
        when(request.getRequestURI()).thenReturn(path);
        return request;
    }
}
