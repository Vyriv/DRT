package dev.vy.drt.history;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.Gson;
import dev.vy.drt.config.ChestCostBreakdown;
import dev.vy.drt.config.DungeonChestOffer;
import dev.vy.drt.config.DungeonFloor;
import dev.vy.drt.config.DungeonLootEntry;
import dev.vy.drt.config.DungeonRunCompletionRecord;
import dev.vy.drt.config.DungeonRunRecord;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class FloorRunNumberingTest {
	@Test
	void everySupportedFloorStartsAtOneAndAdvancesIndependently() {
		List<DungeonRunCompletionRecord> history = new ArrayList<>();
		for (DungeonFloor floor : DungeonFloor.values()) {
			if (floor == DungeonFloor.UNKNOWN) continue;
			history.add(run(floor.name() + "-2", floor.name(), 200L));
			history.add(run(floor.name() + "-1", floor.name(), 100L));
		}

		FloorRunNumbering numbers = FloorRunNumbering.build(history, List.of());

		assertEquals(history.size(), numbers.totalRuns());
		for (DungeonRunCompletionRecord run : history) {
			int expected = run.completedAtEpochMillis == 100L ? 1 : 2;
			assertEquals(run.floor + " #" + expected, numbers.forCompletion(run).label());
			assertEquals(2, numbers.countsByFloor().get(run.floor));
		}
	}

	@Test
	void historicalLootAndCompletionsShareNumbersAcrossViewsAndFilters() {
		DungeonRunCompletionRecord older = run("older-f7", "F7", 10L);
		DungeonRunCompletionRecord withChests = run("purchased-f7", "F7", 30L);
		DungeonRunCompletionRecord offersOnly = run("offers-m7", "M7", 25L);
		offersOnly.chestOffers.add(new DungeonChestOffer("Wood Chest", new ChestCostBreakdown(0L), 2L,
			List.of(new DungeonLootEntry("Undead Essence", "ESSENCE_UNDEAD", 1))));
		DungeonRunRecord legacy = chest("legacy", "F7", 20L, "Wood Chest", 75);
		DungeonRunRecord live = chest("live", "F7", 30L, "Bedrock Chest", 81);
		live.runSessionId = withChests.runSessionId;
		DungeonRunRecord croesus = chest("croesus", "F7", 60L, "Obsidian Chest", 90);
		croesus.linkedRunId = withChests.runSessionId;
		croesus.runLinkSource = DungeonRunRecord.LINK_CROESUS_UNIQUE;
		List<DungeonRunCompletionRecord> completions = List.of(withChests, offersOnly, older);
		List<DungeonRunRecord> chests = List.of(croesus, live, legacy);

		FloorRunNumbering numbers = FloorRunNumbering.build(completions, chests);
		List<LootHistoryProjection.RunEntry> rows = LootHistoryProjection.projectRuns(chests, completions);

		assertEquals(Map.of("F7", 3, "M7", 1), numbers.countsByFloor());
		assertEquals(List.of("F7 #3", "F7 #3", "M7 #1", "F7 #2"),
			rows.stream().map(numbers::forLootEntry).map(FloorRunNumbering.Number::label).toList());
		for (RunsDashboardData.Sort sort : RunsDashboardData.Sort.values()) {
			RunsDashboardData.Snapshot filtered = RunsDashboardData.build(completions, chests, "F7", "Obsidian", sort);
			assertEquals(List.of("F7 #3"), filtered.entries().stream().map(entry -> entry.number().label()).toList());
			assertEquals(List.of(croesus, live), filtered.entries().getFirst().purchases());
		}
	}

	@Test
	void sharedLegacySessionIdsAcrossAccountsDoNotGroupTheirPurchases() {
		var first = run("same-id", "F5", 10L);
		var second = run("same-id", "F5", 20L);
		first.debugImported = second.debugImported = true;
		first.playerUuid = "a".repeat(32);
		second.playerUuid = "b".repeat(32);
		var firstChest = chest("same-chest-id", "F5", 40L, "Wood Chest", 90);
		var secondChest = chest("same-chest-id", "F5", 30L, "Bedrock Chest", 80);
		firstChest.debugImported = secondChest.debugImported = true;
		firstChest.playerUuid = first.playerUuid;
		secondChest.playerUuid = second.playerUuid;
		firstChest.linkedRunId = secondChest.linkedRunId = first.runSessionId;
		firstChest.runLinkSource = secondChest.runLinkSource = DungeonRunRecord.LINK_RECOVERED;
		var runs = List.of(first, second);
		var purchases = List.of(firstChest, secondChest);
		var numbering = FloorRunNumbering.build(runs, purchases);
		var loot = LootHistoryProjection.projectRuns(purchases, runs);
		assertEquals(List.of("F5 #2", "F5 #1"), loot.stream().map(numbering::forLootEntry)
			.map(FloorRunNumbering.Number::label).toList());
		assertEquals(List.of(secondChest, firstChest), loot.stream().map(LootHistoryProjection.RunEntry::representative).toList());
		var dashboard = RunsDashboardData.build(runs, purchases, "F5", "", RunsDashboardData.Sort.OLDEST);
		assertEquals(List.of(List.of(firstChest), List.of(secondChest)), dashboard.entries().stream()
			.map(RunsDashboardData.Entry::purchases).toList());
	}

	@Test
	void renumberingIsRepeatableAndNewRunsContinueTheirFloorsWithoutEditingHistory() {
		DungeonRunCompletionRecord first = run("f7-a", "F7", 20L);
		DungeonRunCompletionRecord sameTimestamp = run("f7-b", "F7", 20L);
		DungeonRunCompletionRecord master = run("m7-a", "M7", 10L);
		DungeonRunRecord legacy = chest("legacy", "F7", 5L, "Wood Chest", 75);
		List<DungeonRunCompletionRecord> completions = List.of(sameTimestamp, master, first);
		List<DungeonRunRecord> chests = List.of(legacy);
		Gson gson = new Gson();
		String saved = gson.toJson(List.of(completions, chests));
		FloorRunNumbering initial = FloorRunNumbering.build(completions, chests);
		FloorRunNumbering repeated = FloorRunNumbering.build(completions.reversed(), chests);

		assertEquals(4, repeated.totalRuns());
		assertEquals(initial.countsByFloor(), repeated.countsByFloor());
		assertEquals(List.of("F7", "M7"), List.copyOf(repeated.countsByFloor().keySet()));
		for (DungeonRunCompletionRecord run : completions) {
			assertEquals(initial.forCompletion(run), repeated.forCompletion(run));
		}
		assertEquals("F7 #2", repeated.forCompletion(first).label());
		assertEquals("F7 #3", repeated.forCompletion(sameTimestamp).label());

		DungeonRunCompletionRecord nextF7 = run("f7-c", "F7", 40L);
		DungeonRunCompletionRecord nextM7 = run("m7-b", "M7", 30L);
		List<DungeonRunCompletionRecord> updated = new ArrayList<>(completions);
		updated.addAll(List.of(nextF7, nextM7));
		FloorRunNumbering afterNewRuns = FloorRunNumbering.build(updated, chests);
		assertEquals("F7 #4", afterNewRuns.forCompletion(nextF7).label());
		assertEquals("M7 #2", afterNewRuns.forCompletion(nextM7).label());
		for (DungeonRunCompletionRecord run : completions) {
			assertEquals(initial.forCompletion(run), afterNewRuns.forCompletion(run));
		}
		assertEquals(saved, gson.toJson(List.of(completions, chests)));
	}

	private static DungeonRunCompletionRecord run(String id, String floor, long timestamp) {
		DungeonRunCompletionRecord run = new DungeonRunCompletionRecord(timestamp, "DUNGEON", floor, "S+",
			120_000L, id, "run|" + id);
		run.completionId = id;
		return run;
	}

	private static DungeonRunRecord chest(String id, String floor, long timestamp, String title, int chestNumber) {
		DungeonRunRecord chest = new DungeonRunRecord(timestamp, 50, chestNumber, floor, "S+", title, 0L, 10L, 10L,
			List.of(new DungeonLootEntry("Test loot", "TEST_LOOT", 1)));
		chest.recordId = id;
		return chest;
	}
}
