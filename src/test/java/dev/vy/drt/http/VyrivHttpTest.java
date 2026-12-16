package dev.vy.drt.http;

import java.net.URI;
import java.net.http.HttpRequest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VyrivHttpTest {
	@Test
	void recognisesOnlyAdministrativeRestrictionResponses() {
		String payload = "{\"error\":\"ACCESS_RESTRICTED\",\"message\":\"Contact support.\",\"supportReference\":\"fixture-reference\"}";
		assertEquals("Contact support. Support reference: fixture-reference", VyrivHttp.restrictionMessage(403, payload));
		assertNull(VyrivHttp.restrictionMessage(401, payload));
		assertNull(VyrivHttp.restrictionMessage(403, "{\"cause\":\"session_revoked_or_expired\"}"));
	}

	@Test
	void trackerAndUpdateCheckerIdentifyTheirSharedBuild() {
		URI endpoint = URI.create("https://api.vyriv.dev/v1/updates");
		HttpRequest tracker = VyrivHttp.request(endpoint).GET().build();
		HttpRequest checker = VyrivHttp.updateRequest(endpoint).GET().build();
		String trackerAgent = tracker.headers().firstValue("User-Agent").orElseThrow();
		String checkerAgent = checker.headers().firstValue("User-Agent").orElseThrow();

		assertTrue(trackerAgent.matches("DRT/[^ ]+ \\(Minecraft/[^ )]+\\)"));
		assertEquals(trackerAgent.replace("DRT/", "VyAddons-Update-Checker/")
			+ " " + trackerAgent.substring(0, trackerAgent.indexOf(' ')), checkerAgent);
		assertEquals(endpoint, checker.uri());
	}
}
