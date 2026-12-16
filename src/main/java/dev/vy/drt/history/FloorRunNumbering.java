package dev.vy.drt.history;

import dev.vy.drt.config.DungeonRunCompletionRecord;
import dev.vy.drt.config.DungeonRunRecord;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Display numbers derived from a complete history snapshot. Stored identifiers remain untouched. */
public final class FloorRunNumbering {
	public record Number(String floor, int ordinal) {
		public String label() {
			return floor + " #" + ordinal;
		}
	}

	private record Run(DungeonRunCompletionRecord completion, DungeonRunRecord chest, String floor, long timestamp, String id) {
	}

	private final Map<DungeonRunCompletionRecord, Number> completions = new IdentityHashMap<>();
	private final Map<DungeonRunRecord, Number> chests = new IdentityHashMap<>();
	private final Map<String, Integer> countsByFloor;
	private final int totalRuns;

	public static FloorRunNumbering build(List<DungeonRunCompletionRecord> completions, List<DungeonRunRecord> history) {
		return build(completions, history, RunHistoryLinks.resolve(history, completions));
	}

	public static FloorRunNumbering build(List<DungeonRunCompletionRecord> completions, List<DungeonRunRecord> history,
		Map<DungeonRunRecord, RunHistoryLinks.Link> links) {
		return new FloorRunNumbering(completions == null ? List.of() : completions, history == null ? List.of() : history, links);
	}

	private FloorRunNumbering(List<DungeonRunCompletionRecord> completions, List<DungeonRunRecord> history,
		Map<DungeonRunRecord, RunHistoryLinks.Link> links) {
		List<Run> runs = new ArrayList<>();
		for (DungeonRunCompletionRecord completion : completions) {
			if (completion == null) continue;
			runs.add(new Run(completion, null, floor(completion.floor), completion.completedAtEpochMillis,
				LootHistoryProjection.completionKey(completion)));
		}
		for (DungeonRunRecord chest : history) {
			if (chest == null || linked(links.get(chest))) continue;
			// Standalone loot history has its own row and may predate completion tracking.
			runs.add(new Run(null, chest, floor(chest.floor), chest.timestampEpochMillis,
				"chest:" + (chest.recordId == null ? "" : chest.recordId)));
		}
		runs.sort(Comparator.comparingLong(Run::timestamp).thenComparing(Run::id));
		Map<String, Integer> counts = new LinkedHashMap<>();
		for (Run run : runs) {
			Number number = new Number(run.floor(), counts.merge(run.floor(), 1, Integer::sum));
			if (run.completion() != null) this.completions.put(run.completion(), number);
			else chests.put(run.chest(), number);
		}
		for (Map.Entry<DungeonRunRecord, RunHistoryLinks.Link> entry : links.entrySet()) {
			if (linked(entry.getValue())) chests.put(entry.getKey(), this.completions.get(entry.getValue().completion()));
		}
		Map<String, Integer> orderedCounts = new LinkedHashMap<>();
		for (String floor : RunsDashboardData.orderedFloors(counts.keySet())) {
			orderedCounts.put(floor, counts.get(floor));
		}
		countsByFloor = Collections.unmodifiableMap(orderedCounts);
		totalRuns = runs.size();
	}

	public Number forCompletion(DungeonRunCompletionRecord completion) {
		return completions.get(completion);
	}

	public Number forLootEntry(LootHistoryProjection.RunEntry entry) {
		return entry.realisedRecords().isEmpty() ? forCompletion(entry.completion()) : chests.get(entry.representative());
	}

	public int totalRuns() {
		return totalRuns;
	}

	public Map<String, Integer> countsByFloor() {
		return countsByFloor;
	}

	private static boolean linked(RunHistoryLinks.Link link) {
		return link != null && link.linked();
	}

	private static String floor(String value) {
		return value == null || value.isBlank() ? "UNKNOWN" : value.trim().toUpperCase(Locale.ROOT);
	}
}
