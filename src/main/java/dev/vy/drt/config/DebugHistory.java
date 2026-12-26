package dev.vy.drt.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.Strictness;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Version 1 contains only portable history and explicitly selected game settings. */
public final class DebugHistory {
	public static final int MAX_BYTES = 16 * 1024 * 1024;
	private static final Gson JSON = new GsonBuilder().setStrictness(Strictness.STRICT).disableHtmlEscaping().create();
	private static final List<String> SETTINGS = List.of(
		"enabled",
		"trackingEnabled",
		"croesusOverlayEnabled",
		"croesusOverlayPosition",
		"fancyMenuEnabled",
		"essenceCountsTowardProfit",
		"hudX",
		"hudY",
		"hudScale",
		"hudVisibilityMode",
		"hudOverlayPreset",
		"customOverlayLayout",
		"selectedFloor",
		"witherEssenceValuePer",
		"undeadEssenceValuePer",
		"kuudraFaction",
		"kuudraReputation",
		"kuudraReputationKnown",
		"crimsonEssenceBonusPercent",
		"kuudraPetEnabled",
		"kuudraPetRarity",
		"kuudraPetLevel",
		"forceSalvageArmor",
		"forceSalvageWands",
		"forceSalvageEquipment",
		"coolForgedEnabled",
		"coolForgedLevel",
		"bazaarPriceMode",
		"selectedTheme");
	private static final List<String> HISTORY = List.of("runHistory", "runCompletions", "pendingChestOffers",
		"floorRunCounts", "floorRunTimeMs", "legacyRunsCompleted");

	private DebugHistory() {}

	static String export(DrtConfig config) {
		JsonObject tree = JSON.toJsonTree(config).getAsJsonObject();
		JsonObject data = new JsonObject();
		data.addProperty("version", 1);
		data.addProperty("source", "local");
		JsonObject settings = new JsonObject();
		for (String key : SETTINGS) if (tree.has(key)) settings.add(key, tree.get(key));
		data.add("settings", settings);
		for (String key : HISTORY) data.add(key, tree.get(key));
		for (String key : List.of("runCompletions", "runHistory")) {
			for (JsonElement record : data.getAsJsonArray(key)) record.getAsJsonObject().remove("debugImported");
		}
		String payload = JSON.toJson(data);
		require(payload.getBytes(StandardCharsets.UTF_8).length <= MAX_BYTES);
		return payload;
	}

	static DrtConfig prepare(DrtConfig current, String payload, boolean combine) {
		require(payload.getBytes(StandardCharsets.UTF_8).length <= MAX_BYTES);
		JsonObject data = JSON.fromJson(payload, JsonObject.class);
		require(data != null && "1".equals(String.valueOf(data.remove("version"))));
		String source = data.remove("source").getAsString();
		boolean local = "local".equals(source);
		require(local || "uploads".equals(source));
		JsonObject settings = local ? data.remove("settings").getAsJsonObject() : new JsonObject();
		require(SETTINGS.containsAll(settings.keySet()));
		if (settings.has("croesusOverlayPosition")) require(CroesusPosition.valid(settings.get("croesusOverlayPosition")));
		if (local) require(settings.keySet().containsAll(List.of("enabled", "trackingEnabled", "hudScale", "selectedTheme")));
		require(data.keySet().equals(local ? Set.copyOf(HISTORY) : Set.of("runCompletions", "runHistory")));
		for (String key : List.of("runCompletions", "runHistory")) {
			require(data.getAsJsonArray(key).size() <= 100000);
			for (JsonElement el : data.getAsJsonArray(key)) {
				JsonObject row = el.getAsJsonObject();
				require(!row.has("debugImported") && row.has("floor"));
				if (key.equals("runHistory")) require(row.has("lootEntries") && row.has("grade"));
				if (!local) require(row.has("playerUuid") && row.has(key.equals("runHistory") ? "recordId" : "completionId"));
			}
		}
		settings.entrySet().forEach(e -> data.add(e.getKey(), e.getValue()));
		DrtConfig incoming = JSON.fromJson(data, DrtConfig.class);
		// Reject unrecognised nested fields, nulls and Gson's implicit string/number conversions.
		checkShape(data, JSON.toJsonTree(incoming));
		validate(incoming);
		JsonObject base = JSON.toJsonTree(current).getAsJsonObject();
		if (!combine && local) {
			for (String key : SETTINGS) {
				base.remove(key);
				if (settings.has(key)) base.add(key, settings.get(key));
			}
		}
		DrtConfig result = JSON.fromJson(base, DrtConfig.class);
		if (!combine) {
			for (var r : result.runCompletions) if (!r.debugImported) result.debugRetainedIds.add(r.completionId);
			for (var c : result.runHistory) if (!c.debugImported) result.debugRetainedIds.add(c.recordId);
			result.runCompletions.clear();
			result.runHistory.clear();
			result.pendingChestOffers.clear();
			result.floorRunCounts.clear();
			result.floorRunTimeMs.clear();
			result.legacyRunsCompleted = 0;
			result.nextChestLogNumber = 1;
		}
		merge(result, incoming);
		return result;
	}

	private static void checkShape(JsonElement input, JsonElement encoded) {
		require(encoded != null && !input.isJsonNull());
		if (input.isJsonObject()) {
			input.getAsJsonObject().entrySet().forEach(e -> checkShape(e.getValue(), encoded.getAsJsonObject().get(e.getKey())));
		} else if (input.isJsonArray()) {
			int i = 0;
			for (JsonElement item : input.getAsJsonArray()) checkShape(item, encoded.getAsJsonArray().get(i++));
		} else {
			require(input.equals(encoded));
			if (input.getAsJsonPrimitive().isString()) require(input.getAsString().length() <= 65536);
		}
	}

	private static void validate(DrtConfig c) {
		require(c.legacyRunsCompleted >= 0 && c.legacyRunsCompleted <= 100000000 && c.hudScale >= 0.5 && c.hudScale <= 2);
		require(c.selectedTheme.length() <= 128 && !c.selectedTheme.matches(".*[/\\\\:].*"));
		require(c.hudX >= 0 && c.hudY >= 0 && c.kuudraReputation >= 0 && c.kuudraReputation <= 100000);
		require(c.hudOverlayPreset == null || c.hudOverlayPreset.equals(OverlaySettings.normalizePreset(c.hudOverlayPreset, false)));
		require(c.selectedFloor == null || c.selectedFloor.matches("AUTO|UNKNOWN|[FM][1-7]|K[1-5]"));
		require(c.kuudraPetLevel >= 1 && c.kuudraPetLevel <= 100 && c.coolForgedLevel >= 1 && c.coolForgedLevel <= 5);
		require(c.crimsonEssenceBonusPercent >= 0 && c.crimsonEssenceBonusPercent <= 100);
		require(c.witherEssenceValuePer >= -1 && c.undeadEssenceValuePer >= -1);
		require(Set.of("DEFAULT", "GLOBAL", "DHUB").contains(c.hudVisibilityMode));
		require(Set.of("MAGE", "BARBARIAN").contains(c.kuudraFaction));
		require(Set.of("COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY").contains(c.kuudraPetRarity));
		require(Set.of("ORDER", "INSTANT").contains(c.bazaarPriceMode));
		c.floorRunCounts.forEach((k,v) -> require(DungeonFloor.valueOf(k) != null && v >= 0 && v <= 100000000));
		c.floorRunTimeMs.forEach((k,v) -> require(DungeonFloor.valueOf(k) != null && v >= 0 && v <= 100000000000000L));
		c.pendingChestOffers.forEach((id,offers) -> {
			require(!id.isBlank() && id.length() <= 256);
			validateOffers(offers);
		});
		for (var r : c.runCompletions) {
			validateRecord(r.playerUuid, r.floor, r.completedAtEpochMillis);
			require(r.runTimeMs >= 0 && r.runTimeMs <= 86400000 && r.score >= 0 && r.partyMembers.size() <= 32);
			for (var member : r.partyMembers) require(member.classLevel >= 0 && member.name.length() <= 64 &&
				(member.uuid.isEmpty() || member.uuid.matches("(?i)[a-f0-9]{32}")));
			validateOffers(r.chestOffers);
		}
		for (var r : c.runHistory) {
			validateRecord(r.playerUuid, r.floor, r.timestampEpochMillis);
			require(!r.chestTitle.isBlank() && r.chestNumber >= 0 && r.chestNumber < 100000000 && r.runNumber >= 0);
			validateCosts(r.toCostBreakdown());
			require(r.baseChestCostCoins >= 0 && r.dungeonChestKeyCostCoins >= 0 && r.kismetFeatherCostCoins >= 0
				&& r.wheelOfFateCostCoins >= 0 && r.kuudraKeyCostCoins >= 0);
			require(r.chestCostCoins >= 0 && r.chestCostCoins <= MAX_COINS && r.chestValueCoins >= 0 && r.chestValueCoins <= MAX_COINS);
			require(r.chestProfitCoins >= -MAX_COINS && r.chestProfitCoins <= MAX_COINS);
			validateLoot(r.lootEntries);
		}
	}

	private static void validateRecord(String owner, String floor, long timestamp) {
		DungeonFloor.valueOf(floor);
		require(owner == null || owner.matches("(?i)[a-f0-9]{32}"));
		require(timestamp > 0 && timestamp <= System.currentTimeMillis() + 86400000);
	}

	private static final long MAX_COINS = 50000000000000L;

	private static void validateCosts(ChestCostBreakdown costs) {
		for (long amount : new long[] {costs.baseChestCostCoins, costs.dungeonChestKeyCostCoins, costs.kismetFeatherCostCoins,
				costs.wheelOfFateCostCoins, costs.kuudraKeyCostCoins}) require(amount >= 0 && amount <= MAX_COINS);
	}

	private static void validateOffers(List<DungeonChestOffer> offers) {
		require(offers.size() <= 64);
		for (var o : offers) {
			require(!o.chestTitle.isBlank() && o.valueCoins >= 0 && o.valueCoins <= MAX_COINS);
			require(o.profitCoins >= -MAX_COINS && o.profitCoins <= MAX_COINS);
			validateCosts(o.costBreakdown);
			validateLoot(o.lootEntries);
		}
	}

	private static void validateLoot(List<DungeonLootEntry> loot) {
		require(loot.size() <= 256);
		for (var item : loot) require(item.quantity > 0 && item.quantity <= 1000000 &&
			(!item.itemId.isBlank() || !item.rawName.isBlank()));
	}

	// The excess over individually recorded runs is legacy history. Its overlap is unknown,
	// so keep the larger residual for each floor to make repeated combines idempotent.
	private static void subtractRecorded(DrtConfig c) {
		if (c.legacyRunsCompleted > 0) c.floorRunCounts.putIfAbsent("M5", c.legacyRunsCompleted);
		for (var r : c.runCompletions) {
			c.floorRunCounts.computeIfPresent(r.floor, (k,v) -> Math.max(0, v - 1));
			c.floorRunTimeMs.computeIfPresent(r.floor, (k,v) -> Math.max(0L, v - r.runTimeMs));
		}
	}

	private record Key(String owner, String id) {}
	private record Occurrence(String owner, String id, String floor, long timestamp) {}

	private static Occurrence occurrence(DungeonRunCompletionRecord run) {
		return new Occurrence(run.playerUuid, runKey(run).id(), run.floor, run.completedAtEpochMillis);
	}

	private static Occurrence occurrence(DungeonRunRecord chest) {
		return new Occurrence(chest.playerUuid, chestKey(chest).id(), chest.floor, chest.timestampEpochMillis);
	}
	private static Key runKey(DungeonRunCompletionRecord r) {
		if (!r.completionId.isBlank()) return new Key(r.playerUuid, r.completionId);
		String seed = r.floor + ":" + r.completedAtEpochMillis + ":" + r.runSessionId + ":" + r.completionFingerprint;
		return new Key(r.playerUuid, "legacy-" + java.util.UUID.nameUUIDFromBytes(seed.getBytes(StandardCharsets.UTF_8)));
	}
	private static Key chestKey(DungeonRunRecord c) {
		if (!c.recordId.isBlank()) return new Key(c.playerUuid, c.recordId);
		String fallback = !c.chestSessionId.isBlank() ? c.chestSessionId :
			c.timestampEpochMillis + ":" + c.floor + ":" + c.chestTitle + ":" + JSON.toJson(c.lootEntries);
		return new Key(c.playerUuid, "legacy-" + java.util.UUID.nameUUIDFromBytes(fallback.getBytes(StandardCharsets.UTF_8)));
	}

	private static void merge(DrtConfig out, DrtConfig in) {
		subtractRecorded(out);
		subtractRecorded(in);
		in.floorRunCounts.forEach((k,v) -> out.floorRunCounts.merge(k,v,Math::max));
		in.floorRunTimeMs.forEach((k,v) -> out.floorRunTimeMs.merge(k,v,Math::max));
		out.legacyRunsCompleted = Math.max(out.legacyRunsCompleted, in.legacyRunsCompleted);
		in.pendingChestOffers.forEach(out.pendingChestOffers::putIfAbsent);

		// Match occurrences one for one. A session or fingerprint can be reused by legacy records.
		Map<Occurrence, ArrayDeque<DungeonRunCompletionRecord>> runs = new HashMap<>();
		Map<Key, Integer> incomingSessions = new HashMap<>();
		for (var r : in.runCompletions) {
			if (!r.runSessionId.isBlank()) incomingSessions.merge(new Key(r.playerUuid, r.runSessionId), 1, Integer::sum);
		}
		Map<Key, String> aliases = new HashMap<>();
		for (var r : out.runCompletions) runs.computeIfAbsent(occurrence(r), key -> new ArrayDeque<>()).add(r);
		for (var r : in.runCompletions) {
			var session = new Key(r.playerUuid, r.runSessionId);
			var matches = runs.get(occurrence(r));
			var existing = matches == null ? null : matches.poll();
			if (existing != null) {
				if (incomingSessions.getOrDefault(session, 0) == 1 && !existing.runSessionId.isBlank()) {
					aliases.put(session, existing.runSessionId);
				}
				if (existing.debugImported) enrichCompletion(existing, r);
				continue;
			}
			if (r.completionId.isBlank()) r.completionId = runKey(r).id();
			r.debugImported = true;
			out.runCompletions.add(r);
		}
		Map<Occurrence, ArrayDeque<DungeonRunRecord>> chests = new HashMap<>();
		for (var c : out.runHistory) chests.computeIfAbsent(occurrence(c), key -> new ArrayDeque<>()).add(c);
		for (var c : in.runHistory) {
			var matches = chests.get(occurrence(c));
			var existing = matches == null ? null : matches.poll();
			c.linkedRunId = aliases.getOrDefault(new Key(c.playerUuid, c.linkedRunId), c.linkedRunId);
			c.runSessionId = aliases.getOrDefault(new Key(c.playerUuid, c.runSessionId), c.runSessionId);
			if (existing != null) {
				if (existing.debugImported) enrichChest(existing, c);
				continue;
			}
			if (c.recordId.isBlank()) c.recordId = chestKey(c).id();
			c.debugImported = true;
			out.runHistory.add(c);
		}
		for (var r : out.runCompletions) {
			out.floorRunCounts.merge(r.floor, 1, Math::addExact);
			out.floorRunTimeMs.merge(r.floor, r.runTimeMs, Math::addExact);
		}
		out.runCompletions.sort(java.util.Comparator.comparingLong(r -> r.completedAtEpochMillis));
		out.runHistory.sort(java.util.Comparator.comparingLong(c -> c.timestampEpochMillis));
	}

	private static void enrichCompletion(DungeonRunCompletionRecord existing, DungeonRunCompletionRecord incoming) {
		if (existing.partyMembers.isEmpty()) existing.partyMembers.addAll(incoming.partyMembers);
		if (existing.chestOffers.isEmpty()) existing.chestOffers.addAll(incoming.chestOffers);
		if (existing.mode.equals("UNKNOWN")) existing.mode = incoming.mode;
		if (existing.grade.equals("?")) existing.grade = incoming.grade;
		if (!existing.hasRecordedScore() && incoming.hasRecordedScore()) {
			existing.score = incoming.score;
			existing.scoreRecorded = incoming.scoreRecorded;
		}
		if (existing.runTimeMs <= 0 || (existing.runTimeSource == null && incoming.runTimeSource != null)) {
			existing.runTimeMs = incoming.runTimeMs;
			existing.runTimeSource = incoming.runTimeSource;
			existing.runTimeEvidence = incoming.runTimeEvidence;
		}
	}

	private static void enrichChest(DungeonRunRecord existing, DungeonRunRecord incoming) {
		if (existing.grade.equals("?")) existing.grade = incoming.grade;
		if (existing.linkedRunId.isBlank() && !incoming.linkedRunId.isBlank()) {
			existing.linkedRunId = incoming.linkedRunId;
			existing.runSessionId = incoming.runSessionId;
			existing.runLinkSource = incoming.runLinkSource;
		}
		if (existing.chestCostKnown == null) existing.chestCostKnown = incoming.chestCostKnown;
		if (existing.financialsKnown == null) existing.financialsKnown = incoming.financialsKnown;
		existing.usedDungeonChestKey |= incoming.usedDungeonChestKey;
		existing.usedKismetFeather |= incoming.usedKismetFeather;
		existing.usedWheelOfFate |= incoming.usedWheelOfFate;
		existing.usedKuudraKey |= incoming.usedKuudraKey;
		existing.kismetRerolledChestOpened |= incoming.kismetRerolledChestOpened;
		if (existing.lootEntries.isEmpty()) existing.lootEntries.addAll(incoming.lootEntries);
		for (var entry : existing.lootEntries) {
			if (entry.itemId.isBlank() || !(entry.rawName.isBlank() || entry.rawName.equalsIgnoreCase(entry.itemId))) continue;
			for (var candidate : incoming.lootEntries) {
				if (entry.itemId.equals(candidate.itemId) && !candidate.rawName.isBlank()
					&& !candidate.rawName.equalsIgnoreCase(candidate.itemId)) {
					entry.rawName = candidate.rawName;
					break;
				}
			}
		}
	}

	static void persist(Path path, DrtConfig next) throws IOException {
		AtomicJsonFileStore.writeWithoutBackup(path, JSON, next);
	}

	private static void require(boolean condition) {
		if (!condition) throw new IllegalArgumentException("Invalid debug export");
	}
}
