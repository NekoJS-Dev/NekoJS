package com.tkisor.nekojs.core.log;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.Appender;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.appender.AsyncAppender;
import org.apache.logging.log4j.core.appender.FileAppender;
import org.apache.logging.log4j.core.config.AppenderRef;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.apache.logging.log4j.core.impl.Log4jLogEvent;
import org.apache.logging.log4j.core.layout.PatternLayout;
import org.apache.logging.log4j.message.SimpleMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static org.apache.logging.log4j.Level.INFO;

/// Manages script loggers and collapses repeated messages to limit log volume.
public final class NekoJSLoggers {

    private static final ConcurrentHashMap<String, Logger> CACHE = new ConcurrentHashMap<>();

    private static final ScheduledExecutorService FLUSHER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "NekoJS-Log-Flusher");
        t.setDaemon(true);
        return t;
    });

    private static final List<CollapsingAppender> APPENDERS = new CopyOnWriteArrayList<>();

    static {
        FLUSHER.scheduleAtFixedRate(NekoJSLoggers::flush, 1, 1, TimeUnit.SECONDS);
    }

    /// Publish pending messages before the game detaches its console.
    public static void flush() {
        for (CollapsingAppender appender : APPENDERS) appender.flush();
    }

    public static Logger get(String name) {
        return CACHE.computeIfAbsent(name, NekoJSLoggers::createLogger);
    }

    /// Registers the logger's appenders on first use. Direct calls and [#get(String)]
    /// share a lock so concurrent callers cannot install duplicates in the same [Configuration].
    public static synchronized Logger createLogger(String name) {
        LoggerContext ctx = (LoggerContext) LogManager.getContext(false);
        Configuration cfg = ctx.getConfiguration();

        String fileAppenderName = "NekoJS-File-" + name;
        String asyncAppenderName = "NekoJS-Async-" + name;
        String collapsingAppenderName = "NekoJS-Collapse-" + name;
        String loggerName = "nekojs." + name;

        if (cfg.getAppenders().containsKey(asyncAppenderName)) {
            return LoggerFactory.getLogger(loggerName);
        }

        Path nekoLogDir = NekoJSPaths.get().gameDir().resolve("logs").resolve("nekojs");
        Path file = nekoLogDir.resolve(name + ".log");
        Path oldLogDir = nekoLogDir.resolve("old");

        try {
            Files.createDirectories(nekoLogDir);
            if (Files.exists(file)) {
                Files.createDirectories(oldLogDir);
                Path backupFile = oldLogDir.resolve(name + ".log");
                Files.move(file, backupFile, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            NekoJS.LOGGER.error("Failed to create or backup log file for script: {}", file, e);
        }

        PatternLayout layout = PatternLayout.newBuilder()
                .withPattern("[%d{HH:mm:ss}] [%level] %msg%n")
                .withConfiguration(cfg)
                .build();

        FileAppender fileAppender = FileAppender.newBuilder()
                .withFileName(file.toString())
                .setName(fileAppenderName)
                .setLayout(layout)
                .withAppend(true)
                .setConfiguration(cfg)
                .build();
        fileAppender.start();
        cfg.addAppender(fileAppender);

        AppenderRef appenderRef = AppenderRef.createAppenderRef(fileAppenderName, null, null);
        AsyncAppender asyncAppender = AsyncAppender.newBuilder()
                .setName(asyncAppenderName)
                .setConfiguration(cfg)
                .setAppenderRefs(new AppenderRef[]{appenderRef})
                .setBufferSize(2048)
                .build();
        asyncAppender.start();
        cfg.addAppender(asyncAppender);

        CollapsingAppender collapsingAppender = new CollapsingAppender(collapsingAppenderName, asyncAppender);
        collapsingAppender.start();
        cfg.addAppender(collapsingAppender);
        APPENDERS.add(collapsingAppender);

        LoggerConfig loggerConfig = new LoggerConfig(loggerName, INFO, false) {
            /// Log4j stops logger configs before async appenders. Drain the last group in that order.
            @Override
            public boolean stop(long timeout, TimeUnit unit) {
                collapsingAppender.stop(timeout, unit);
                return super.stop(timeout, unit);
            }
        };

        loggerConfig.addAppender(collapsingAppender, null, null);

        cfg.addLogger(loggerName, loggerConfig);
        ctx.updateLoggers();

        return LoggerFactory.getLogger(loggerName);
    }

    private NekoJSLoggers() {}

    /**
     * Custom Log4j2 appender that intercepts log events and groups the ones with identical
     * characteristics.
     */
    public static class CollapsingAppender extends AbstractAppender {
        private final Appender delegate;
        private LogEvent lastEvent = null;
        private int duplicateCount = 0;

        public CollapsingAppender(String name, Appender delegate) {
            super(name, null, null, true, Property.EMPTY_ARRAY);
            this.delegate = delegate;
        }

        @Override
        public synchronized boolean stop(long timeout, TimeUnit unit) {
            APPENDERS.remove(this);
            flush();
            return super.stop(timeout, unit);
        }

        @Override
        public synchronized void append(LogEvent event) {
            if (isStopped()) return;
            String currentMsg = event.getMessage().getFormattedMessage();
            if (lastEvent != null && lastEvent.getLevel() == event.getLevel()
                    && Objects.equals(currentMsg, lastEvent.getMessage().getFormattedMessage())
                    && exceptionType(lastEvent) == exceptionType(event)) {
                duplicateCount++;
            } else {
                flush();
                lastEvent = event.toImmutable();
                duplicateCount = 1;
            }
        }

        private static Class<?> exceptionType(LogEvent event) {
            Throwable thrown = event.getThrown();
            return thrown == null ? null : thrown.getClass();
        }

        /**
         * Sends the intercepted events to the underlying AsyncAppender for file output, and mirrors them
         * manually to the main console.
         */
        public synchronized void flush() {
            if (lastEvent != null) {
                String newMsg = lastEvent.getMessage().getFormattedMessage();
                if (duplicateCount > 1) {
                    newMsg += " (x" + duplicateCount + ")";
                }

                LogEvent modified = new Log4jLogEvent.Builder(lastEvent)
                        .setMessage(new SimpleMessage(newMsg))
                        .build();
                delegate.append(modified);

                String envName = lastEvent.getLoggerName().replace("nekojs.", "");
                String consoleMsg = "[" + envName + "] " + newMsg;

                Level level = lastEvent.getLevel();
                Throwable t = lastEvent.getThrown();

                if (level == Level.ERROR || level == Level.FATAL) {
                    NekoJS.LOGGER.error(consoleMsg, t);
                } else if (level == Level.WARN) {
                    NekoJS.LOGGER.warn(consoleMsg, t);
                } else if (level == Level.DEBUG) {
                    NekoJS.LOGGER.debug(consoleMsg, t);
                } else {
                    NekoJS.LOGGER.info(consoleMsg, t);
                }

                lastEvent = null;
                duplicateCount = 0;
            }
        }
    }
}
