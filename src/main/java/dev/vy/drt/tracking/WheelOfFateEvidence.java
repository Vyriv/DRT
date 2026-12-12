package dev.vy.drt.tracking;

import java.util.regex.Pattern;

public final class WheelOfFateEvidence {
	private static final Pattern CONFIRMED_USE = Pattern.compile(
		"^(?:YOU (?:USED|CONSUMED|APPLIED) (?:A |THE )?WHEEL OF FATE\\b"
			+ "|(?:A |THE )?WHEEL OF FATE (?:WAS |HAS BEEN )?(?:USED|CONSUMED|APPLIED)(?:[.!]|$)"
			+ "|(?:YOU )?RE-?ROLLED (?:THE |THIS |YOUR )?(?:LOOT|CHEST|REWARDS) WITH (?:A |THE )?WHEEL OF FATE\\b)"
	);

	private WheelOfFateEvidence() {}

	public static boolean confirmedUse(String normalized) {
		return normalized != null && CONFIRMED_USE.matcher(normalized).find();
	}
}
