package dev.vy.drt.price;

import com.google.gson.Gson;
import dev.vy.drt.config.DrtConfig;
import dev.vy.drt.config.DungeonFloor;
import dev.vy.drt.config.DungeonLootEntry;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LootItemAliasesTest {
	private static final String[][] CASES = {
		{"Dungeon Disc", "DUNGEON_DISC", "DUNGEON_DISC_1"},
		{"Clown Disc", "CLOWN_DISC", "DUNGEON_DISC_2"},
		{"Watcher Disc", "WATCHER_DISC", "DUNGEON_DISC_3"},
		{"Necron Disc", "NECRON_DISC", "DUNGEON_DISC_5"},
		{"Sadan's Brooch", "SADANS_BROOCH", "SADAN_BROOCH"},
		{"Livid Dye", "LIVID_DYE", "DYE_LIVID"},
		{"Necron Dye", "NECRON_DYE", "DYE_NECRON"},
		{"Hellstorm Wand", "HELLSTORM_WAND", "HELLSTORM_STAFF"},
		{"Spirit Shortbow", "BOSS_SPIRIT_BOW", "ITEM_SPIRIT_BOW"},
		{"Wither Specter Shard", "ATTRIBUTE_SHARD_WITHER_SPECTER", "SHARD_WITHER_SPECTER"}
	};

	@Test
	void manualSuggestionsAndNameOnlyCaptureUseVerifiedIdentities() {
		var resolver = assertDoesNotThrow(() -> ManualLootSuggestions.class.getDeclaredMethod("resolveItemId", String.class));
		resolver.setAccessible(true);
		for (String[] row : CASES) {
			assertEquals(row[2], assertDoesNotThrow(() -> resolver.invoke(null, row[0])));
			assertEquals(row[2], LootItemAliases.byName(row[0]));
			assertEquals(row[2], LootItemAliases.forPricing("", row[0]));
			assertEquals(row[2], LootItemAliases.forPricing(row[1], row[0]));
			assertEquals(row[2], LootItemAliases.forPricing(row[2], row[0]));
		}
		var suggestions = ManualLootSuggestions.search(DungeonFloor.F7, "");
		for (String[] row : CASES) {
			if (!row[0].endsWith("Disc")) continue;
			assertTrue(suggestions.stream().anyMatch(item -> item.displayName().equals(row[0]) && item.itemId().equals(row[2])));
		}
	}

	@Test
	void automaticChatAndCroesusLoreResolverUseTheSameAliases() throws Exception {
		var tracker = new dev.vy.drt.client.tracker.DungeonRunTrackerFeature();
		var resolver = tracker.getClass().getDeclaredMethod("resolveItemId", String.class);
		resolver.setAccessible(true);
		for (String[] row : CASES) assertEquals(row[2], resolver.invoke(tracker, row[0]));
	}

	@Test
	void legacyAndBlankEntriesReceiveCurrentQuotesWithoutMutatingSavedMaterial() throws Exception {
		var field = PriceCache.class.getDeclaredField("market");
		field.setAccessible(true);
		var previous = field.get(null);
		var install = PriceCache.class.getDeclaredMethod("install", dev.vy.pricing.MarketSnapshot.class);
		install.setAccessible(true);
		try {
			Map<String, dev.vy.pricing.MarketSnapshot.Auction> quotes = new HashMap<>();
			for (int i = 0; i < CASES.length; i++) quotes.put(CASES[i][2], new dev.vy.pricing.MarketSnapshot.Auction(1000D + i, null, 1000D + i, 2));
			install.invoke(null, new dev.vy.pricing.MarketSnapshot(1, Map.of(), quotes, Map.of(), Map.of(), Map.of(),
				Map.of("auction", new dev.vy.pricing.MarketSnapshot.Freshness(System.currentTimeMillis(), 420000L))));
			for (int i = 0; i < CASES.length; i++) {
				String[] row = CASES[i];
				for (String id : List.of(row[1], row[2], "")) {
					var entry = new DungeonLootEntry(row[0], id, 2);
					String saved = new Gson().toJson(entry);
					var reloaded = new Gson().fromJson(saved, DungeonLootEntry.class);
					assertEquals((1000D + i) * 2, DungeonProfitPricing.resolveTotalPriceExact(reloaded, new DrtConfig()));
					assertEquals(saved, new Gson().toJson(reloaded));
					assertEquals(Math.round((1000D + i) * 2), DungeonProfitPricing.calculateLootValue(List.of(reloaded), new DrtConfig()));
				}
			}
		} finally { install.invoke(null, previous); }
	}

	@Test
	void missingMarketDataAndDistinctBossBowArePreserved() {
		assertEquals("BOSS_SPIRIT_BOW", LootItemAliases.forPricing("BOSS_SPIRIT_BOW", "Spirit Bow"));
		assertEquals("BOSS_SPIRIT_BOW", LootItemAliases.forPricing("BOSS_SPIRIT_BOW", ""));
		assertEquals("DUNGEON_DISC_4", LootItemAliases.forPricing("DUNGEON_DISC_4", "Old Disc"));
		assertNull(LootItemAliases.byName("Dungeon Disc Collection"));
		assertEquals("SPIRIT_PET", LootItemAliases.forPricing("SPIRIT_PET", "Spirit Pet"));
		assertTrue(Double.isNaN(DungeonProfitPricing.resolveUnitPriceExact(
			new DungeonLootEntry("Definitely Unavailable Item", "DEFINITELY_UNAVAILABLE_ITEM", 1), new DrtConfig())));
	}
}
