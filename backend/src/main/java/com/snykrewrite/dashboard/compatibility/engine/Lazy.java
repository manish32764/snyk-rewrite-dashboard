package com.snykrewrite.dashboard.compatibility.engine;

import java.util.function.Supplier;

/** Memoising supplier: an expensive artefact (API surface, classpath) is computed once, on first use, by any check. */
final class Lazy<T> implements Supplier<T> {

    private final Supplier<T> delegate;
    private boolean computed;
    private T value;
    private RuntimeException failure;

    private Lazy(Supplier<T> delegate) {
        this.delegate = delegate;
    }

    static <T> Lazy<T> of(Supplier<T> supplier) {
        return new Lazy<>(supplier);
    }

    @Override
    public synchronized T get() {
        if (!computed) {
            try {
                value = delegate.get();
            } catch (RuntimeException e) {
                failure = e;
            }
            computed = true;
        }
        if (failure != null) {
            throw failure;
        }
        return value;
    }
}
