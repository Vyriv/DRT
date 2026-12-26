package dev.vy.drt.client.tracker;

import dev.vy.drt.config.CroesusPosition;
import java.util.List;
import org.junit.jupiter.api.Test;

import static dev.vy.drt.client.tracker.CroesusLayout.Part.*;
import static org.junit.jupiter.api.Assertions.*;

class CroesusLayoutTest {
	private static final List<CroesusLayout.Row> OFFERS = CroesusLayout.offers(9, 6, true, true);

	private static CroesusLayout place(int w, int h, CroesusPosition position, List<CroesusLayout.Row> rows) {
		return CroesusLayout.place(w, h, (w - 176) / 2 + 176, (h - 222) / 2, position, rows);
	}

	private static CroesusLayout.Row find(CroesusLayout panel, CroesusLayout.Part part) {
		return panel.rows().stream().filter(row -> row.part() == part).findFirst().orElseThrow();
	}

	@Test
	void defaultAndResetFollowTheContainer() {
		var frame = CroesusLayout.place(800, 440, 420, 90, CroesusPosition.DEFAULT, OFFERS);
		assertEquals(428, frame.x());
		assertEquals(92, frame.y() + frame.rows().getFirst().textY());
		assertEquals(178, frame.width());
		assertEquals(1f, frame.scale());
		var dragged = frame.drag(800, 440, 18, 260, CroesusPosition.DEFAULT);
		assertTrue(dragged.custom());
		assertEquals(18, CroesusLayout.place(800, 440, 420, 90, dragged, OFFERS).x());
		assertEquals(frame, CroesusLayout.place(800, 440, 420, 90, CroesusPosition.DEFAULT, OFFERS));
	}

	@Test
	void freeDragReachesBothSidesAndClampsPastEveryEdge() {
		var frame = place(910, 540, CroesusPosition.DEFAULT, OFFERS);
		for (int x : new int[] {4, 143, 421, 665, 728}) {
			for (int y : new int[] {4, 27, 133, 293}) {
				var position = frame.drag(910, 540, x, y, CroesusPosition.DEFAULT);
				var moved = place(910, 540, position, OFFERS);
				assertEquals(x, moved.x());
				assertEquals(y, moved.y());
			}
		}
		assertEquals(new CroesusPosition(true, 0, 1), frame.drag(910, 540, -100, 999, CroesusPosition.DEFAULT));
		assertEquals(new CroesusPosition(true, 1, 0), frame.drag(910, 540, 920, -50, CroesusPosition.DEFAULT));
	}

	@Test
	void guiScaleAndDifferentPanelHeightsPreserveTheSavedFractions() {
		var anchor = new CroesusPosition(true, 0.23, 0.83);
		for (int scale : new int[] {1, 2, 3, 4, 6}) {
			int w = 1920 / scale, h = 1080 / scale;
			for (var rows : List.of(OFFERS, CroesusLayout.breakdown(9, 0, false, false, false, false),
					CroesusLayout.breakdown(9, 13, true, true, true, true))) {
				var panel = place(w, h, anchor, rows);
				assertEquals(4 + Math.round((w - panel.width() - 8) * anchor.x()), panel.x());
				assertEquals(4 + Math.round((h - panel.height() - 8) * anchor.y()), panel.y());
				assertTrue(panel.x() + panel.width() <= w - 4);
				assertTrue(panel.y() + panel.height() <= h - 4);
			}
		}
	}

	@Test
	void everyRenderedIconAndLabelHitsItsOwnRowIncludingUnderScaling() {
		for (int count : new int[] {1, 6, 23}) {
			for (int flags = 0; flags < 16; flags++) {
				for (var lines : List.of(CroesusLayout.offers(9, count, (flags & 1) != 0, (flags & 2) != 0),
						CroesusLayout.breakdown(9, count, (flags & 1) != 0, (flags & 2) != 0, (flags & 4) != 0, (flags & 8) != 0))) {
					var panel = place(320, 200, new CroesusPosition(true, 1, 1), lines);
					for (var row : lines) {
						int first = panel.y() + Math.round((row.textY() - 4) * panel.scale());
						int last = panel.y() + Math.round((row.top() + row.height()) * panel.scale()) - 1;
						assertSame(row, panel.rowAt(panel.x(), first));
						assertSame(row, panel.rowAt(panel.x() + panel.width() - 1, last));
						assertSame(row, panel.rowAt(panel.x() + 10, panel.y() + Math.round(row.textY() * panel.scale())));
						assertNotSame(row, panel.rowAt(panel.x(), last + 1));
					}
					assertNull(panel.rowAt(panel.x() - 1, panel.y()));
					assertNull(panel.rowAt(panel.x() + panel.width(), panel.y()));
					assertNull(panel.rowAt(panel.x(), panel.y() + panel.height()));
					assertNull(panel.rowAt(panel.x(), panel.y() - 1));
				}
			}
		}
	}

	@Test
	void recommendationsAndModifiersHaveNoPhantomTargets() {
		var list = place(640, 360, CroesusPosition.DEFAULT, OFFERS);
		var opened = place(640, 360, CroesusPosition.DEFAULT, CroesusLayout.offers(9, 6, false, false));
		assertTrue(opened.height() < list.height());
		assertNull(opened.rowAt(list.x(), list.y() + find(list, NORMAL).top()));
		assertNull(list.rowAt(list.x(), list.y() + find(list, OPEN).top() - 1));
		assertEquals(2, list.rows().stream().filter(row -> row.part() == NORMAL || row.part() == KEY_OPEN).count());
		var all = place(640, 360, CroesusPosition.DEFAULT, CroesusLayout.breakdown(9, 6, true, true, true, true));
		var plain = place(640, 360, CroesusPosition.DEFAULT, CroesusLayout.breakdown(9, 6, false, false, false, false));
		assertEquals(64, all.height() - plain.height());
		assertEquals(TITLE, all.rowAt(all.x(), all.y()).part());
		assertEquals(KEY, all.rowAt(all.x(), all.y() + find(all, KEY).top()).part());
		assertTrue(plain.rows().stream().noneMatch(row -> row.part() == KEY));
		assertEquals(PROFIT, all.rowAt(all.x(), all.y() + all.height() - 1).part());
	}

	@Test
	void oversizedContentFitsAndAnAxisWithoutTravelKeepsItsAnchor() {
		var saved = new CroesusPosition(true, .7, .35);
		var frame = place(156, 104, saved, CroesusLayout.breakdown(12, 18, true, true, true, true));
		assertTrue(frame.scale() < 1);
		assertEquals(4, frame.y());
		assertEquals(100, frame.y() + frame.height());
		assertEquals(.35, frame.drag(156, 104, 15, 999, saved).y());
		var narrow = place(144, 321, saved, OFFERS);
		assertEquals(4, narrow.x());
		assertTrue(narrow.width() <= 136);
	}
}
