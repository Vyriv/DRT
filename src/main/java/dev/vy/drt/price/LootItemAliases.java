package dev.vy.drt.price;

import java.util.Map;
import java.util.Locale;

/** Verified reward identities shared by manual entry, name-only capture and legacy valuation. */
public final class LootItemAliases {
	private static final Map<String, String> NAMES = Map.ofEntries(
		Map.entry("DUNGEON DISC", "DUNGEON_DISC_1"),
		Map.entry("CLOWN DISC", "DUNGEON_DISC_2"),
		Map.entry("WATCHER DISC", "DUNGEON_DISC_3"),
		Map.entry("NECRON DISC", "DUNGEON_DISC_5"),
		Map.entry("SADAN'S BROOCH", "SADAN_BROOCH"),
		Map.entry("LIVID DYE", "DYE_LIVID"),
		Map.entry("NECRON DYE", "DYE_NECRON"),
		Map.entry("HELLSTORM WAND", "HELLSTORM_STAFF"),
		Map.entry("SPIRIT SHORTBOW", "ITEM_SPIRIT_BOW"),
		Map.entry("WITHER SPECTER SHARD", "SHARD_WITHER_SPECTER"));
	private static final Map<String, String> LEGACY = Map.ofEntries(
		Map.entry("DUNGEON_DISC", "DUNGEON_DISC_1"),
		Map.entry("CLOWN_DISC", "DUNGEON_DISC_2"),
		Map.entry("WATCHER_DISC", "DUNGEON_DISC_3"),
		Map.entry("NECRON_DISC", "DUNGEON_DISC_5"),
		Map.entry("SADANS_BROOCH", "SADAN_BROOCH"),
		Map.entry("LIVID_DYE", "DYE_LIVID"),
		Map.entry("NECRON_DYE", "DYE_NECRON"),
		Map.entry("HELLSTORM_WAND", "HELLSTORM_STAFF"),
		Map.entry("ATTRIBUTE_SHARD_WITHER_SPECTER", "SHARD_WITHER_SPECTER"));

	private LootItemAliases() {}

	public static String byName(String name) {
		return name == null ? null : NAMES.get(name.trim().toUpperCase(Locale.ROOT));
	}

	public static String forPricing(String id, String name) {
		if (id == null || id.isBlank()) {
			String known = byName(name);
			return known == null ? "" : known;
		}
		String normalized = id.trim().toUpperCase(Locale.ROOT);
		// BOSS_SPIRIT_BOW is also a real boss item. Only old Shortbow records can be repaired.
		if (normalized.equals("BOSS_SPIRIT_BOW") && "ITEM_SPIRIT_BOW".equals(byName(name))) return "ITEM_SPIRIT_BOW";
		return LEGACY.getOrDefault(normalized, normalized);
	}
}
