package com.example.sessionauth;

import javax.servlet.ReadListener;
import javax.servlet.ServletInputStream;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletRequestWrapper;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * Caches the request body so a filter can read it and the servlet can read it again.
 *
 * <p>{@link #getInputStream()} and {@link #getReader()} can both be called, more than once.
 * Each call reads the cached bytes from the start. When the incoming request has no character
 * encoding, this wrapper sets UTF-8 before the body is read.
 */
public final class CachedBodyHttpServletRequest extends HttpServletRequestWrapper {
    static final int MAX_CACHED_BODY_BYTES = 1024 * 1024;

    private final byte[] cachedBody;

    public CachedBodyHttpServletRequest(HttpServletRequest request) throws IOException {
        super(request);
        if (request.getCharacterEncoding() == null) {
            request.setCharacterEncoding(StandardCharsets.UTF_8.name());
        }
        this.cachedBody = readLimited(request);
    }

    byte[] cachedBody() {
        return cachedBody;
    }

    @Override
    public ServletInputStream getInputStream() {
        return new CachedServletInputStream(cachedBody);
    }

    @Override
    public BufferedReader getReader() throws IOException {
        String encoding = getCharacterEncoding();
        Charset charset = encoding == null ? StandardCharsets.UTF_8 : Charset.forName(encoding);
        return new BufferedReader(new InputStreamReader(new ByteArrayInputStream(cachedBody), charset));
    }

    @Override
    public int getContentLength() {
        return cachedBody.length;
    }

    @Override
    public long getContentLengthLong() {
        return cachedBody.length;
    }

    private static byte[] readLimited(HttpServletRequest request) throws IOException {
        long advertised = request.getContentLengthLong();
        if (advertised > MAX_CACHED_BODY_BYTES) {
            throw new IOException("request body exceeds cache limit");
        }
        ServletInputStream input = request.getInputStream();
        if (input == null) {
            return new byte[0];
        }
        int initial = advertised > 0 ? (int) advertised : 256;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(initial);
        byte[] chunk = new byte[4096];
        int total = 0;
        int read;
        while ((read = input.read(chunk)) != -1) {
            total += read;
            if (total > MAX_CACHED_BODY_BYTES) {
                throw new IOException("request body exceeds cache limit");
            }
            buffer.write(chunk, 0, read);
        }
        return buffer.toByteArray();
    }

    private static final class CachedServletInputStream extends ServletInputStream {
        private final ByteArrayInputStream source;

        private CachedServletInputStream(byte[] body) {
            this.source = new ByteArrayInputStream(body);
        }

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
            throw new IllegalStateException("Non-blocking I/O is not supported");
        }
    }
}
