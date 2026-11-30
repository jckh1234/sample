package com.example.sessionauth;

import org.junit.jupiter.api.Test;

import javax.servlet.ServletInputStream;
import javax.servlet.http.HttpServletRequest;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CachedBodyHttpServletRequestTest {
    @Test
    void servletCanReadTheBodyAgainAfterTheFilterHasReadIt() throws IOException {
        byte[] body = "{\"tId\":\"1234\"}\n".getBytes(StandardCharsets.UTF_8);
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getCharacterEncoding()).thenReturn("UTF-8");
        when(request.getContentLengthLong()).thenReturn(-1L);
        when(request.getInputStream()).thenReturn(ServletStreams.input(body));

        CachedBodyHttpServletRequest cached = new CachedBodyHttpServletRequest(request);

        assertArrayEquals(body, readAll(cached.getInputStream()));
        assertArrayEquals(body, readAll(cached.getInputStream()));
        assertEquals("{\"tId\":\"1234\"}\n", readFully(cached.getReader()));
        assertEquals(body.length, cached.getContentLength());
        assertEquals(body.length, cached.getContentLengthLong());
        verify(request).getInputStream();
    }

    @Test
    void defaultsMissingCharacterEncodingToUtf8() throws IOException {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        HttpServletRequest request = mock(HttpServletRequest.class);
        AtomicReference<String> encoding = new AtomicReference<String>();
        when(request.getCharacterEncoding()).thenAnswer(invocation -> encoding.get());
        doAnswer(invocation -> {
            encoding.set(invocation.getArgument(0));
            return null;
        }).when(request).setCharacterEncoding(anyString());
        when(request.getContentLengthLong()).thenReturn((long) body.length);
        when(request.getInputStream()).thenReturn(ServletStreams.input(body));

        CachedBodyHttpServletRequest cached = new CachedBodyHttpServletRequest(request);

        assertEquals(StandardCharsets.UTF_8.name(), cached.getCharacterEncoding());
        assertEquals("{}", readFully(cached.getReader()));
    }

    @Test
    void rejectsABodyLargerThanTheCacheLimitBeforeReadingIt() throws IOException {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getCharacterEncoding()).thenReturn("UTF-8");
        when(request.getContentLengthLong()).thenReturn(CachedBodyHttpServletRequest.MAX_CACHED_BODY_BYTES + 1L);

        IOException failure = assertThrows(IOException.class, () -> new CachedBodyHttpServletRequest(request));
        assertTrue(failure.getMessage().contains("cache limit"));
        verify(request, never()).getInputStream();
    }

    @Test
    void rejectsAChunkedBodyThatGrowsPastTheCacheLimit() throws IOException {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getCharacterEncoding()).thenReturn("UTF-8");
        when(request.getContentLengthLong()).thenReturn(-1L);
        when(request.getInputStream()).thenReturn(ServletStreams.input(new OversizedInput()));

        assertThrows(IOException.class, () -> new CachedBodyHttpServletRequest(request));
    }

    @Test
    void nonBlockingReadIsRejected() throws IOException {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getCharacterEncoding()).thenReturn("UTF-8");
        when(request.getContentLengthLong()).thenReturn(0L);
        when(request.getInputStream()).thenReturn(ServletStreams.input(new byte[0]));
        CachedBodyHttpServletRequest cached = new CachedBodyHttpServletRequest(request);

        assertThrows(IllegalStateException.class, () -> cached.getInputStream().setReadListener(null));
    }

    private static byte[] readAll(ServletInputStream input) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[64];
        int read;
        while ((read = input.read(chunk)) != -1) {
            buffer.write(chunk, 0, read);
        }
        return buffer.toByteArray();
    }

    private static String readFully(BufferedReader reader) throws IOException {
        StringBuilder text = new StringBuilder();
        char[] chunk = new char[64];
        int read;
        while ((read = reader.read(chunk)) != -1) {
            text.append(chunk, 0, read);
        }
        return text.toString();
    }

    private static final class OversizedInput extends java.io.InputStream {
        private int remaining = CachedBodyHttpServletRequest.MAX_CACHED_BODY_BYTES + 1;

        @Override
        public int read() {
            if (remaining == 0) {
                return -1;
            }
            remaining--;
            return 'a';
        }

        @Override
        public int read(byte[] buffer, int offset, int length) {
            if (remaining == 0) {
                return -1;
            }
            int count = Math.min(length, remaining);
            for (int i = 0; i < count; i++) {
                buffer[offset + i] = 'a';
            }
            remaining -= count;
            return count;
        }
    }
}
