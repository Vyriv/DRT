package dev.vy.drt.client.screen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import dev.vy.drt.config.DungeonRunCompletionRecord;
import dev.vy.drt.config.DungeonRunRecord;
import java.util.List;
import org.junit.jupiter.api.Test;

class OverviewDashboardDataTest {
	@Test
	void keepsRunsWithoutChestsAndOnlyAveragesProvenLinks() {
		DungeonRunCompletionRecord linkedRun = completion("run-1", 1_000_000L, "M7", 240_000L);
		DungeonRunCompletionRecord noChestRun = completion("run-2", 2_000_000L, "M7", 300_000L);

		DungeonRunRecord linkedChest = chest(1_000_000L, "M7", 5_000_000L);
		linkedChest.runLinkSource = DungeonRunRecord.LINK_LIVE;
		linkedChest.linkedRunId = "run-1";
		DungeonRunRecord unlinkedChest = chest(1_500_000L, "M7", 2_000_000L);
		unlinkedChest.runLinkSource = DungeonRunRecord.LINK_NONE;

		OverviewDashboardData.Snapshot snapshot = OverviewDashboardData.build(
			List.of(linkedRun, noChestRun),
			List.of(linkedChest, unlinkedChest),
			OverviewDashboardData.Metric.RUN_PROFIT,
			OverviewDashboardData.TimeRange.ALL,
			null,
			3_000_000L
		);

		assertEquals(2, snapshot.totalRuns());
		assertEquals(7_000_000L, snapshot.totalProfit());
		assertEquals(5_000_000L, snapshot.averageLinkedRunProfit());
		assertEquals(1, snapshot.linkedProfitRuns());
		assertEquals(270_000L, snapshot.averageRunTimeMs());
		assertEquals(240_000L, snapshot.bestRunTimeMs());
		assertEquals(300_000L, snapshot.worstRunTimeMs());
		assertEquals(1, snapshot.graphPoints().size());
		assertEquals("M7 #1", snapshot.graphPoints().getFirst().runLabel());
	}

	@Test
	void durationChartUsesHistoryNumbersOutsideItsDateAndTimingFilters() {
		long day = 86_400_000L;
		var old = completion("old", day, "F7", 240_000L);
		var untimed = completion("untimed", 8 * day, "F7", 0L);
		var recent = completion("recent", 9 * day, "F7", 240_000L);
		var master = completion("master", 9 * day + 1, "M7", 300_000L);
		var runs = List.of(recent, old, master, untimed);

		var allFloors = OverviewDashboardData.build(runs, List.of(), OverviewDashboardData.Metric.RUN_TIME,
			OverviewDashboardData.TimeRange.DAYS_7, null, 10 * day);
		var floorOnly = OverviewDashboardData.build(runs, List.of(), OverviewDashboardData.Metric.RUN_TIME,
			OverviewDashboardData.TimeRange.DAYS_7, "F7", 10 * day);

		assertEquals(List.of("F7 #3", "M7 #1"),
			allFloors.graphPoints().stream().map(OverviewDashboardData.Point::runLabel).toList());
		assertEquals("F7 #3", floorOnly.graphPoints().getFirst().runLabel());
		assertEquals("F7 #3", floorOnly.recentRuns().getFirst().number().label());
	}

	@Test
	void unknownTimingStaysUnknown() {
		DungeonRunCompletionRecord run = completion("run-1", 1_000_000L, "F7", 240_000L);
		run.runTimeSource = null;
		run.completionFingerprint = "legacy-with-no-proven-time";

		OverviewDashboardData.Snapshot snapshot = OverviewDashboardData.build(
			List.of(run), List.of(), OverviewDashboardData.Metric.RUN_TIME,
			OverviewDashboardData.TimeRange.ALL, null, 2_000_000L
		);

		assertEquals(1, snapshot.totalRuns());
		assertNull(snapshot.averageRunTimeMs());
		assertNull(snapshot.bestRunTimeMs());
		assertEquals(0, snapshot.graphPoints().size());
	}

	private static DungeonRunCompletionRecord completion(String session, long timestamp, String floor, long duration) {
		DungeonRunCompletionRecord record = new DungeonRunCompletionRecord(timestamp, "DUNGEON", floor, "S+", duration, session, "session|" + floor + "|S+|" + duration);
		record.runTimeSource = DungeonRunCompletionRecord.RUN_TIME_OFFICIAL;
		return record;
	}

	private static DungeonRunRecord chest(long timestamp, String floor, long profit) {
		return new DungeonRunRecord(timestamp, 1, floor, "S+", "Bedrock Chest", 0L, profit, profit, List.of());
	}
}
