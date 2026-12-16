package dev.vy.drt.client.screen;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.vy.drt.config.DungeonLootEntry;
import org.junit.jupiter.api.Test;

class LootItemPresentationTest {
	@Test
	void importedIdsUseCanonicalMetadataAndEnchantmentLevels() {
		assertEquals("Enchanted Book (Legion I)", display("ENCHANTMENT_ULTIMATE_LEGION_1", null));
		assertEquals("Enchanted Book (Rejuvenate III)", display("ENCHANTMENT_REJUVENATE_3", null));
		assertEquals("Enchanted Book (Feather Falling VI)", display("ENCHANTMENT_FEATHER_FALLING_6", null));
		assertEquals("Undead Essence", display("ESSENCE_UNDEAD", null));
		assertEquals("Crimson Essence", display("ESSENCE_CRIMSON", null));
		assertEquals("Necromancer's Brooch", display("NECROMANCERS_BROOCH", "Necromancer's Brooch"));
		assertEquals("Magma Slug Shard", display("SHARD_MAGMA_SLUG", "Magma Slug Shard"));
		assertEquals("Recorded Name", LootItemPresentation.displayName(new DungeonLootEntry("Recorded Name", "ID", 2), "Catalogue Name"));
	}

	private static String display(String id, String catalogue) {
		return LootItemPresentation.displayName(new DungeonLootEntry(id, id, 1), catalogue);
	}
}
