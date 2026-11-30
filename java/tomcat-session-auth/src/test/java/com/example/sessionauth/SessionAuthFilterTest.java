package com.example.sessionauth;

import org.junit.jupiter.api.Test;

import javax.servlet.FilterChain;
import javax.servlet.ReadListener;
import javax.servlet.ServletException;
import javax.servlet.ServletInputStream;
import javax.servlet.ServletOutputStream;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.WriteListener;
import javax.servlet.http.Cookie;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.IdentityHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SessionAuthFilterTest {
    @Test
    void lastNonEmptyPathSegmentIsTheTid() {
        assertEquals("1234", SessionAuthFilter.pathTid("/some/get/1234"));
        assertEquals("1234", SessionAuthFilter.pathTid("/some/get/1234/"));
        assertEquals("1234", SessionAuthFilter.pathTid("/some/get/1234/?x=1"));
        assertEquals("1234", SessionAuthFilter.pathTid("/some/get/1234?x=1"));
        assertEquals("1234", SessionAuthFilter.pathTid("/some//get///1234//"));
        assertEquals("1234", SessionAuthFilter.pathTid("/app/some/get/1234"));
        assertEquals("get", SessionAuthFilter.pathTid("/some/get/"));
        assertEquals("a+b", SessionAuthFilter.pathTid("/some/get/a+b"));
        assertEquals("12/34", SessionAuthFilter.pathTid("/some/get/12%2F34"));
        assertEquals("1234", SessionAuthFilter.pathTid("/some/get/%31%32%33%34"));
        assertEquals("1234", SessionAuthFilter.pathTid("/some/get/%201234%20"));
        assertNull(SessionAuthFilter.pathTid(null));
        assertNull(SessionAuthFilter.pathTid(""));
        assertNull(SessionAuthFilter.pathTid("/"));
        assertNull(SessionAuthFilter.pathTid("//"));
        assertNull(SessionAuthFilter.pathTid("/some/get/%20%20/"));
        assertNull(SessionAuthFilter.pathTid("/some/get/%"));
        assertNull(SessionAuthFilter.pathTid("/some/get/%ZZ"));
    }

    @Test
    void noArgConstructorForwardsTheOriginalRequestAndDoesNotReadTheBody() throws Exception {
        SessionAuthFilter filter = SessionAuthFilter.class.getDeclaredConstructor().newInstance();
        byte[] body = "untouched".getBytes(StandardCharsets.UTF_8);
        ServletInputStream input = input(body);
        HttpServletRequest request = request(" session-a ", "/some/get/1234", "tId=ignored");
        when(request.getInputStream()).thenReturn(input);
        HttpServletResponse response = response();
        ReadingChain chain = new ReadingChain();

        filter.doFilter(request, response, chain);

        assertTrue(chain.called);
        assertSame(request, chain.forwarded);
        assertArrayEquals(body, readAll(chain.forwarded.getInputStream()));
        verify(request, times(1)).getInputStream();
        verify(request, never()).getReader();
        verify(response, never()).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
    }

    @Test
    void queryStringIsNotTheTid() throws Exception {
        RecordingValidator validator = new RecordingValidator(true);
        HttpServletRequest request = request("abc", "/some/get", "tId=9999");
        ReadingChain chain = new ReadingChain();

        new SessionAuthFilter(validator).doFilter(request, response(), chain);

        assertTrue(chain.called);
        assertEquals("abc", validator.session);
        assertEquals("get", validator.tid);
        verify(request, never()).getInputStream();
        verify(request, never()).getReader();
    }

    @Test
    void trailingSlashUsesTheLastNonEmptySegment() throws Exception {
        RecordingValidator validator = new RecordingValidator(true);
        HttpServletRequest request = request("abc", "/some/get/1234/", null);
        ReadingChain chain = new ReadingChain();

        new SessionAuthFilter(validator).doFilter(request, response(), chain);

        assertEquals("1234", validator.tid);
        assertSame(request, chain.forwarded);
    }

    @Test
    void everyFailureIsTheSameUnauthorizedResponseAndStopsTheChain() throws Exception {
        assertUnauthorized(null, "/some/get/1");
        assertUnauthorized("", "/some/get/1");
        assertUnauthorized("   ", "/some/get/1");
        assertUnauthorized("secret-cookie", "/");
        assertUnauthorized("secret-cookie", "");
        assertUnauthorized("secret-cookie", "/some/get/%20/");
        assertUnauthorized("secret-cookie", "/some/get/%");

        RecordingValidator reject = new RecordingValidator(false);
        byte[] denied = capture(new SessionAuthFilter(reject), "secret-cookie", "/some/get/secret-tid");
        assertArrayEquals("Unauthorized".getBytes(StandardCharsets.UTF_8), denied);
        assertEquals("secret-cookie", reject.session);
        assertEquals("secret-tid", reject.tid);
        assertFalse(new String(denied, StandardCharsets.UTF_8).contains("secret"));
        assertFalse(new String(denied, StandardCharsets.UTF_8).contains("tId"));
    }

    @Test
    void queryOnlyTidIsRejected() throws Exception {
        HttpServletRequest request = request("session", "/", "tId=1234");
        HttpServletResponse response = response();
        FilterChain chain = mock(FilterChain.class);

        new SessionAuthFilter().doFilter(request, response, chain);

        verify(request, never()).getInputStream();
        verify(chain, never()).doFilter(any(ServletRequest.class), any(ServletResponse.class));
        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        assertEquals("Unauthorized", responseText(response));
    }

    @Test
    void firstCookieNamedPSessionWins() throws Exception {
        RecordingValidator validator = new RecordingValidator(true);
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getCookies()).thenReturn(new Cookie[] {
                new Cookie("other", "nope"),
                new Cookie("PSession", "wrong-case"),
                new Cookie(SessionAuthFilter.SESSION_COOKIE, "  first "),
                new Cookie(SessionAuthFilter.SESSION_COOKIE, "second")
        });
        when(request.getRequestURI()).thenReturn("/some/get/9");
        ReadingChain chain = new ReadingChain();

        new SessionAuthFilter(validator).doFilter(request, response(), chain);

        assertTrue(chain.called);
        assertEquals("first", validator.session);
        assertEquals("9", validator.tid);
    }

    @Test
    void emptyFirstCookieFailsWithoutUsingALaterOne() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getCookies()).thenReturn(new Cookie[] {
                new Cookie(SessionAuthFilter.SESSION_COOKIE, " "),
                new Cookie(SessionAuthFilter.SESSION_COOKIE, "later")
        });
        when(request.getRequestURI()).thenReturn("/some/get/9");
        HttpServletResponse response = response();
        FilterChain chain = mock(FilterChain.class);

        new SessionAuthFilter().doFilter(request, response, chain);

        verify(request, never()).getInputStream();
        verify(chain, never()).doFilter(any(ServletRequest.class), any(ServletResponse.class));
        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
    }

    @Test
    void validatorExceptionDoesNotContinueTheChainOrBecome401() throws Exception {
        SessionTidValidator broken = new SessionTidValidator() {
            @Override
            public boolean matches(String pSession, String tId) {
                throw new IllegalStateException("service down");
            }
        };
        HttpServletRequest request = request("session", "/some/get/1", null);
        HttpServletResponse response = response();
        FilterChain chain = mock(FilterChain.class);

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> new SessionAuthFilter(broken).doFilter(request, response, chain));

        assertEquals("service down", failure.getMessage());
        verify(chain, never()).doFilter(any(ServletRequest.class), any(ServletResponse.class));
        verify(response, never()).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
    }

    @Test
    void nullValidatorIsRejectedAtConstruction() {
        assertThrows(NullPointerException.class, () -> new SessionAuthFilter(null));
    }

    private static void assertUnauthorized(String cookie, String uri) throws Exception {
        byte[] body = capture(new SessionAuthFilter(), cookie, uri);
        assertArrayEquals("Unauthorized".getBytes(StandardCharsets.UTF_8), body);
    }

    private static byte[] capture(SessionAuthFilter filter, String cookie, String uri)
            throws IOException, ServletException {
        HttpServletRequest request = request(cookie, uri, "unused=1");
        HttpServletResponse response = response();
        FilterChain chain = mock(FilterChain.class);
        filter.doFilter(request, response, chain);
        verify(request, never()).getInputStream();
        verify(request, never()).getReader();
        verify(chain, never()).doFilter(any(ServletRequest.class), any(ServletResponse.class));
        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        return responseBytes(response);
    }

    private static HttpServletRequest request(String cookieValue, String uri, String query) {
        HttpServletRequest request = mock(HttpServletRequest.class);
        if (cookieValue == null) {
            when(request.getCookies()).thenReturn(null);
        } else {
            when(request.getCookies()).thenReturn(new Cookie[] {
                    new Cookie(SessionAuthFilter.SESSION_COOKIE, cookieValue)
            });
        }
        when(request.getRequestURI()).thenReturn(uri);
        when(request.getQueryString()).thenReturn(query);
        return request;
    }

    private static HttpServletResponse response() throws IOException {
        HttpServletResponse response = mock(HttpServletResponse.class);
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        when(response.getOutputStream()).thenReturn(new ServletOutputStream() {
            @Override
            public void write(int b) {
                sink.write(b);
            }

            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setWriteListener(WriteListener writeListener) {
            }
        });
        when(response.isCommitted()).thenReturn(false);
        BODIES.put(response, sink);
        return response;
    }

    private static final Map<HttpServletResponse, ByteArrayOutputStream> BODIES =
            new IdentityHashMap<HttpServletResponse, ByteArrayOutputStream>();

    private static byte[] responseBytes(HttpServletResponse response) {
        return BODIES.get(response).toByteArray();
    }

    private static String responseText(HttpServletResponse response) {
        return new String(responseBytes(response), StandardCharsets.UTF_8);
    }

    private static ServletInputStream input(byte[] body) {
        ByteArrayInputStream source = new ByteArrayInputStream(body);
        return new ServletInputStream() {
            @Override
            public int read() {
                return source.read();
            }

            @Override
            public int read(byte[] buffer, int offset, int length) {
                return source.read(buffer, offset, length);
            }

            @Override
            public boolean isFinished() {
                return source.available() == 0;
            }

            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setReadListener(ReadListener readListener) {
                throw new UnsupportedOperationException();
            }
        };
    }

    private static byte[] readAll(ServletInputStream input) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[32];
        int read;
        while ((read = input.read(chunk)) != -1) {
            buffer.write(chunk, 0, read);
        }
        return buffer.toByteArray();
    }

    private static final class ReadingChain implements FilterChain {
        private boolean called;
        private ServletRequest forwarded;

        @Override
        public void doFilter(ServletRequest request, ServletResponse response) {
            called = true;
            forwarded = request;
        }
    }

    private static final class RecordingValidator implements SessionTidValidator {
        private final boolean allow;
        private String session;
        private String tid;

        private RecordingValidator(boolean allow) {
            this.allow = allow;
        }

        @Override
        public boolean matches(String pSession, String tId) {
            this.session = pSession;
            this.tid = tId;
            return allow;
        }
    }
}
