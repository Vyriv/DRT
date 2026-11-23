package dev.vy.drt.tracking;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.vy.drt.config.DungeonFloor;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

class KuudraTierDetectorTest {
	private static String cleaned(String line) {
		return line.trim().toUpperCase(Locale.ROOT);
	}

	@Test
	void basicHollowEntryIsK1() {
		assertEquals(
			DungeonFloor.K1,
			KuudraTierDetector.detectFromLine(
				cleaned("[MVP+] Elikir137 entered Kuudra's Hollow, Basic Tier!"),
				true
			)
		);
	}

	@Test
	void freshToolsBuildProgressIsNotDifficulty() {
		// Hypixel action-bar / scoreboard progress during Build/Eaten (seen with EatenTimer as T1/T2/T3!).
		assertEquals(DungeonFloor.UNKNOWN, KuudraTierDetector.detectFromLine(cleaned("T1"), true));
		assertEquals(DungeonFloor.UNKNOWN, KuudraTierDetector.detectFromLine(cleaned("T2"), true));
		assertEquals(DungeonFloor.UNKNOWN, KuudraTierDetector.detectFromLine(cleaned("T3!"), true));
		assertEquals(DungeonFloor.UNKNOWN, KuudraTierDetector.detectFromLine(cleaned("+120     T3!"), true));
	}

	@Test
	void scoreboardWithHollowAndFreshToolsStaysOnEntryTier() {
		DungeonFloor detected = KuudraTierDetector.detectFromLines(List.of(
			cleaned("SKYBLOCK"),
			cleaned("Kuudra's Hollow"),
			cleaned("T2"),
			cleaned("T3!"),
			cleaned("02:14")
		));
		assertEquals(DungeonFloor.UNKNOWN, detected,
			"Bare Fresh Tools T# must not invent a Hot/Burning floor when Hollow has no (Tn)");
	}

	@Test
	void hollowAreaParenTierStillCounts() {
		assertEquals(
			DungeonFloor.K1,
			KuudraTierDetector.detectFromLine(cleaned("Area: Kuudra's Hollow (T1)"), true)
		);
		assertEquals(
			DungeonFloor.K5,
			KuudraTierDetector.detectFromLines(List.of(
				cleaned("SKYBLOCK"),
				cleaned("Kuudra's Hollow (T5)"),
				cleaned("T2")
			))
		);
	}

	@Test
	void namedTiersStillParse() {
		assertEquals(DungeonFloor.K2, KuudraTierDetector.detectFromLine(cleaned("Hot Tier"), true));
		assertEquals(DungeonFloor.K5, KuudraTierDetector.detectFromLine(cleaned("Infernal Tier!"), true));
		assertEquals(DungeonFloor.UNKNOWN, KuudraTierDetector.detectFromLine(cleaned("Burning Kuudra Core"), true));
	}
}
