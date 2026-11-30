package com.example.sessionauth;

import org.junit.jupiter.api.Test;

import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.ServletInputStream;
import javax.servlet.ServletOutputStream;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.WriteListener;
import javax.servlet.http.Cookie;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SessionAuthFilterTest {
    @Test
    void noArgConstructorUsesTheStubAndForwardsACachedBody() throws Exception {
        SessionAuthFilter filter = SessionAuthFilter.class.getDeclaredConstructor().newInstance();
        byte[] body = "{\"order\":{\"tId\":\"1234\"}}\n".getBytes(StandardCharsets.UTF_8);
        HttpServletRequest request = request(" session-a ", body);
        HttpServletResponse response = response();
        ReadingChain chain = new ReadingChain();

        filter.doFilter(request, response, chain);

        assertInstanceOf(CachedBodyHttpServletRequest.class, chain.forwarded);
        assertArrayEquals(body, chain.firstRead);
        assertArrayEquals(body, chain.secondRead);
        assertEquals("{\"order\":{\"tId\":\"1234\"}}\n", chain.readerText);
        verify(response, never()).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
    }

    @Test
    void acceptsAPayloadWrappedAsAJsonString() throws Exception {
        RecordingValidator validator = new RecordingValidator(true);
        SessionAuthFilter filter = new SessionAuthFilter(validator);
        String json = "{\"payload\":\"{\\\"tId\\\":\\\"1234\\\"}\",\"other\":true}";
        HttpServletRequest request = request("abc", json.getBytes(StandardCharsets.UTF_8));
        ReadingChain chain = new ReadingChain();

        filter.doFilter(request, response(), chain);

        assertEquals("abc", validator.session);
        assertEquals("1234", validator.tid);
        assertEquals(json, new String(chain.firstRead, StandardCharsets.UTF_8));
    }

    @Test
    void acceptsANumericTid() throws Exception {
        RecordingValidator validator = new RecordingValidator(true);
        SessionAuthFilter filter = new SessionAuthFilter(validator);
        HttpServletRequest request = request("abc", "{\"tId\":1234}".getBytes(StandardCharsets.UTF_8));
        ReadingChain chain = new ReadingChain();

        filter.doFilter(request, response(), chain);

        assertTrue(chain.called);
        assertEquals("1234", validator.tid);
    }

    @Test
    void everyFailureIsTheSameUnauthorizedResponseAndStopsTheChain() throws Exception {
        assertUnauthorized(null, "{\"tId\":\"1\"}");
        assertUnauthorized("", "{\"tId\":\"1\"}");
        assertUnauthorized("   ", "{\"tId\":\"1\"}");
        assertUnauthorized("secret-cookie", "");
        assertUnauthorized("secret-cookie", "   ");
        assertUnauthorized("secret-cookie", "{}");
        assertUnauthorized("secret-cookie", "[]");
        assertUnauthorized("secret-cookie", "not-json");
        assertUnauthorized("secret-cookie", "{\"tid\":\"1\"}");
        assertUnauthorized("secret-cookie", "{\"tId\":\"\"}");
        assertUnauthorized("secret-cookie", "{\"tId\":\"   \"}");
        assertUnauthorized("secret-cookie", "{\"payload\":\"{\\\"tId\\\":\\\"\\\"}\"}");

        RecordingValidator reject = new RecordingValidator(false);
        byte[] denied = capture(new SessionAuthFilter(reject), "secret-cookie", "{\"tId\":\"secret-tid\"}");
        assertArrayEquals("Unauthorized".getBytes(StandardCharsets.UTF_8), denied);
        assertEquals("secret-cookie", reject.session);
        assertEquals("secret-tid", reject.tid);
        assertFalse(new String(denied, StandardCharsets.UTF_8).contains("secret"));
        assertFalse(new String(denied, StandardCharsets.UTF_8).contains("tId"));
    }

    @Test
    void missingCookieDoesNotReadTheBody() throws Exception {
        HttpServletRequest request = request(null, "{\"tId\":\"1\"}".getBytes(StandardCharsets.UTF_8));
        HttpServletResponse response = response();
        FilterChain chain = mock(FilterChain.class);

        new SessionAuthFilter().doFilter(request, response, chain);

        verify(request, never()).getInputStream();
        verify(chain, never()).doFilter(any(ServletRequest.class), any(ServletResponse.class));
        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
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
        byte[] body = "{\"tId\":\"9\"}".getBytes(StandardCharsets.UTF_8);
        when(request.getCharacterEncoding()).thenReturn("UTF-8");
        when(request.getContentLengthLong()).thenReturn((long) body.length);
        when(request.getInputStream()).thenReturn(ServletStreams.input(body));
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
        HttpServletResponse response = response();
        FilterChain chain = mock(FilterChain.class);

        new SessionAuthFilter().doFilter(request, response, chain);

        verify(request, never()).getInputStream();
        verify(chain, never()).doFilter(any(ServletRequest.class), any(ServletResponse.class));
        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
    }

    @Test
    void oversizedBodyIsUnauthorized() throws Exception {
        HttpServletRequest request = request("session", new byte[0]);
        when(request.getContentLengthLong()).thenReturn(CachedBodyHttpServletRequest.MAX_CACHED_BODY_BYTES + 1L);
        HttpServletResponse response = response();
        FilterChain chain = mock(FilterChain.class);

        new SessionAuthFilter().doFilter(request, response, chain);

        verify(chain, never()).doFilter(any(ServletRequest.class), any(ServletResponse.class));
        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        assertEquals("Unauthorized", responseText(response));
    }

    @Test
    void validatorExceptionDoesNotContinueTheChainOrBecome401() throws Exception {
        SessionTidValidator broken = new SessionTidValidator() {
            @Override
            public boolean matches(String pSession, String tId) {
                throw new IllegalStateException("service down");
            }
        };
        HttpServletRequest request = request("session", "{\"tId\":\"1\"}".getBytes(StandardCharsets.UTF_8));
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

    private static void assertUnauthorized(String cookie, String json) throws Exception {
        byte[] body = capture(new SessionAuthFilter(), cookie, json);
        assertArrayEquals("Unauthorized".getBytes(StandardCharsets.UTF_8), body);
    }

    private static byte[] capture(SessionAuthFilter filter, String cookie, String json)
            throws IOException, ServletException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        HttpServletRequest request = request(cookie, body);
        HttpServletResponse response = response();
        FilterChain chain = mock(FilterChain.class);
        filter.doFilter(request, response, chain);
        verify(chain, never()).doFilter(any(ServletRequest.class), any(ServletResponse.class));
        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        return responseBytes(response);
    }

    private static HttpServletRequest request(String cookieValue, byte[] body) throws IOException {
        HttpServletRequest request = mock(HttpServletRequest.class);
        if (cookieValue == null) {
            when(request.getCookies()).thenReturn(null);
        } else {
            when(request.getCookies()).thenReturn(new Cookie[] {
                    new Cookie(SessionAuthFilter.SESSION_COOKIE, cookieValue)
            });
        }
        when(request.getCharacterEncoding()).thenReturn(StandardCharsets.UTF_8.name());
        when(request.getContentLengthLong()).thenReturn((long) body.length);
        when(request.getInputStream()).thenReturn(ServletStreams.input(body));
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
        sink.reset();
        responseBytes(response, sink);
        return response;
    }

    private static final java.util.Map<HttpServletResponse, ByteArrayOutputStream> BODIES =
            new java.util.IdentityHashMap<HttpServletResponse, ByteArrayOutputStream>();

    private static void responseBytes(HttpServletResponse response, ByteArrayOutputStream sink) {
        BODIES.put(response, sink);
    }

    private static byte[] responseBytes(HttpServletResponse response) {
        return BODIES.get(response).toByteArray();
    }

    private static String responseText(HttpServletResponse response) {
        return new String(responseBytes(response), StandardCharsets.UTF_8);
    }

    private static final class ReadingChain implements FilterChain {
        private boolean called;
        private ServletRequest forwarded;
        private byte[] firstRead;
        private byte[] secondRead;
        private String readerText;

        @Override
        public void doFilter(ServletRequest request, ServletResponse response) throws IOException {
            called = true;
            forwarded = request;
            firstRead = readAll(request.getInputStream());
            secondRead = readAll(request.getInputStream());
            readerText = readFully(request.getReader());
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

        private static String readFully(java.io.BufferedReader reader) throws IOException {
            StringBuilder text = new StringBuilder();
            char[] chunk = new char[32];
            int read;
            while ((read = reader.read(chunk)) != -1) {
                text.append(chunk, 0, read);
            }
            return text.toString();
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
