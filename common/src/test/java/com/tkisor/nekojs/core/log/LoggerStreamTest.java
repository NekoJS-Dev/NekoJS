package com.tkisor.nekojs.core.log;

import org.junit.jupiter.api.Test;
import org.slf4j.Marker;
import org.slf4j.event.Level;
import org.slf4j.helpers.LegacyAbstractLogger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoggerStreamTest {
    @Test
    void utf8CharactersSurviveForcedSplitsAndSeparateWrites() throws IOException {
        int limit = 64 * 1024;
        for (String suffix : List.of("\u00e9X", "\u732bX", "\ud83d\udc31X")) {
            for (int length = limit - 4; length <= limit; length++) {
                String text = "a".repeat(length) + suffix;
                CapturingLogger logger = new CapturingLogger();
                try (LoggerStream stream = new LoggerStream(logger, false)) {
                    byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
                    int split = Math.min(limit, bytes.length);
                    stream.write(bytes, 0, split);
                    for (int i = split; i < bytes.length; i++) stream.write(bytes[i]);
                    stream.write('\n');
                }
                assertEquals(text, String.join("", logger.lines));
                assertTrue(logger.lines.stream().allMatch(line -> line.getBytes(StandardCharsets.UTF_8).length <= limit));
            }
        }
    }

    private static final class CapturingLogger extends LegacyAbstractLogger {
        final List<String> lines = new ArrayList<>();

        @Override public boolean isTraceEnabled() { return false; }
        @Override public boolean isDebugEnabled() { return false; }
        @Override public boolean isInfoEnabled() { return true; }
        @Override public boolean isWarnEnabled() { return false; }
        @Override public boolean isErrorEnabled() { return false; }
        @Override protected String getFullyQualifiedCallerName() { return getClass().getName(); }

        @Override
        protected void handleNormalizedLoggingCall(Level level, Marker marker, String message,
                                                   Object[] arguments, Throwable throwable) {
            lines.add(message);
        }
    }
}
