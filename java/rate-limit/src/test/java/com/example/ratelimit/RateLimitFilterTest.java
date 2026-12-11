package com.example.ratelimit;

import org.junit.jupiter.api.Test;

import javax.servlet.FilterChain;
import javax.servlet.FilterConfig;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import java.util.List;
import java.util.concurrent.ScheduledExecutorService;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RateLimitFilterTest {
    @Test
    void sixtyRequestsCallTheChainAndTheNextDoesNot() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(() -> 1_000L);
        HttpServletRequest request = request("203.0.113.5", "/api/xyz");
        HttpServletResponse response = mock(HttpServletResponse.class);
        FilterChain allowed = mock(FilterChain.class);
        FilterChain rejected = mock(FilterChain.class);

        try (LogCapture logs = new LogCapture(RateLimitFilter.class)) {
            for (int i = 0; i < RateLimitFilter.LIMIT; i++) {
                filter.doFilter(request, response, allowed);
            }
            assertTrue(logs.messages.isEmpty());
            filter.doFilter(request, response, rejected);
            assertEquals(List.of("RATE_LIMIT key=203.0.113.5 path=/api/xyz"), logs.messages);
        }

        verify(allowed, times(RateLimitFilter.LIMIT)).doFilter(request, response);
        verify(rejected, never()).doFilter(any(ServletRequest.class), any(ServletResponse.class));
        verify(response).setStatus(429);
        verify(response).setHeader("Retry-After", "60");
        assertEquals(1, filter.windowCount());
    }

    @Test
    void anotherAddressHasItsOwnWindow() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(() -> 1_000L);
        HttpServletResponse response = mock(HttpServletResponse.class);
        HttpServletRequest first = request("203.0.113.5", "/api/xyz");
        HttpServletRequest second = request("203.0.113.6", "/api/xyz/child");
        FilterChain chain = mock(FilterChain.class);

        for (int i = 0; i < RateLimitFilter.LIMIT; i++) {
            filter.doFilter(first, response, chain);
        }
        filter.doFilter(second, response, chain);

        verify(chain, times(RateLimitFilter.LIMIT + 1))
                .doFilter(any(ServletRequest.class), any(ServletResponse.class));
        assertEquals(2, filter.windowCount());
    }

    @Test
    void windowResetsWhenItIsWindowMsOld() throws Exception {
        ManualClock clock = new ManualClock(5_000L);
        RateLimitFilter filter = new RateLimitFilter(clock);
        HttpServletRequest request = request("203.0.113.5", "/api/xyz");
        HttpServletResponse response = mock(HttpServletResponse.class);
        FilterChain chain = mock(FilterChain.class);

        try (LogCapture logs = new LogCapture(RateLimitFilter.class)) {
            for (int i = 0; i < RateLimitFilter.LIMIT; i++) {
                filter.doFilter(request, response, chain);
            }
            filter.doFilter(request, response, chain);
            verify(chain, times(RateLimitFilter.LIMIT)).doFilter(request, response);

            clock.set(5_000L + RateLimitFilter.WINDOW_MS - 1);
            filter.doFilter(request, response, chain);
            verify(chain, times(RateLimitFilter.LIMIT)).doFilter(request, response);

            clock.set(5_000L + RateLimitFilter.WINDOW_MS);
            filter.doFilter(request, response, chain);
            verify(chain, times(RateLimitFilter.LIMIT + 1)).doFilter(request, response);
            assertEquals(List.of(
                    "RATE_LIMIT key=203.0.113.5 path=/api/xyz",
                    "RATE_LIMIT key=203.0.113.5 path=/api/xyz"), logs.messages);
        }
    }

    @Test
    void evictExpiredRemovesOnlyStaleWindows() throws Exception {
        ManualClock clock = new ManualClock(5_000L);
        RateLimitFilter filter = new RateLimitFilter(clock);
        HttpServletResponse response = mock(HttpServletResponse.class);
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request("203.0.113.5", "/api/xyz"), response, chain);
        clock.set(5_000L + RateLimitFilter.WINDOW_MS - 1);
        filter.evictExpired();
        assertTrue(filter.tracked("203.0.113.5"));

        clock.set(5_000L + RateLimitFilter.WINDOW_MS);
        filter.doFilter(request("203.0.113.6", "/api/xyz"), response, chain);
        filter.evictExpired();

        assertFalse(filter.tracked("203.0.113.5"));
        assertTrue(filter.tracked("203.0.113.6"));
        assertEquals(1, filter.windowCount());
    }

    @Test
    void missingAddressSharesOneBucket() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(() -> 1_000L);
        HttpServletResponse response = mock(HttpServletResponse.class);
        FilterChain chain = mock(FilterChain.class);

        try (LogCapture logs = new LogCapture(RateLimitFilter.class)) {
            for (int i = 0; i < RateLimitFilter.LIMIT; i++) {
                filter.doFilter(request(null, "/api/xyz"), response, chain);
            }
            filter.doFilter(request("", "/api/xyz"), response, chain);
            assertEquals(List.of("RATE_LIMIT key=unknown path=/api/xyz"), logs.messages);
        }

        verify(chain, times(RateLimitFilter.LIMIT))
                .doFilter(any(ServletRequest.class), any(ServletResponse.class));
        assertTrue(filter.tracked("unknown"));
    }

    @Test
    void committedResponseDoesNotContinueTheChain() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(() -> 1_000L);
        HttpServletRequest request = request("203.0.113.5", "/api/xyz");
        HttpServletResponse response = mock(HttpServletResponse.class);
        when(response.isCommitted()).thenReturn(true);
        FilterChain chain = mock(FilterChain.class);

        try (LogCapture logs = new LogCapture(RateLimitFilter.class)) {
            for (int i = 0; i < RateLimitFilter.LIMIT; i++) {
                filter.doFilter(request, response, chain);
            }
            filter.doFilter(request, response, chain);
            assertEquals(List.of("RATE_LIMIT key=203.0.113.5 path=/api/xyz"), logs.messages);
        }

        verify(chain, times(RateLimitFilter.LIMIT)).doFilter(request, response);
        verify(response, never()).setStatus(anyInt());
        verify(response, never()).setHeader(anyString(), anyString());
    }

    @Test
    void nonHttpRequestContinuesTheChain() throws Exception {
        ServletRequest request = mock(ServletRequest.class);
        ServletResponse response = mock(ServletResponse.class);
        FilterChain chain = mock(FilterChain.class);

        new RateLimitFilter().doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
    }

    @Test
    void initStartsCleanupAndDestroyStopsIt() {
        RateLimitFilter filter = new RateLimitFilter();
        filter.init(mock(FilterConfig.class));
        try {
            ScheduledExecutorService scheduler = filter.scheduler();
            assertNotNull(scheduler);
            assertFalse(scheduler.isShutdown());
        } finally {
            filter.destroy();
        }
        assertTrue(filter.scheduler().isShutdown());
    }

    @Test
    void destroyBeforeInitIsSafe() {
        new RateLimitFilter().destroy();
    }

    @Test
    void nullClockIsRejected() {
        assertThrows(NullPointerException.class, () -> new RateLimitFilter(null));
    }

    @Test
    void publicNoArgConstructorIsUsableWithoutInit() throws Exception {
        RateLimitFilter filter = RateLimitFilter.class.getDeclaredConstructor().newInstance();
        HttpServletRequest request = request("203.0.113.5", "/api/xyz");
        HttpServletResponse response = mock(HttpServletResponse.class);
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
    }

    private static HttpServletRequest request(String address, String path) {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getRemoteAddr()).thenReturn(address);
        when(request.getRequestURI()).thenReturn(path);
        return request;
    }
}
