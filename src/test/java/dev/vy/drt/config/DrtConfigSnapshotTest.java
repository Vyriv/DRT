package dev.vy.drt.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class DrtConfigSnapshotTest {
	@Test
	void pendingOfferSnapshotOwnsItsNestedData() {
		DrtConfig config = new DrtConfig();
		DungeonChestOffer offer = new DungeonChestOffer("Bedrock Chest", new ChestCostBreakdown(),
			500L, List.of(new DungeonLootEntry("Shiny Necron's Handle", "SHINY_NECRON_HANDLE", 1)));
		config.pendingChestOffers.put("run", List.of(offer));

		DrtConfig snapshot = config.snapshot();
		offer.lootEntries.getFirst().quantity = 3;
		offer.lootEntries.getFirst().itemId = "NECRON_HANDLE";
		config.pendingChestOffers.clear();

		var saved = snapshot.pendingChestOffers.get("run").getFirst().lootEntries.getFirst();
		assertEquals(1, saved.quantity);
		assertEquals("SHINY_NECRON_HANDLE", saved.itemId);
	}
}
