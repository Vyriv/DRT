package dev.vy.drt.client.tracker;

import java.util.List;
import dev.vy.drt.client.overlay.OverlayLayout;
import dev.vy.drt.client.overlay.OverlayLayouts;
import dev.vy.drt.client.overlay.OverlayPreset;
import dev.vy.drt.client.overlay.OverlayStats;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RenderCacheTest {
	private record Menu(Object screen, Object menu, int state, long history, long prices, int x, long tick) {}

	@Test
	void highlightingAndRepeatedDrawsShareOneCalculation() {
		var cache = new RenderCache<Menu, List<String>>();
		var calls = new AtomicInteger();
		var key = new Menu(new Object(), new Object(), 1, 2, 3, 4, 5);
		var rows = cache.get(key, () -> { calls.incrementAndGet(); return List.of("Wood"); });
		for (int frame = 0; frame < 120; frame++) {
			assertSame(rows, cache.get(new Menu(key.screen, key.menu, 1, 2, 3, 4, 5),
				() -> { calls.incrementAndGet(); return List.of("Wrong"); }));
		}
		assertEquals(1, calls.get());
	}

	@Test
	void eachMenuDependencyAndExplicitResetInvalidates() {
		var screen = new Object();
		var menu = new Object();
		var key = new Menu(screen, menu, 1, 2, 3, 4, 5);
		for (var changed : List.of(new Menu(new Object(), menu, 1, 2, 3, 4, 5),
				new Menu(screen, new Object(), 1, 2, 3, 4, 5),
				new Menu(screen, menu, 2, 2, 3, 4, 5), new Menu(screen, menu, 1, 3, 3, 4, 5),
				new Menu(screen, menu, 1, 2, 4, 4, 5), new Menu(screen, menu, 1, 2, 3, 9, 5),
				new Menu(screen, menu, 1, 2, 3, 4, 6))) {
			var cache = new RenderCache<Menu, Object>();
			var old = cache.get(key, Object::new);
			assertNotSame(old, cache.get(changed, Object::new));
			cache.clear();
			assertNotSame(old, cache.get(key, Object::new));
		}
	}

	@Test
	void repeatedHudLayoutsReuseMeasurementAndResetControlsInvalidate() {
		var cache = new RenderCache<Boolean, OverlayLayout>();
		var measurements = new AtomicInteger();
		java.util.function.Function<Boolean, OverlayLayout> build = reset -> OverlayLayouts.build(
			OverlayPreset.LEGACY, OverlayStats.previewSample(),
			text -> { measurements.incrementAndGet(); return text.length() * 6; }, 9, null, reset);
		var ordinary = cache.get(false, () -> build.apply(false));
		int initial = measurements.get();
		for (int frame = 0; frame < 120; frame++) {
			assertSame(ordinary, cache.get(false, () -> build.apply(false)));
		}
		assertEquals(initial, measurements.get());
		var inventory = cache.get(true, () -> build.apply(true));
		assertTrue(inventory.height > ordinary.height);
		assertTrue(measurements.get() > initial);
		cache.clear();
		assertNotSame(inventory, cache.get(true, () -> build.apply(true)));
	}

	@Test
	void failedRecalculationDoesNotAssociateOldValueWithNewKey() {
		var cache = new RenderCache<Integer, Object>();
		var previous = cache.get(1, Object::new);
		assertThrows(IllegalStateException.class, () -> cache.get(2, () -> { throw new IllegalStateException(); }));
		assertSame(previous, cache.get(1, Object::new));
		assertNotSame(previous, cache.get(2, Object::new));
	}
}
