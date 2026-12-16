package dev.vy.drt.client.screen;

import dev.vy.drt.config.DungeonLootEntry;
import dev.vy.drt.tracking.EnchantedBookIdentity;
import java.util.Locale;

final class LootItemPresentation {
	private LootItemPresentation() {}

	static boolean hasRecordedName(DungeonLootEntry entry) {
		return entry.rawName != null && !entry.rawName.isBlank()
			&& !entry.rawName.strip().equalsIgnoreCase(entry.itemId);
	}

	static String displayName(DungeonLootEntry entry, String resolvedName) {
		if (hasRecordedName(entry)) return EnchantedBookIdentity.presentationName(entry.rawName);
		if (entry.itemId == null || entry.itemId.isBlank()) return "Unknown";
		EnchantedBookIdentity.Book book = EnchantedBookIdentity.fromItemId(entry.itemId);
		if (book != null) return book.displayName();
		if (resolvedName != null && !resolvedName.isBlank()) return resolvedName;
		String id = entry.itemId.toUpperCase(Locale.ROOT);
		if (id.matches("ESSENCE_[A-Z]+")) {
			String type = id.substring("ESSENCE_".length()).toLowerCase(Locale.ROOT);
			return Character.toUpperCase(type.charAt(0)) + type.substring(1) + " Essence";
		}
		return entry.itemId;
	}
}
