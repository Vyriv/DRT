package dev.vy.drt.client.tracker;

import java.util.Objects;
import java.util.function.Supplier;

/** Retains only the most recent revision. */
final class RenderCache<K, V> {
	private K key;
	private V value;

	V get(K next, Supplier<V> calculate) {
		if (value == null || !Objects.equals(key, next)) {
			V calculated = calculate.get();
			key = next;
			value = calculated;
		}
		return value;
	}

	void clear() {
		key = null;
		value = null;
	}
}
