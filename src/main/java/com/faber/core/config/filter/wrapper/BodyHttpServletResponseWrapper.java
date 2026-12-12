package com.faber.core.config.filter.wrapper;

import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.OutputStream;
import java.io.Writer;
import java.io.PrintWriter;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.function.BooleanSupplier;

/** 先写入容器，仅为允许记录的响应保留有限字节。 */
public class BodyHttpServletResponseWrapper extends HttpServletResponseWrapper {
    private final int limit;
    private final BooleanSupplier capture;
    private ServletOutputStream stream;
    private PrintWriter writer;
    private ByteArrayOutputStream sample;
    private long size;
    private boolean truncated;
    private OutputStreamWriter counter;

    public BodyHttpServletResponseWrapper(HttpServletResponse response, int limit, BooleanSupplier capture) {
        super(response);
        this.limit = limit;
        this.capture = capture;
    }

    @Override
    public ServletOutputStream getOutputStream() throws IOException {
        if (writer != null) throw new IllegalStateException("getWriter already called");
        if (stream == null) stream = new LoggingStream(super.getOutputStream());
        return stream;
    }

    @Override
    public PrintWriter getWriter() throws IOException {
        if (writer != null) return writer;
        if (stream != null) throw new IllegalStateException("getOutputStream already called");
        PrintWriter target = super.getWriter();
        Charset charset = Charset.forName(getCharacterEncoding());
        writer = new PrintWriter(new Writer() {
            @Override
            public void write(char[] chars, int offset, int length) throws IOException {
                target.write(chars, offset, length);
                if (counter == null) counter = new OutputStreamWriter(new SampleStream(), charset);
                counter.write(chars, offset, length);
            }

            @Override
            public void flush() throws IOException {
                target.flush();
                finishWriter();
            }

            @Override
            public void close() throws IOException {
                target.close();
                finishWriter();
            }
        });
        return writer;
    }

    /** 仅排空统计编码器，不提交容器响应。 */
    public void finishWriter() throws IOException {
        if (counter != null) counter.flush();
    }

    @Override
    public void resetBuffer() {
        super.resetBuffer();
        clearSample();
    }

    @Override
    public void reset() {
        super.reset();
        stream = null;
        writer = null;
        clearSample();
    }

    private void clearSample() {
        counter = null;
        size = 0;
        sample = null;
        truncated = false;
    }

    @Override
    public void sendError(int status, String message) throws IOException {
        super.sendError(status, message);
        clearSample();
    }

    @Override
    public void sendError(int status) throws IOException {
        super.sendError(status);
        clearSample();
    }

    @Override
    public void sendRedirect(String location) throws IOException {
        super.sendRedirect(location);
        clearSample();
    }

    public long size() {
        return size;
    }

    public boolean isTruncated() {
        return truncated;
    }

    public String capturedBody() {
        if (sample == null) return "";
        String type = getContentType();
        // JSON 字节流未声明字符集时，Servlet 的默认 ISO-8859-1 不适用于 JSON。
        if (writer == null && type != null && !type.toLowerCase(Locale.ROOT).contains("charset")) {
            return sample.toString(StandardCharsets.UTF_8);
        }
        return sample.toString(Charset.forName(getCharacterEncoding()));
    }

    private boolean record(int length) {
        if (length == 0) return false;
        if (size == 0 && limit > 0 && capture.getAsBoolean()) {
            sample = new ByteArrayOutputStream(Math.min(limit, 1024));
        }
        size += length;
        if (sample != null && size > limit) {
            truncated = true;
            sample = null;
        }
        return sample != null;
    }

    private final class SampleStream extends OutputStream {
        @Override
        public void write(int b) {
            if (record(1)) sample.write(b);
        }

        @Override
        public void write(byte[] bytes, int offset, int length) {
            if (record(length)) sample.write(bytes, offset, length);
        }
    }

    private final class LoggingStream extends ServletOutputStream {
        private final ServletOutputStream delegate;

        LoggingStream(ServletOutputStream delegate) {
            this.delegate = delegate;
        }

        @Override
        public void write(int b) throws IOException {
            delegate.write(b);
            if (record(1)) sample.write(b);
        }

        @Override
        public void write(byte[] bytes, int offset, int length) throws IOException {
            delegate.write(bytes, offset, length);
            if (record(length)) sample.write(bytes, offset, length);
        }

        @Override
        public void flush() throws IOException {
            delegate.flush();
        }

        @Override
        public void close() throws IOException {
            delegate.close();
        }

        @Override
        public boolean isReady() {
            return delegate.isReady();
        }

        @Override
        public void setWriteListener(WriteListener listener) {
            delegate.setWriteListener(listener);
        }
    }
}
