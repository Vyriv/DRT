package dev.vy.drt.config;

import com.google.gson.JsonElement;
import java.util.Set;

/** Custom coordinates are fractions of the horizontal and vertical travel left after fitting the panel. */
public record CroesusPosition(boolean custom, double x, double y) {
	public static final CroesusPosition DEFAULT = new CroesusPosition(false, 0, 0);

	public static boolean valid(JsonElement value) {
		if (value == null || !value.isJsonObject()) return false;
		var data = value.getAsJsonObject();
		return data.keySet().equals(Set.of("custom", "x", "y"))
			&& data.get("custom").isJsonPrimitive() && data.getAsJsonPrimitive("custom").isBoolean()
			&& fraction(data.get("x")) && fraction(data.get("y"));
	}

	private static boolean fraction(JsonElement value) {
		if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) return false;
		double n = value.getAsDouble();
		return n >= 0 && n <= 1;
	}
}
