package com.example.ratelimit;

import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.FilterConfig;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.logging.Logger;

/**
 * Fixed-window request limit for Tomcat 9 ({@code javax.servlet}, Servlet 4.0).
 *
 * <p>Counts requests in this JVM with a {@link ConcurrentHashMap} keyed by
 * {@link HttpServletRequest#getRemoteAddr()}. A missing address uses the key
 * {@code unknown}. Each key may pass {@link #LIMIT} requests during a window of
 * {@link #WINDOW_MS} milliseconds. The window starts at that key's first request
 * and is not aligned to the clock. The count is updated inside
 * {@link ConcurrentHashMap#compute}, so one key is updated by one thread at a time.
 *
 * <p>When the count exceeds the limit, this logs {@code RATE_LIMIT} with the key
 * and the request path, sets HTTP 429 and {@code Retry-After: 60}, and does not
 * call {@link FilterChain#doFilter}. The map is not shared with other servers.
 * {@code X-Forwarded-For} is not read.
 *
 * <p>{@link #init} starts a single daemon thread that removes windows whose start
 * is at least {@link #WINDOW_MS} old. {@link #destroy} shuts that thread down.
 * If eviction throws, the failure is logged and the next run is still scheduled.
 * The example mapping is {@code /api/xyz} in {@code web.xml}. This filter is a
 * separate example from {@link RateLimitInterceptor}.
 */
public class RateLimitFilter implements Filter {
    public static final int LIMIT = 60;
    public static final long WINDOW_MS = 60000L;

    private static final String UNKNOWN_CLIENT = "unknown";
    private static final String RETRY_AFTER_SECONDS = Long.toString(WINDOW_MS / 1000L);
    /** HTTP 429. Servlet 4.0 has no {@code SC_TOO_MANY_REQUESTS} constant. */
    private static final int TOO_MANY_REQUESTS = 429;
    private static final Logger LOG = Logger.getLogger(RateLimitFilter.class.getName());

    private final LongSupplier clock;
    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<String, Window>();
    private ScheduledExecutorService scheduler;

    public RateLimitFilter() {
        this(System::currentTimeMillis);
    }

    RateLimitFilter(LongSupplier clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public void init(FilterConfig filterConfig) {
        ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "rate-limit-filter");
            thread.setDaemon(true);
            return thread;
        });
        executor.scheduleWithFixedDelay(this::evictQuietly, WINDOW_MS, WINDOW_MS, TimeUnit.MILLISECONDS);
        this.scheduler = executor;
    }

    @Override
    public void destroy() {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        if (!(request instanceof HttpServletRequest) || !(response instanceof HttpServletResponse)) {
            chain.doFilter(request, response);
            return;
        }
        HttpServletRequest httpRequest = (HttpServletRequest) request;
        HttpServletResponse httpResponse = (HttpServletResponse) response;
        String key = clientKey(httpRequest);
        if (!allow(key)) {
            reject(httpResponse, key, requestPath(httpRequest));
            return;
        }
        chain.doFilter(httpRequest, httpResponse);
    }

    /**
     * Removes windows whose start is at least {@link #WINDOW_MS} old.
     * A later request for a removed key starts a new window.
     */
    void evictExpired() {
        long now = clock.getAsLong();
        windows.entrySet().removeIf(entry -> now - entry.getValue().startMillis >= WINDOW_MS);
    }

    private void evictQuietly() {
        try {
            evictExpired();
        } catch (RuntimeException ex) {
            LOG.warning("RATE_LIMIT eviction failed: " + ex.getMessage());
        }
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

    ScheduledExecutorService scheduler() {
        return scheduler;
    }

    private static final class Window {
        private final long startMillis;
        private int count;

        private Window(long startMillis) {
            this.startMillis = startMillis;
        }
    }
}
