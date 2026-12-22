package com.leaguetool.util;

import java.io.IOException;

/** Wie {@link java.util.function.Function}, darf aber mit einer {@link IOException} scheitern. */
@FunctionalInterface
public interface IoFunction<T, R> {

    R apply(T value) throws IOException;
}
