package com.example.sessionauth;

import javax.servlet.ReadListener;
import javax.servlet.ServletInputStream;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;

final class ServletStreams {
    private ServletStreams() {
    }

    static ServletInputStream input(byte[] body) {
        return input(new ByteArrayInputStream(body));
    }

    static ServletInputStream input(InputStream source) {
        return new ServletInputStream() {
            @Override
            public int read() throws IOException {
                return source.read();
            }

            @Override
            public int read(byte[] buffer, int offset, int length) throws IOException {
                return source.read(buffer, offset, length);
            }

            @Override
            public boolean isFinished() {
                try {
                    return source.available() == 0;
                } catch (IOException ex) {
                    return true;
                }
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
}
