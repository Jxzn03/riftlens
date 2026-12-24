package com.leaguetool.log;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

/**
 * Ersatz für {@code System.err}, der zeilenweise an einen Empfänger weitergibt. {@code println(Object)} reicht den
 * ganzen Text in einem Stück weiter: So bleibt ein mehrzeiliger Ausnahmetext aus {@code printStackTrace} zusammen und
 * wird als solcher erkannt.
 */
final class ErrorStream extends PrintStream {

    private final Lines lines;

    ErrorStream(Consumer<String> sink) {
        this(new Lines(sink));
    }

    private ErrorStream(Lines lines) {
        super(lines, false, StandardCharsets.UTF_8);
        this.lines = lines;
    }

    @Override
    public void println(String text) {
        synchronized (this) {
            lines.complete(String.valueOf(text));
        }
    }

    @Override
    public void println(Object value) {
        println(String.valueOf(value));
    }

    /** Sammelt Bytes bis zum Zeilenende. */
    private static final class Lines extends OutputStream {

        /** Längere Zeilen werden abgeschnitten, der Rest entfällt. */
        private static final int MAX = 64 * 1024;

        private final Consumer<String> sink;
        private final ByteArrayOutputStream pending = new ByteArrayOutputStream();

        private Lines(Consumer<String> sink) {
            this.sink = sink;
        }

        @Override
        public synchronized void write(int b) {
            if (b == '\n') {
                complete("");
            } else if (pending.size() < MAX) {
                pending.write(b);
            }
        }

        @Override
        public synchronized void write(byte[] bytes, int offset, int length) {
            for (int i = offset; i < offset + length; i++) {
                write(bytes[i]);
            }
        }

        /** Schließt die angefangene Zeile mit {@code rest} ab und gibt sie weiter. */
        synchronized void complete(String rest) {
            String text = pending.toString(StandardCharsets.UTF_8) + rest;
            pending.reset();
            if (!text.isBlank()) {
                sink.accept(text);
            }
        }
    }
}
