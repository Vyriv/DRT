package dev.vy.drt.config;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.List;
import org.junit.jupiter.api.Test;

class CroesusPositionTest {
	private final Gson gson = new Gson();

	@Test
	void savedCoordinatesRoundTripIndependentlyOfHudAndToggles() {
		DrtConfig config = new DrtConfig();
		config.croesusOverlayPosition = new CroesusPosition(true, 0.14, 0.91);
		config.croesusOverlayEnabled = false;
		config.fancyMenuEnabled = true;
		config.hudX = 119;
		config.hudY = 83;
		config.hudScale = 1.75f;
		DrtConfig loaded = DrtConfig.decodeConfig(gson, JsonParser.parseString(gson.toJson(config)).getAsJsonObject());
		assertEquals(config.croesusOverlayPosition, loaded.croesusOverlayPosition);
		assertFalse(loaded.croesusOverlayEnabled);
		assertTrue(loaded.fancyMenuEnabled);
		loaded.croesusOverlayPosition = CroesusPosition.DEFAULT;
		assertEquals(119, loaded.hudX);
		assertEquals(83, loaded.hudY);
		assertEquals(1.75f, loaded.hudScale);
		assertEquals(CroesusPosition.DEFAULT, gson.fromJson(gson.toJson(loaded), DrtConfig.class).croesusOverlayPosition);
	}

	@Test
	void legacyOrInvalidLocalPositionFallsBackWithoutDiscardingOtherSettings() {
		JsonObject root = new JsonObject();
		root.addProperty("hudX", 159);
		assertEquals(CroesusPosition.DEFAULT, DrtConfig.decodeConfig(gson, root).croesusOverlayPosition);
		for (String bad : List.of("null", "true", "[]", "{}", "{'custom':true,'x':0.4}",
				"{'custom':true,'x':-0.02,'y':0.5}", "{'custom':true,'x':0.5,'y':1.1}",
				"{'custom':false,'x':null,'y':0}", "{'custom':'true','x':0.2,'y':0}",
				"{'custom':true,'x':'NaN','y':0.5}", "{'custom':true,'x':0,'y':1e900}")) {
			root.add("croesusOverlayPosition", JsonParser.parseString(bad));
			DrtConfig loaded = DrtConfig.decodeConfig(gson, root);
			assertEquals(CroesusPosition.DEFAULT, loaded.croesusOverlayPosition, bad);
			assertEquals(159, loaded.hudX);
		}
	}

	@Test
	void portableSettingsRoundTripAndRejectBadOrUnknownCoordinates() {
		var config = new DrtConfig();
		config.croesusOverlayPosition = new CroesusPosition(true, 1, 0.135);
		String export = DebugHistory.export(config);
		var imported = DebugHistory.prepare(new DrtConfig(), export, false);
		assertEquals(config.croesusOverlayPosition, imported.croesusOverlayPosition);
		assertEquals(CroesusPosition.DEFAULT, DebugHistory.prepare(new DrtConfig(), export, true).croesusOverlayPosition);

		var bundle = JsonParser.parseString(export).getAsJsonObject();
		var settings = bundle.getAsJsonObject("settings");
		var position = settings.getAsJsonObject("croesusOverlayPosition");
		position.addProperty("y", 1.1);
		assertThrows(IllegalArgumentException.class, () -> DebugHistory.prepare(config, gson.toJson(bundle), false));
		position.addProperty("y", 0.5);
		position.addProperty("unexpected", true);
		assertThrows(IllegalArgumentException.class, () -> DebugHistory.prepare(config, gson.toJson(bundle), false));
		settings.remove("croesusOverlayPosition");
		assertEquals(CroesusPosition.DEFAULT, DebugHistory.prepare(config, gson.toJson(bundle), false).croesusOverlayPosition);
	}
}
