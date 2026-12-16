package dev.vy.drt.config;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import dev.vy.drt.history.FloorRunNumbering;
import dev.vy.drt.history.LootHistoryProjection;
import dev.vy.drt.history.RunHistoryLinks;
import dev.vy.drt.history.RunsDashboardData;
import dev.vy.drt.sync.StatsUploadPlanner;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DebugHistoryTest {
	private static final String OWNER = "a".repeat(32);
	private static final Gson JSON = new Gson();

	private static DrtConfig sample(String id) {
		var c = new DrtConfig();
		var run = new DungeonRunCompletionRecord(1700000000000L, "MASTER", "M5", "S+", 60000, "session" + id, "fp" + id);
		run.completionId = id;
		run.playerUuid = OWNER;
		run.partyMembers.add(new DungeonPartyMember("Player", OWNER, "Mage", 31));
		var loot = List.of(new DungeonLootEntry("Test", "TEST", 2));
		run.chestOffers.add(new DungeonChestOffer("Wood", new ChestCostBreakdown(50), 150, loot));
		c.runCompletions.add(run);
		var chest = new DungeonRunRecord(1700000000100L, 1, "M5", "S+", "Wood", 50, 150, 100, loot);
		chest.recordId = "chest" + id;
		chest.playerUuid = OWNER;
		chest.linkedRunId = run.runSessionId;
		chest.runLinkSource = DungeonRunRecord.LINK_LIVE;
		c.runHistory.add(chest);
		c.pendingChestOffers.put("pending", run.chestOffers);
		c.hudX = 123;
		c.statsSyncSinceEpochMillis = 5678;
		c.floorRunCounts.put("M5", 4);
		c.floorRunTimeMs.put("M5", 80000L);
		return c;
	}

	@Test
	void overrideRoundTripPreservesProvenanceEvenAfterDiskReloadAndLegacyClaim() {
		var old = sample("old");
		old.hudX = 42;
		old.statsSyncEnabled = false;
		old.statsSyncSinceEpochMillis = 1234;
		var exported = DebugHistory.export(sample("new"));
		assertFalse(exported.contains("statsSync"));
		assertFalse(exported.contains("debugRetained"));
		var imported = DebugHistory.prepare(old, exported, false);
		var restored = JSON.fromJson(JSON.toJson(imported), DrtConfig.class);
		assertEquals(123, restored.hudX);
		assertFalse(restored.statsSyncEnabled);
		assertEquals(1234, restored.statsSyncSinceEpochMillis);
		assertEquals(42, old.hudX);
		assertTrue(restored.debugRetainedIds.containsAll(List.of("old", "chestold")));
		var run = restored.runCompletions.getFirst();
		assertEquals("new", run.completionId);
		assertEquals("Player", run.partyMembers.getFirst().name);
		assertEquals(150, run.chestOffers.getFirst().valueCoins);
		assertEquals(1, restored.pendingChestOffers.size());
		assertEquals(OWNER, run.playerUuid);
		assertEquals(2, restored.runHistory.getFirst().lootEntries.getFirst().quantity);
		for (String uuid : List.of(OWNER, "b".repeat(32))) {
			for (boolean legacy : List.of(true, false)) {
				var scope = new StatsUploadPlanner.Scope(uuid, 1, legacy, legacy);
				assertTrue(StatsUploadPlanner.eligible(scope, restored.runCompletions, restored.runHistory).isEmpty());
			}
		}
		run.playerUuid = null;
		restored.runHistory.getFirst().playerUuid = null;
		assertTrue(StatsUploadPlanner.eligible(new StatsUploadPlanner.Scope(OWNER, Long.MAX_VALUE, true, true),
			restored.runCompletions, restored.runHistory).isEmpty());
		run.manual = ManualRecord.CREATED;
		assertTrue(StatsUploadPlanner.retractions(restored.runCompletions, restored.runHistory, Map.of("new", "rev")).isEmpty());
	}

	@Test
	void combineDifferentInstallationsRetainsSettingsAndDoesNotDoubleCountLegacyTotals() {
		var old = sample("first");
		old.hudX = 42;
		String data = DebugHistory.export(sample("second"));
		var result = DebugHistory.prepare(DebugHistory.prepare(old, data, true), data, true);
		assertEquals(2, result.runHistory.size());
		assertEquals(2, result.runCompletions.size());
		assertEquals(42, result.hudX);
		assertEquals(5, result.floorRunCounts.get("M5"));
		assertEquals(140000L, result.floorRunTimeMs.get("M5"));
		assertEquals(2, StatsUploadPlanner.eligible(new StatsUploadPlanner.Scope(OWNER, 1, true, true),
			result.runCompletions, result.runHistory).size());
	}

	@Test
	void legacyImportsRemainUnownedAndRepeatableAfterPersistence() {
		var legacy = sample("legacy");
		var run = legacy.runCompletions.getFirst();
		run.playerUuid = null;
		run.completionId = "";
		run.runSessionId = "";
		run.completionFingerprint = "";
		var chest = legacy.runHistory.getFirst();
		chest.playerUuid = null;
		chest.recordId = "";
		legacy.legacyRunsCompleted = 8;
		legacy.floorRunCounts.clear();
		String payload = DebugHistory.export(legacy);
		var first = DebugHistory.prepare(new DrtConfig(), payload, false);
		var second = DebugHistory.prepare(JSON.fromJson(JSON.toJson(first), DrtConfig.class), payload, true);
		assertEquals(1, second.runHistory.size());
		assertEquals(1, second.runCompletions.size());
		assertNull(second.runHistory.getFirst().playerUuid);
		assertNull(second.runCompletions.getFirst().playerUuid);
		assertEquals(8, second.floorRunCounts.get("M5"));
	}

	@Test
	void identicalIdentifiersOwnedByDifferentAccountsStaySeparate() {
		var other = sample("same");
		other.runHistory.getFirst().playerUuid = "b".repeat(32);
		other.runCompletions.getFirst().playerUuid = "b".repeat(32);
		var combined = DebugHistory.prepare(sample("same"), DebugHistory.export(other), true);
		assertEquals(2, combined.runHistory.size());
		assertEquals(2, combined.runCompletions.size());
		assertEquals(0, StatsUploadPlanner.eligible(new StatsUploadPlanner.Scope("b".repeat(32), 1, true, true),
			combined.runCompletions, combined.runHistory).size());
	}

	@Test
	void uploadOnlySnapshotHasNoSettingsAndKeepsStableLinks() {
		var old = sample("old");
		String payload = """
			{"version":1,"source":"uploads","runCompletions":[{"playerUuid":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","completionId":"id","runSessionId":"upload-id",
			"floor":"F7","completedAtEpochMillis":1700000000000,"runTimeMs":40000}],
			"runHistory":[{"playerUuid":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","recordId":"abc","floor":"F7","grade":"?","timestampEpochMillis":1700000000100,
			"chestTitle":"Wood","linkedRunId":"upload-id","runLinkSource":"RECOVERED_PERSISTED","lootEntries":[]}]}
			""";
		var result = DebugHistory.prepare(old, payload, false);
		assertEquals(123, result.hudX);
		assertEquals(Map.of("F7", 40000L), result.floorRunTimeMs);
		assertEquals("upload-id", result.runHistory.getFirst().linkedRunId);
		assertTrue(result.runCompletions.getFirst().partyMembers.isEmpty());
		var full = sample("id");
		full.runCompletions.getFirst().floor = "F7";
		var merged = DebugHistory.prepare(result, DebugHistory.export(full), true);
		assertEquals(1, merged.runCompletions.size());
		assertEquals(1, merged.runCompletions.getFirst().partyMembers.size());
		assertEquals(1, merged.runCompletions.getFirst().chestOffers.size());
	}

	@Test
	void rejectsMalformedOversizeAndUnexpectedSettingsBeforeMutation() {
		var old = sample("old");
		var data = JsonParser.parseString(DebugHistory.export(old)).getAsJsonObject();
		data.getAsJsonObject("settings").addProperty("statsSyncEnabled", true);
		for (String input : List.of(data.toString(), "{", "{}", " ".repeat(DebugHistory.MAX_BYTES + 1),
			DebugHistory.export(old).replace("\"quantity\":2", "\"quantity\":-1"))) {
			assertThrows(RuntimeException.class, () -> DebugHistory.prepare(old, input, false));
		}
		assertEquals("old", old.runCompletions.getFirst().completionId);
	}

	@Test
	void importsReplaceAtomicallyWithoutCreatingOrUpdatingBackups(@TempDir Path dir) throws IOException {
		var before = sample("before");
		Path file = dir.resolve("drt.json");
		Files.writeString(file, JSON.toJson(before));
		Path occupied = Files.writeString(dir.resolve("occupied"), "not a directory");
		for (boolean combine : List.of(false, true)) {
			var after = DebugHistory.prepare(before, DebugHistory.export(sample("after")), combine);
			assertThrows(IOException.class, () -> DebugHistory.persist(occupied.resolve("drt.json"), after));
			assertEquals(JSON.toJson(before), Files.readString(file));
			DebugHistory.persist(file, after);
			assertEquals(combine ? 2 : 1, JSON.fromJson(Files.readString(file), DrtConfig.class).runHistory.size());
			assertFalse(Files.exists(AtomicJsonFileStore.backupPath(file)));
			assertFalse(Files.exists(dir.resolve("backups")));
			Files.writeString(file, JSON.toJson(before));
		}
		Path existing = AtomicJsonFileStore.backupPath(file);
		Files.writeString(existing, "existing backup");
		DebugHistory.persist(file, DebugHistory.prepare(before, DebugHistory.export(sample("after")), false));
		assertEquals("existing backup", Files.readString(existing));
	}

	@Test
	void adminHistoryNumbersOccurrencesAndKeepsSiblingChestsTogetherInBothModes() {
		String payload = """
			{"version":1,"source":"uploads","runCompletions":[
			{"playerUuid":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","completionId":"new-f5","runSessionId":"upload-new-f5","floor":"F5","completedAtEpochMillis":1700000000300},
			{"playerUuid":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","completionId":"old-f5","runSessionId":"upload-old-f5","floor":"F5","completedAtEpochMillis":1700000000100},
			{"playerUuid":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","completionId":"kuudra","runSessionId":"upload-kuudra","mode":"KUUDRA","floor":"K3","completedAtEpochMillis":1700000000200}
			],"runHistory":[
			{"playerUuid":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","recordId":"c1","floor":"F5","grade":"S+","timestampEpochMillis":1700000000700,
			"chestTitle":"Wood","linkedRunId":"upload-old-f5","runLinkSource":"RECOVERED_PERSISTED","lootEntries":[{"itemId":"ESSENCE_UNDEAD","rawName":"ESSENCE_UNDEAD","quantity":20}]},
			{"playerUuid":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","recordId":"c2","floor":"F5","grade":"S+","timestampEpochMillis":1700000000350,
			"chestTitle":"Wood","linkedRunId":"upload-new-f5","runLinkSource":"RECOVERED_PERSISTED","lootEntries":[]},
			{"playerUuid":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","recordId":"c3","floor":"F5","grade":"S+","timestampEpochMillis":1700000000360,
			"chestTitle":"Bedrock","linkedRunId":"upload-new-f5","runLinkSource":"RECOVERED_PERSISTED","lootEntries":[]}
			]}
			""";
		for (boolean combine : List.of(false, true)) {
			var imported = DebugHistory.prepare(sample("existing"), payload, combine);
			var loaded = JSON.fromJson(JSON.toJson(imported), DrtConfig.class);
			var numbers = FloorRunNumbering.build(loaded.runCompletions, loaded.runHistory);
			var loot = LootHistoryProjection.projectRuns(loaded.runHistory, loaded.runCompletions);
			assertEquals(List.of("F5 #2", "F5 #2", "F5 #1"), loot.stream()
				.filter(row -> row.representative().floor.equals("F5")).map(numbers::forLootEntry)
				.map(FloorRunNumbering.Number::label).toList());
			var dashboard = RunsDashboardData.build(loaded.runCompletions, loaded.runHistory, "F5", "",
				RunsDashboardData.Sort.NEWEST);
			assertEquals(List.of(2, 1), dashboard.entries().stream().map(row -> row.purchases().size()).toList());
			assertEquals(2, loaded.floorRunCounts.get("F5"));
			assertEquals(1, loaded.floorRunCounts.get("K3"));
			assertTrue(StatsUploadPlanner.eligible(new StatsUploadPlanner.Scope(OWNER, 1, true, true),
				loaded.runCompletions, loaded.runHistory).stream().noneMatch(upload -> upload.id().contains("f5")));
		}
	}

	@Test
	void conflictingAndMissingLegacyIdentifiersSurviveUpgradeAndRepeatedImports(@TempDir Path dir) throws IOException {
		var original = sample("first");
		var first = original.runCompletions.getFirst();
		var second = first.copy();
		second.completedAtEpochMillis += 1000L;
		var noId = new DungeonRunCompletionRecord(first.completedAtEpochMillis, "DUNGEON", "F7", "S+", 0, "", "");
		original.runCompletions.addAll(List.of(second, noId, noId.copy()));
		var chest = original.runHistory.getFirst();
		var extra = chest.copy();
		extra.timestampEpochMillis += 1000L;
		original.runHistory.add(extra);
		Files.writeString(dir.resolve("drt.json"), JSON.toJson(original));
		assertTrue(DrtConfigPaths.migrateLegacyConfig(dir));
		var upgrade = JSON.fromJson(Files.readString(DrtConfigPaths.configFile(dir)), DrtConfig.class);
		RunCompletionHistory.normalize(upgrade);
		assertEquals(4, upgrade.runCompletions.size());
		assertEquals(Map.of("F7", 2, "M5", 4), FloorRunNumbering.build(upgrade.runCompletions, upgrade.runHistory).countsByFloor());
		String exported = DebugHistory.export(original);
		var imported = DebugHistory.prepare(new DrtConfig(), exported, false);
		var combined = DebugHistory.prepare(imported, exported, true);
		assertEquals(4, combined.runCompletions.size());
		assertEquals(2, combined.runHistory.size());
		assertEquals("first", combined.runCompletions.getFirst().completionId);
		assertTrue(RunHistoryLinks.resolve(combined.runHistory, combined.runCompletions).values().stream()
			.noneMatch(RunHistoryLinks.Link::linked));
	}

	@Test
	void fullPlayerSnapshotRoundTripsKuudraFinancialsAndMetadata() {
		var original = sample("kuudra");
		var run = original.runCompletions.getFirst();
		run.floor = "K5";
		run.mode = "KUUDRA";
		var chest = original.runHistory.getFirst();
		chest.floor = "K5";
		chest.chestTitle = "Paid Chest";
		chest.kuudraKeyCostCoins = 5L;
		chest.usedKuudraKey = true;
		chest.chestCostCoins = 55L;
		chest.chestProfitCoins = 95L;
		chest.lootEntries.getFirst().rawName = "Kuudra Teeth";
		chest.lootEntries.getFirst().itemId = "KUUDRA_TEETH";
		original.floorRunCounts.put("K5", 1);
		original.floorRunTimeMs.put("K5", run.runTimeMs);
		String exported = DebugHistory.export(original);
		for (boolean combine : List.of(false, true)) {
			var destination = new DrtConfig();
			destination.hudX = original.hudX;
			var restored = DebugHistory.prepare(destination, exported, combine);
			assertEquals(exported, DebugHistory.export(restored));
			assertTrue(RunHistoryLinks.resolve(restored.runHistory, restored.runCompletions).get(restored.runHistory.getFirst()).linked());
		}
	}
}
