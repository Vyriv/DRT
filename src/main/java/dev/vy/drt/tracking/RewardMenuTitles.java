package dev.vy.drt.tracking;

import java.util.List;
import java.util.regex.Pattern;

/** Normalized titles narrow the search. Only server slots can establish a reward menu. */
public final class RewardMenuTitles {
	private static final Pattern FLOOR = Pattern.compile(
		"(?:THE |MASTER (?:MODE )?(?:THE )?)?CATACOMBS - FLOOR (?:I{1,3}|IV|V|VI|VII|[1-7])");
	private static final Pattern BROWSER = Pattern.compile(
		"(?:\\([1-9]\\d*/[1-9]\\d*\\) )?(?:CROESUS|VESUVIUS)(?: MENU| CHEST| CHESTS| REWARDS)?");
	private static final Pattern KUUDRA_RUN = Pattern.compile(
		"KUUDRA - (?:BASIC|HOT|BURNING|FIERY|INFERNAL) TIER");
	private static final List<String> TIERS = List.of(
		"WOOD", "GOLD", "DIAMOND", "EMERALD", "OBSIDIAN", "BEDROCK", "FREE", "PAID");

	private RewardMenuTitles() {}

	public static boolean isCatacombsRewardMenu(String title) {
		return title != null && title.contains("CATACOMBS") && FLOOR.matcher(title).matches();
	}

	public static boolean isBrowser(String title) {
		return title != null && (title.contains("CROESUS") || title.contains("VESUVIUS"))
			&& BROWSER.matcher(title).matches();
	}

	public static boolean isRun(String title) {
		return isCatacombsRewardMenu(title) || (title != null && KUUDRA_RUN.matcher(title).matches());
	}

	public static String tier(String title) {
		if (title == null) return null;
		String shortName = title.endsWith(" CHEST") ? title.substring(0, title.length() - 6) : title;
		return TIERS.contains(shortName) ? shortName + " CHEST" : null;
	}
}
