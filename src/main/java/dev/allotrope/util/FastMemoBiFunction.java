package dev.allotrope.util;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;

/**
 * Drop-in for vanilla's memoized BiFunction. Vanilla keys a ConcurrentHashMap by {@code Pair.of(a, b)}; we key an
 * outer map by {@code a} and an inner map by {@code b}, so a hit is two lock-free gets with no allocation. Values are
 * computed at most once per (a, b) via computeIfAbsent, as in vanilla. Null arguments are boxed to a sentinel.
 */
public final class FastMemoBiFunction<T, U, R> implements BiFunction<T, U, R> {
    private static final Object NULL = new Object();
    private final BiFunction<T, U, R> function;
    private final Map<Object, Map<Object, R>> cache = new ConcurrentHashMap<>();

    public FastMemoBiFunction(BiFunction<T, U, R> function) {
        this.function = function;
    }

    @Override
    public R apply(T a, U b) {
        Object ka = a == null ? NULL : a;
        Object kb = b == null ? NULL : b;
        Map<Object, R> inner = this.cache.get(ka);
        if (inner == null) {
            inner = this.cache.computeIfAbsent(ka, k -> new ConcurrentHashMap<>(4));
        }
        R r = inner.get(kb);
        if (r == null) {
            r = inner.computeIfAbsent(kb, k -> this.function.apply(a, b));
        }
        return r;
    }

    @Override
    public String toString() {
        return "memoize/2[function=" + this.function + ", size=" + this.cache.size() + "]";
    }
}
