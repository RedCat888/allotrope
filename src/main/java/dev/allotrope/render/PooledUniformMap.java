package dev.allotrope.render;

import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * Allocation-free flat-array {@link HashMap} specialization for {@code FrontendRenderPass.uniforms}.
 *
 * <p>A render pass binds only a handful of named uniforms (~4-12 strings). Storing them in parallel arrays avoids
 * allocating {@code HashMap$Node} instances and table arrays on every render pass while preserving full
 * {@link HashMap} assignability and semantics. Falls back to {@link HashMap} storage if a pass ever exceeds
 * {@link #INLINE_CAP} distinct uniforms.
 */
public final class PooledUniformMap extends HashMap<String, Object> {
    private static final int INLINE_CAP = 24;

    public final Object[] slotVals = new Object[UniformSlots.MAX_SLOTS];
    public long slotMask;

    private final String[] keys = new String[INLINE_CAP];
    private final Object[] vals = new Object[INLINE_CAP];
    private int count;
    private boolean overflowed;

    public PooledUniformMap() {
        super(0);
    }

    /** O(1) bitmask slot write used by {@code FrontendRenderPassFastMixin}. */
    public void putSlot(int slot, Object value) {
        long bit = 1L << slot;
        if (value == null) {
            this.slotMask &= ~bit;
            this.slotVals[slot] = null;
        } else {
            this.slotMask |= bit;
            this.slotVals[slot] = value;
        }
    }

    public boolean hasExtraEntries() {
        return this.overflowed || this.count > 0;
    }

    public void forEachExtra(BiConsumer<? super String, ? super Object> action) {
        if (this.overflowed) {
            super.forEach(action);
            return;
        }
        String[] ks = this.keys;
        Object[] vs = this.vals;
        int n = this.count;
        for (int i = 0; i < n; i++) {
            action.accept(ks[i], vs[i]);
        }
    }

    private int indexOf(Object key) {
        if (!(key instanceof String sk)) {
            return -1;
        }
        String[] ks = this.keys;
        int n = this.count;
        // Uniform names are usually interned constants; check identity first.
        for (int i = 0; i < n; i++) {
            if (ks[i] == sk) {
                return i;
            }
        }
        for (int i = 0; i < n; i++) {
            if (sk.equals(ks[i])) {
                return i;
            }
        }
        return -1;
    }

    private void spillToSuper() {
        for (int i = 0; i < this.count; i++) {
            super.put(this.keys[i], this.vals[i]);
            this.keys[i] = null;
            this.vals[i] = null;
        }
        this.count = 0;
        this.overflowed = true;
    }

    @Override
    public Object get(Object key) {
        if (key instanceof String s) {
            int slot = UniformSlots.slotOf(s);
            if (slot >= 0 && (this.slotMask & (1L << slot)) != 0L) {
                return this.slotVals[slot];
            }
        }
        if (this.overflowed) {
            return super.get(key);
        }
        int idx = this.indexOf(key);
        return idx >= 0 ? this.vals[idx] : null;
    }

    @Override
    public Object getOrDefault(Object key, Object defaultValue) {
        if (key instanceof String s) {
            int slot = UniformSlots.slotOf(s);
            if (slot >= 0 && (this.slotMask & (1L << slot)) != 0L) {
                return this.slotVals[slot];
            }
        }
        if (this.overflowed) {
            return super.getOrDefault(key, defaultValue);
        }
        int idx = this.indexOf(key);
        return idx >= 0 ? this.vals[idx] : defaultValue;
    }

    @Override
    public boolean containsKey(Object key) {
        if (key instanceof String s) {
            int slot = UniformSlots.slotOf(s);
            if (slot >= 0 && (this.slotMask & (1L << slot)) != 0L) {
                return true;
            }
        }
        if (this.overflowed) {
            return super.containsKey(key);
        }
        return this.indexOf(key) >= 0;
    }

    @Override
    public boolean containsValue(Object value) {
        if (this.overflowed) {
            return super.containsValue(value);
        }
        for (int i = 0; i < this.count; i++) {
            if (Objects.equals(this.vals[i], value)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public Object put(String key, Object value) {
        if (this.overflowed) {
            return super.put(key, value);
        }
        if (key == null) {
            this.spillToSuper();
            return super.put(null, value);
        }
        int idx = this.indexOf(key);
        if (idx >= 0) {
            Object old = this.vals[idx];
            this.vals[idx] = value;
            return old;
        }
        if (this.count == INLINE_CAP) {
            this.spillToSuper();
            return super.put(key, value);
        }
        int n = this.count++;
        this.keys[n] = key;
        this.vals[n] = value;
        return null;
    }

    @Override
    public void putAll(Map<? extends String, ?> m) {
        for (Map.Entry<? extends String, ?> e : m.entrySet()) {
            this.put(e.getKey(), e.getValue());
        }
    }

    @Override
    public Object putIfAbsent(String key, Object value) {
        if (this.overflowed) {
            return super.putIfAbsent(key, value);
        }
        int idx = this.indexOf(key);
        if (idx >= 0 && this.vals[idx] != null) {
            return this.vals[idx];
        }
        return this.put(key, value);
    }

    @Override
    public Object computeIfAbsent(String key, Function<? super String, ?> mappingFunction) {
        if (this.overflowed) {
            return super.computeIfAbsent(key, mappingFunction);
        }
        Objects.requireNonNull(mappingFunction);
        int idx = this.indexOf(key);
        if (idx >= 0 && this.vals[idx] != null) {
            return this.vals[idx];
        }
        Object v = mappingFunction.apply(key);
        if (v != null) {
            this.put(key, v);
        }
        return v;
    }

    @Override
    public Object remove(Object key) {
        if (this.overflowed) {
            return super.remove(key);
        }
        int idx = this.indexOf(key);
        if (idx < 0) {
            return null;
        }
        Object old = this.vals[idx];
        int last = --this.count;
        if (idx != last) {
            this.keys[idx] = this.keys[last];
            this.vals[idx] = this.vals[last];
        }
        this.keys[last] = null;
        this.vals[last] = null;
        return old;
    }

    @Override
    public void forEach(BiConsumer<? super String, ? super Object> action) {
        if (this.overflowed) {
            super.forEach(action);
            return;
        }
        Objects.requireNonNull(action);
        String[] ks = this.keys;
        Object[] vs = this.vals;
        int n = this.count;
        for (int i = 0; i < n; i++) {
            action.accept(ks[i], vs[i]);
        }
    }

    @Override
    public int size() {
        return this.overflowed ? super.size() : this.count;
    }

    @Override
    public boolean isEmpty() {
        return this.overflowed ? super.isEmpty() : this.count == 0;
    }

    @Override
    public void clear() {
        long m = this.slotMask;
        if (m != 0L) {
            Object[] sv = this.slotVals;
            while (m != 0L) {
                int s = Long.numberOfTrailingZeros(m);
                m &= m - 1L;
                sv[s] = null;
            }
            this.slotMask = 0L;
        }
        if (this.overflowed) {
            super.clear();
            this.overflowed = false;
        } else if (this.count > 0) {
            Arrays.fill(this.keys, 0, this.count, null);
            Arrays.fill(this.vals, 0, this.count, null);
            this.count = 0;
        }
    }

    @Override
    public Set<String> keySet() {
        if (this.overflowed) {
            return super.keySet();
        }
        Set<String> set = new LinkedHashSet<>(this.count * 2);
        for (int i = 0; i < this.count; i++) {
            set.add(this.keys[i]);
        }
        return set;
    }

    @Override
    public Collection<Object> values() {
        if (this.overflowed) {
            return super.values();
        }
        ArrayList<Object> list = new ArrayList<>(this.count);
        for (int i = 0; i < this.count; i++) {
            list.add(this.vals[i]);
        }
        return list;
    }

    @Override
    public Set<Map.Entry<String, Object>> entrySet() {
        if (this.overflowed) {
            return super.entrySet();
        }
        Set<Map.Entry<String, Object>> set = new LinkedHashSet<>(this.count * 2);
        for (int i = 0; i < this.count; i++) {
            set.add(new AbstractMap.SimpleEntry<>(this.keys[i], this.vals[i]));
        }
        return set;
    }
}
