package com.tkisor.nekojs.core.log;

import org.slf4j.Logger;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

public class LoggerStream extends OutputStream {
    /// Segment output without newlines to bound memory usage.
    private static final int MAX_LINE_BYTES = 64 * 1024;

    /// After this many lines, the stream drops new output lines and warns once.
    private static final int MAX_TOTAL_LINES = 100_000;

    private final Logger logger;
    private final boolean isErrorPipe;
    private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    private int flushedLines;
    private boolean overflowWarned;
    private boolean closed;

    private static final String WARN_TAG = "[NekoJS_WARN] ";
    private static final String DEBUG_TAG = "[NekoJS_DEBUG] ";

    public LoggerStream(Logger logger, boolean isErrorPipe) {
        this.logger = logger;
        this.isErrorPipe = isErrorPipe;
    }

    @Override
    public void write(int b) {
        if (b == '\n') {
            flush();
        } else if (b != '\r') {
            append(new byte[]{(byte) b}, 0, 1);
        }
    }

    @Override
    public void write(byte[] b, int off, int len) {
        if (b == null) throw new NullPointerException("b");
        if (off < 0 || len < 0 || off + len > b.length) throw new IndexOutOfBoundsException();
        int segmentStart = off;
        for (int i = off; i < off + len; i++) {
            byte c = b[i];
            if (c == '\n') {
                append(b, segmentStart, i);
                flush();
                segmentStart = i + 1;
            } else if (c == '\r') {
                append(b, segmentStart, i);
                segmentStart = i + 1;
            }
        }
        append(b, segmentStart, off + len);
    }

    /// Appends in segments so the buffer never exceeds [#MAX_LINE_BYTES].
    private void append(byte[] b, int from, int to) {
        while (from < to) {
            int chunk = Math.min(MAX_LINE_BYTES - buffer.size(), to - from);
            if (chunk <= 0) {
                flushSegment(false);
                continue;
            }
            buffer.write(b, from, chunk);
            from += chunk;
        }
    }

    @Override
    public void flush() {
        flushSegment(true);
    }

    private void flushSegment(boolean endOfLine) {
        if (buffer.size() > 0) {
            ByteBuffer input = ByteBuffer.wrap(buffer.toByteArray());

            if (flushedLines < MAX_TOTAL_LINES) {
                emit(decode(input, endOfLine));
            } else if (!overflowWarned) {
                overflowWarned = true;
                logger.warn("[NEKO-2004] 脚本输出行数超过 {} 行上限，后续输出将被丢弃（防止日志无限增长） — script output line limit reached", MAX_TOTAL_LINES);
            }
            flushedLines++;
            buffer.reset();
            // A forced split can end with an incomplete UTF-8 sequence. The decoder leaves
            // those bytes unconsumed so they can be decoded with the next segment.
            if (input.hasRemaining() && flushedLines < MAX_TOTAL_LINES) {
                buffer.write(input.array(), input.position(), input.remaining());
            }
        }
    }

    private void emit(String msg) {
        if (isErrorPipe) {
            if (msg.startsWith(WARN_TAG)) {
                logger.warn(msg.substring(WARN_TAG.length()));
            } else {
                logger.error(msg);
            }
        } else {
            if (msg.startsWith(DEBUG_TAG)) {
                logger.debug(msg.substring(DEBUG_TAG.length()));
            } else {
                logger.info(msg);
            }
        }
    }

    /// Flushes pending output once, subject to the stream limits. Closing a Graal context
    /// only detaches user-supplied streams, so the owner must close them explicitly.
    @Override
    public void close() {
        if (closed) return;
        closed = true;
        flush();
    }

    private static String decode(ByteBuffer input, boolean endOfLine) {
        CharBuffer text = CharBuffer.allocate(input.remaining());
        if (StandardCharsets.UTF_8.newDecoder().decode(input, text, endOfLine).isError()) {
            input.position(input.limit());
            return new String(input.array(), Charset.defaultCharset());
        }
        return text.flip().toString();
    }
}
