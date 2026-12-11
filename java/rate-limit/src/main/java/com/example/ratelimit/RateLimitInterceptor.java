package com.example.ratelimit;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.servlet.HandlerInterceptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.logging.Logger;

/**
 * Fixed-window request limit for Spring MVC 5.3.
 *
 * <p>Counts requests in this JVM with a {@link ConcurrentHashMap} keyed by
 * {@link HttpServletRequest#getRemoteAddr()}. A missing address uses the key
 * {@code unknown}. Each key may pass {@link #LIMIT} requests during a window of
 * {@link #WINDOW_MS} milliseconds. The window starts at that key's first request
 * and is not aligned to the clock. The count is updated inside
 * {@link ConcurrentHashMap#compute}, so one key is updated by one thread at a time.
 *
 * <p>When the count exceeds the limit, this logs {@code RATE_LIMIT} with the key
 * and the request path, sets HTTP 429 and {@code Retry-After: 60}, and
 * {@link #preHandle} returns false so the controller is not called.
 *
 * <p>The map is not shared with other servers. {@code X-Forwarded-For} is not read.
 * {@link #evictExpired()} drops windows whose start is at least {@link #WINDOW_MS}
 * old. {@link RateLimitConfiguration} schedules that method and registers this
 * interceptor.
 */
public class RateLimitInterceptor implements HandlerInterceptor {
    public static final int LIMIT = 60;
    public static final long WINDOW_MS = 60000L;

    private static final String UNKNOWN_CLIENT = "unknown";
    private static final String RETRY_AFTER_SECONDS = Long.toString(WINDOW_MS / 1000L);
    /** HTTP 429. Servlet 4.0 has no {@code SC_TOO_MANY_REQUESTS} constant. */
    private static final int TOO_MANY_REQUESTS = 429;
    private static final Logger LOG = Logger.getLogger(RateLimitInterceptor.class.getName());

    private final LongSupplier clock;
    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<String, Window>();

    public RateLimitInterceptor() {
        this(System::currentTimeMillis);
    }

    RateLimitInterceptor(LongSupplier clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String key = clientKey(request);
        if (allow(key)) {
            return true;
        }
        reject(response, key, requestPath(request));
        return false;
    }

    /**
     * Removes windows whose start is at least {@link #WINDOW_MS} old.
     * A later request for a removed key starts a new window.
     */
    @Scheduled(fixedDelay = WINDOW_MS)
    public void evictExpired() {
        long now = clock.getAsLong();
        windows.entrySet().removeIf(entry -> now - entry.getValue().startMillis >= WINDOW_MS);
    }

    private boolean allow(String key) {
        long now = clock.getAsLong();
        int[] observed = new int[1];
        windows.compute(key, (ignored, existing) -> {
            Window window = existing;
            if (window == null || now - window.startMillis >= WINDOW_MS) {
                window = new Window(now);
            }
            window.count++;
            observed[0] = window.count;
            return window;
        });
        return observed[0] <= LIMIT;
    }

    private static void reject(HttpServletResponse response, String key, String path) {
        LOG.warning("RATE_LIMIT key=" + key + " path=" + path);
        if (response.isCommitted()) {
            return;
        }
        response.setStatus(TOO_MANY_REQUESTS);
        response.setHeader("Retry-After", RETRY_AFTER_SECONDS);
    }

    private static String clientKey(HttpServletRequest request) {
        String address = request.getRemoteAddr();
        if (address == null || address.isEmpty()) {
            return UNKNOWN_CLIENT;
        }
        return address;
    }

    private static String requestPath(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path == null ? "" : path;
    }

    int windowCount() {
        return windows.size();
    }

    boolean tracked(String key) {
        return windows.containsKey(key);
    }

    private static final class Window {
        private final long startMillis;
        private int count;

        private Window(long startMillis) {
            this.startMillis = startMillis;
        }
    }
}
