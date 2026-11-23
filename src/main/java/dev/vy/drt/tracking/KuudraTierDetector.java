package dev.vy.drt.tracking;

import dev.vy.drt.config.DungeonFloor;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses Kuudra difficulty from Hypixel chat, scoreboard and tab lines.
 * Bare build-phase Fresh Tools progress ({@code T1}/{@code T2}/{@code T3!}) is not a difficulty tier.
 */
public final class KuudraTierDetector {
	private static final Pattern SHORT_TIER = Pattern.compile(
		"(?:^|[^A-Z0-9])(?:K|T)\\s*([1-5])(?:$|[^A-Z0-9])",
		Pattern.CASE_INSENSITIVE
	);
	private static final Pattern TIER_WORD = Pattern.compile(
		"\\bTIER\\s*(?:-|:)?\\s*(I{1,3}|IV|V|[1-5])\\b",
		Pattern.CASE_INSENSITIVE
	);
	private static final Pattern PAREN_TIER = Pattern.compile(
		"\\(\\s*[KT]\\s*([1-5])\\s*\\)",
		Pattern.CASE_INSENSITIVE
	);
	/** Longest / most specific names first so Infernal cannot lose to a weaker token. */
	private static final List<Map.Entry<String, DungeonFloor>> TIER_NAMES = List.of(
		Map.entry("INFERNAL", DungeonFloor.K5),
		Map.entry("BURNING", DungeonFloor.K3),
		Map.entry("FIERY", DungeonFloor.K4),
		Map.entry("BASIC", DungeonFloor.K1),
		Map.entry("HOT", DungeonFloor.K2)
	);

	private KuudraTierDetector() {
	}

	public static DungeonFloor detectFromLines(List<String> lines) {
		if (lines == null || lines.isEmpty()) return DungeonFloor.UNKNOWN;
		boolean kuudraContext = lines.stream().anyMatch(line ->
			line != null && (line.contains("KUUDRA") || line.contains("HOLLOW")));
		DungeonFloor best = DungeonFloor.UNKNOWN;
		int bestScore = -1;
		for (String line : lines) {
			DungeonFloor tier = detectFromLine(line, kuudraContext);
			if (!tier.isKuudra()) continue;
			int score = confidence(line, tier);
			if (score > bestScore || (score == bestScore && tierNumber(tier) > tierNumber(best))) {
				best = tier;
				bestScore = score;
			}
		}
		return best;
	}

	public static DungeonFloor detectFromLine(String line, boolean kuudraContext) {
		if (line == null || line.isBlank()) return DungeonFloor.UNKNOWN;
		String normalized = normalize(line);
		if (normalized.isBlank()) return DungeonFloor.UNKNOWN;
		// "Burning Kuudra Core" drops from every tier; its prefix is not the run's tier.
		if (normalized.contains("KUUDRA CORE")) return DungeonFloor.UNKNOWN;

		boolean hasKuudra = normalized.contains("KUUDRA");
		boolean hasHollow = normalized.contains("HOLLOW");
		boolean strongContext = hasKuudra || hasHollow || normalized.contains("TIER");

		// Named tiers first - "Infernal Tier!" must beat any later short-pattern noise.
		boolean tierNameContext = strongContext
			|| normalized.startsWith("TIER:")
			|| normalized.startsWith("TIER ")
			|| (kuudraContext && isLikelyStandaloneTierLine(normalized));
		if (tierNameContext) {
			DungeonFloor namedTier = namedTierFromLine(normalized);
			if (namedTier != DungeonFloor.UNKNOWN) return namedTier;
		}

		Matcher parenMatcher = PAREN_TIER.matcher(normalized);
		if ((strongContext || kuudraContext) && parenMatcher.find()) {
			return fromNumber(parsePositiveInt(parenMatcher.group(1), -1));
		}

		Matcher wordMatcher = TIER_WORD.matcher(normalized);
		if ((strongContext || normalized.startsWith("TIER") || kuudraContext) && wordMatcher.find()) {
			return fromNumber(parseTierNumber(wordMatcher.group(1)));
		}

		// Bare T5/K5 only with line-local Kuudra/Hollow/Tier text.
		// Ambient Hollow context alone used to accept Fresh Tools build progress ("T2", "T3!")
		// and upgrade a Basic (K1) run to Hot (K2) mid-fight.
		Matcher shortMatcher = SHORT_TIER.matcher(normalized);
		if ((hasKuudra || hasHollow) && shortMatcher.find()) {
			return fromNumber(parsePositiveInt(shortMatcher.group(1), -1));
		}
		return DungeonFloor.UNKNOWN;
	}

	static int confidence(String line, DungeonFloor tier) {
		if (tier == null || !tier.isKuudra()) return -1;
		String normalized = normalize(line);
		int score = 10;
		if (normalized.contains("KUUDRA") || normalized.contains("HOLLOW")) score += 40;
		if (normalized.contains("TIER")) score += 20;
		if (namedTierFromLine(normalized) == tier) score += 30;
		if (PAREN_TIER.matcher(normalized).find()) score += 25;
		score += tierNumber(tier);
		return score;
	}

	public static boolean isLikelyStandaloneTierLine(String line) {
		if (line == null || line.isBlank()) return false;
		String normalized = normalize(line);
		String compact = normalized.replaceAll("[^A-Z0-9()]+", "");
		if (compact.length() <= 8) return true;
		return PAREN_TIER.matcher(normalized).find()
			|| TIER_WORD.matcher(normalized).find()
			|| namedTierFromLine(normalized) != DungeonFloor.UNKNOWN;
	}

	public static DungeonFloor namedTierFromLine(String line) {
		if (line == null || line.isBlank()) return DungeonFloor.UNKNOWN;
		String padded = " " + normalize(line).replaceAll("[^A-Z0-9]+", " ").trim() + " ";
		for (Map.Entry<String, DungeonFloor> entry : TIER_NAMES) {
			if (padded.contains(" " + entry.getKey() + " ")) return entry.getValue();
		}
		return DungeonFloor.UNKNOWN;
	}

	private static String normalize(String value) {
		return value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
	}

	private static int tierNumber(DungeonFloor tier) {
		if (tier == null) return -1;
		return switch (tier) {
			case K1 -> 1;
			case K2 -> 2;
			case K3 -> 3;
			case K4 -> 4;
			case K5 -> 5;
			default -> -1;
		};
	}

	private static DungeonFloor fromNumber(int number) {
		return switch (number) {
			case 1 -> DungeonFloor.K1;
			case 2 -> DungeonFloor.K2;
			case 3 -> DungeonFloor.K3;
			case 4 -> DungeonFloor.K4;
			case 5 -> DungeonFloor.K5;
			default -> DungeonFloor.UNKNOWN;
		};
	}

	private static int parseTierNumber(String value) {
		if (value == null || value.isBlank()) return -1;
		String normalized = value.trim().toUpperCase(Locale.ROOT);
		return switch (normalized) {
			case "I" -> 1;
			case "II" -> 2;
			case "III" -> 3;
			case "IV" -> 4;
			case "V" -> 5;
			default -> parsePositiveInt(normalized, -1);
		};
	}

	private static int parsePositiveInt(String value, int fallback) {
		if (value == null || value.isBlank()) return fallback;
		try {
			int parsed = Integer.parseInt(value.trim());
			return parsed > 0 ? parsed : fallback;
		} catch (NumberFormatException ignored) {
			return fallback;
		}
	}
}
