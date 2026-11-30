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
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Requires a {@code pSession} cookie and a {@code tId} taken from the request path, then asks a
 * {@link SessionTidValidator} whether the two match.
 *
 * <p>{@code tId} is the last non-empty segment of the request URI. {@code /some/get/1234} and
 * {@code /some/get/1234/} both yield {@code 1234}. The query string is ignored. The filter does not
 * read or wrap the request body.
 *
 * <p>The no-arg constructor uses {@link SessionTidValidatorStub} so the filter can be declared in
 * {@code web.xml}. Every failed check sends the same HTTP 401 response and does not continue the
 * chain. The response does not say which check failed.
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
        String tId = pathTid(httpRequest.getRequestURI());
        if (isBlank(pSession) || isBlank(tId) || !validator.matches(pSession, tId)) {
            reject(httpResponse);
            return;
        }
        chain.doFilter(httpRequest, httpResponse);
    }

    /**
     * Returns the last non-empty path segment, percent-decoded as UTF-8.
     * A missing segment, a blank segment, or a bad escape returns null.
     * {@code ?} and {@code #} and anything after them are ignored.
     */
    static String pathTid(String requestUri) {
        if (requestUri == null || requestUri.isEmpty()) {
            return null;
        }
        int end = requestUri.length();
        int query = requestUri.indexOf('?');
        if (query >= 0 && query < end) {
            end = query;
        }
        int fragment = requestUri.indexOf('#');
        if (fragment >= 0 && fragment < end) {
            end = fragment;
        }
        String segment = null;
        int start = 0;
        for (int i = 0; i <= end; i++) {
            if (i == end || requestUri.charAt(i) == '/') {
                if (i > start) {
                    segment = requestUri.substring(start, i);
                }
                start = i + 1;
            }
        }
        if (segment == null) {
            return null;
        }
        String decoded = decodeSegment(segment);
        if (decoded == null) {
            return null;
        }
        String trimmed = decoded.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String decodeSegment(String segment) {
        try {
            return URLDecoder.decode(segment.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            return null;
        }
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
