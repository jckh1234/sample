package com.example.sessionauth;

import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.FilterConfig;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.Cookie;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Requires a {@code pSession} cookie and a JSON {@code tId}, then asks a {@link SessionTidValidator}
 * whether the two match.
 *
 * <p>The no-arg constructor uses {@link SessionTidValidatorStub} so the filter can be declared in
 * {@code web.xml}. Every failed check sends the same HTTP 401 response and does not continue the
 * chain. The response does not say which check failed.
 *
 * <p>A blank cookie is rejected before the body is read. When the cookie is present, the body is
 * cached with {@link CachedBodyHttpServletRequest} and that wrapper is what the chain receives.
 */
public class SessionAuthFilter implements Filter {
    public static final String SESSION_COOKIE = "pSession";

    private static final byte[] UNAUTHORIZED_BODY = "Unauthorized".getBytes(StandardCharsets.UTF_8);

    private final SessionTidValidator validator;

    public SessionAuthFilter() {
        this(new SessionTidValidatorStub());
    }

    public SessionAuthFilter(SessionTidValidator validator) {
        this.validator = Objects.requireNonNull(validator, "validator");
    }

    @Override
    public void init(FilterConfig filterConfig) {
    }

    @Override
    public void destroy() {
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        if (!(response instanceof HttpServletResponse)) {
            return;
        }
        HttpServletResponse httpResponse = (HttpServletResponse) response;
        if (!(request instanceof HttpServletRequest)) {
            reject(httpResponse);
            return;
        }
        HttpServletRequest httpRequest = (HttpServletRequest) request;
        String pSession = sessionCookie(httpRequest);
        if (isBlank(pSession)) {
            reject(httpResponse);
            return;
        }

        CachedBodyHttpServletRequest cached;
        try {
            cached = new CachedBodyHttpServletRequest(httpRequest);
        } catch (IOException | RuntimeException ex) {
            reject(httpResponse);
            return;
        }

        final String tId;
        try {
            tId = JsonTidFinder.findTid(cached.cachedBody(), cached.getCharacterEncoding());
        } catch (RuntimeException ex) {
            reject(httpResponse);
            return;
        }
        if (isBlank(tId) || !validator.matches(pSession, tId)) {
            reject(httpResponse);
            return;
        }
        chain.doFilter(cached, httpResponse);
    }

    private static String sessionCookie(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (int i = 0; i < cookies.length; i++) {
            Cookie cookie = cookies[i];
            if (cookie == null || !SESSION_COOKIE.equals(cookie.getName())) {
                continue;
            }
            String value = cookie.getValue();
            if (value == null) {
                return null;
            }
            String trimmed = value.strip();
            return trimmed.isEmpty() ? null : trimmed;
        }
        return null;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static void reject(HttpServletResponse response) throws IOException {
        if (response.isCommitted()) {
            return;
        }
        try {
            response.resetBuffer();
        } catch (IllegalStateException ex) {
            return;
        }
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType("text/plain;charset=UTF-8");
        response.setContentLength(UNAUTHORIZED_BODY.length);
        response.getOutputStream().write(UNAUTHORIZED_BODY);
        response.flushBuffer();
    }
}
