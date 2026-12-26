package dev.vy.drt.tracking;

import static dev.vy.drt.tracking.RewardMenu.Kind.*;
import static dev.vy.drt.tracking.RewardMenu.View.NONE;
import static org.junit.jupiter.api.Assertions.*;

import dev.vy.drt.tracking.RewardMenu.PendingOpen;
import dev.vy.drt.tracking.RewardMenu.View;
import java.util.List;
import org.junit.jupiter.api.Test;

class RewardMenuTitlesTest {
	private static final String FLOOR = "MASTER CATACOMBS - FLOOR VII";
	private static final String GOLD = "GOLD CHEST";

	private static RewardMenu menu(String title) {
		return new RewardMenu(title, false);
	}

	private static RewardMenu offers(String title) {
		RewardMenu menu = menu(title);
		menu.inspect(11, true, GOLD, List.of("CONTENTS:", "WITHER ESSENCE X10", "COST: 80,000 COINS"), true);
		menu.inspect(12, true, "WOOD", List.of("CONTENTS", "UNDEAD ESSENCE X30", "ALREADY OPENED"), true);
		return menu;
	}

	private static RewardMenu preview(String title) {
		RewardMenu menu = menu(title);
		menu.inspect(13, true, "WITHER ESSENCE", List.of(), true);
		menu.inspect(31, true, "OPEN REWARD CHEST", List.of("COST: 80,000 COINS"), false);
		menu.inspect(49, true, "GO BACK", List.of(), false);
		return menu;
	}

	@Test
	void recognizesExactRunTitlesAndPagesWithServerRunEntries() {
		for (String title : List.of("CROESUS", "(1/3) CROESUS", "(12/14) CROESUS", "CROESUS MENU", "CROESUS CHEST", "VESUVIUS")) {
			RewardMenu main = menu(title);
			main.inspect(4, true, "CLICK TO VIEW", List.of("OPENED CHEST: WOOD"), true);
			assertEquals(NONE, main.identify(NONE, true, false, null));
			main.inspect(10, true, FLOOR, List.of("SCORE: 300 (S+)", "OPENED CHESTS: 1"), true);
			assertEquals(RUNS, main.identify(NONE, false, false, null).kind(), title);
			assertTrue(main.runAt(10));
			assertFalse(main.runAt(4));
		}
		assertFalse(RewardMenuTitles.isBrowser("(0/3) CROESUS"));
		assertFalse(RewardMenuTitles.isBrowser("MY CROESUS STORAGE"));
		assertFalse(RewardMenuTitles.isBrowser("VESUVIUS BACKPACK"));
	}

	@Test
	void sharedFloorRequiresOfferLoreForProfitAndASeparatePreviewForFancy() {
		for (String title : List.of("THE CATACOMBS - FLOOR V", "MASTER CATACOMBS - FLOOR V",
				"MASTER MODE CATACOMBS - FLOOR V", "MASTER MODE THE CATACOMBS - FLOOR V", FLOOR)) {
			RewardMenu list = offers(title);
			View rows = list.identify(NONE, true, false, null);
			assertTrue(rows.profit(true));
			assertFalse(rows.profit(false));
			assertFalse(rows.fancy(true));
			assertEquals("WOOD CHEST", list.offerAt(12));
			assertEquals(GOLD, list.offerAt(11));
			View chest = preview(title).identify(rows, false, false, GOLD);
			assertEquals(PREVIEW, chest.kind());
			assertEquals(GOLD, chest.tier());
			assertFalse(chest.profit(true));
			assertTrue(chest.fancy(true));
			assertFalse(chest.fancy(false));
			assertEquals(OFFERS, list.identify(chest, true, false, GOLD).kind());
		}
	}

	@Test
	void storageAndMisleadingNamesCannotBorrowVisitOrPendingTier() {
		View previous = offers(FLOOR).identify(NONE, true, false, null);
		for (String title : List.of("CHEST", "LARGE CHEST", "ENDER CHEST", "BACKPACK", "GOLD",
				GOLD, "GOLD CHEST STORAGE", FLOOR, FLOOR + " STORAGE", "CROESUS", "CROESUS ITEMS")) {
			RewardMenu storage = menu(title);
			storage.inspect(0, true, "GOLD", List.of(), true);
			storage.inspect(1, true, "GOLD INGOT", List.of("CONTENTS:"), true);
			storage.inspect(2, true, "GOLD CHEST PLATE", List.of("COST: FREE"), true);
			storage.inspect(3, true, "DIAMOND CHEST", List.of("CLICK TO OPEN"), true);
			storage.inspect(4, true, "OPEN REWARD CHEST GUIDE", List.of("OPEN REWARD CHEST"), true);
			storage.inspect(5, true, "CLICK TO OPEN", List.of("CLICK TO OPEN REWARD CHEST!"), true);
			assertEquals(NONE, storage.identify(previous, true, false, GOLD), title);
			assertFalse(storage.identify(previous, true, false, GOLD).fancy(true));
		}
		RewardMenu fake = menu(GOLD);
		fake.inspect(0, true, "OPEN REWARD CHEST", List.of(), true);
		fake.inspect(1, true, "GOLD INGOT", List.of(), true);
		fake.inspect(2, true, "GO BACK", List.of(), true);
		fake.inspect(3, true, "CLOSE", List.of(), true);
		assertEquals(NONE, fake.identify(previous, true, false, GOLD));
		assertEquals(NONE, offers("STORAGE").identify(previous, true, false, GOLD));
		assertEquals(NONE, offers(FLOOR + " STORAGE").identify(previous, true, false, GOLD));
		assertEquals(NONE, preview("GOLD CHEST COLLECTION").identify(previous, true, false, GOLD));
	}

	@Test
	void playerInventoryCannotSupplyAnyEvidence() {
		for (String title : List.of("CROESUS", FLOOR, GOLD)) {
			RewardMenu screen = menu(title);
			screen.inspect(54, false, FLOOR, List.of("SCORE: 300"), true);
			screen.inspect(55, false, GOLD, List.of("CONTENTS:", "ALREADY OPENED"), true);
			screen.inspect(56, false, "OPEN REWARD CHEST", List.of("COST: FREE"), false);
			screen.inspect(57, false, "GO BACK", List.of(), false);
			assertFalse(screen.populated());
			assertNull(screen.offerAt(55));
			assertFalse(screen.runAt(54));
			assertEquals(NONE, screen.identify(NONE, true, false, GOLD));
		}
	}

	@Test
	void closingOrChangingScreensBreaksTheSharedTitleAssociation() {
		View rows = offers(FLOOR).identify(NONE, true, false, null);
		View chest = preview(FLOOR).identify(rows, true, false, GOLD);
		RewardMenu opened = menu(FLOOR);
		opened.inspect(13, true, "ESSENCE", List.of(), true);
		opened.inspect(49, true, "GO BACK", List.of(), false);
		assertEquals(OPENED, opened.identify(chest, true, false, null).kind());
		View unrelated = menu("CHEST").identify(chest, true, false, GOLD);
		assertEquals(NONE, unrelated);
		assertEquals(NONE, opened.identify(unrelated, true, false, GOLD));
		assertEquals(NONE, preview(FLOOR).identify(NONE, true, false, GOLD));
		assertEquals(NONE, preview("THE CATACOMBS - FLOOR II").identify(rows, true, false, GOLD));
		assertEquals(NONE, menu(FLOOR).identify(chest, true, false, GOLD));
	}

	@Test
	void liveDungeonRewardsStayTrackableWithoutFancyEvenWithAnEarlierVisit() {
		View rows = offers(FLOOR).identify(NONE, true, false, null);
		View live = preview(GOLD).identify(rows, false, true, null);
		assertTrue(live.chest());
		assertFalse(live.fancy(true));
		assertFalse(live.browsing());
		RewardMenu opened = menu("BEDROCK CHEST");
		opened.inspect(15, true, "PRECURSOR GEAR", List.of(), true);
		opened.inspect(49, true, "CLOSE", List.of(), false);
		assertEquals(OPENED, opened.identify(NONE, false, true, null).kind());
		assertFalse(preview(GOLD).identify(NONE, false, false, null).fancy(true));
	}

	@Test
	void kuudraKeepsItsOwnTiersAndVanillaPresentation() {
		RewardMenu runs = menu("(1/2) VESUVIUS");
		runs.inspect(10, true, "KUUDRA - BASIC TIER", List.of("PLAYERS:"), true);
		View main = runs.identify(NONE, true, false, null);
		assertEquals(RUNS, main.kind());
		RewardMenu list = menu("KUUDRA - BASIC TIER");
		list.inspect(10, true, "FREE CHEST", List.of("CONTENTS:"), true);
		list.inspect(11, true, "PAID CHEST", List.of("COST: FREE"), true);
		View rows = list.identify(main, true, false, null);
		assertEquals(OFFERS, rows.kind());
		assertFalse(rows.profit(true));
		assertFalse(preview("PAID CHEST").identify(rows, true, false, null).fancy(true));
	}

	@Test
	void rightClickCanOnlyOpenTheIntendedPreviewAndCannotSurviveAnotherTransition() {
		View rows = offers(FLOOR).identify(NONE, true, false, null);
		PendingOpen action = new PendingOpen(FLOOR, GOLD, false);
		assertSame(action, action.follow(rows, false));
		assertNull(action.follow(rows, true));
		assertNull(action.follow(offers("THE CATACOMBS - FLOOR II").identify(rows, true, false, null), false));
		assertNull(action.follow(NONE, true));
		assertNull(action.follow(preview("WOOD CHEST").identify(rows, true, false, GOLD), true));
		View target = preview(FLOOR).identify(rows, true, false, GOLD);
		PendingOpen bound = action.follow(target, true);
		assertTrue(bound.arrived());
		assertSame(bound, bound.follow(target, false));
		assertNull(bound.follow(target, true));
		assertNull(bound.follow(NONE, false));
		assertNull(bound.follow(rows, false));
	}
}
