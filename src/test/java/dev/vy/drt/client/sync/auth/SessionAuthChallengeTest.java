package dev.vy.drt.client.sync.auth;

import com.google.gson.JsonObject;
import java.util.HashSet;
import java.net.URI;
import java.net.http.HttpRequest;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SessionAuthChallengeTest {
	@Test
	void backendCannotChooseMojangValue() throws Exception {
		String nonce = "ab".repeat(32);
		var challenge = new JsonObject();
		challenge.addProperty("success", true);
		challenge.addProperty("protocol", 2);
		challenge.addProperty("expiresIn", 60);
		challenge.addProperty("challengeId", "A".repeat(43));
		String first = DrtSessionAuth.mojangServerId(challenge, "Fixture", "fixture-key", nonce);
		assertEquals("7a64679537b341252cb1ff94acb3b654feb99a64", first);
		challenge.addProperty("challengeId", "B".repeat(43));
		challenge.addProperty("clientNonce", "evil");
		assertEquals(first, DrtSessionAuth.mojangServerId(challenge, "Fixture", "fixture-key", nonce));
		assertNotEquals(first, DrtSessionAuth.mojangServerId(challenge, "Fixture", "fixture-key", "cd".repeat(32)));
		assertNotEquals(first, DrtSessionAuth.mojangServerId(challenge, "Other", "fixture-key", nonce));
		assertNotEquals(first, DrtSessionAuth.mojangServerId(challenge, "Fixture", "other-key", nonce));
		challenge.addProperty("protocol", 1);
		assertThrows(IllegalArgumentException.class, () -> DrtSessionAuth.mojangServerId(challenge, "Fixture", "fixture-key", nonce));
		challenge.addProperty("protocol", 2.5);
		assertThrows(IllegalArgumentException.class, () -> DrtSessionAuth.mojangServerId(challenge, "Fixture", "fixture-key", nonce));
		challenge.addProperty("protocol", 2);
		challenge.addProperty("serverId", "f".repeat(40));
		assertThrows(IllegalArgumentException.class, () -> DrtSessionAuth.mojangServerId(challenge, "Fixture", "fixture-key", nonce));
	}

	@Test
	void newProofsUseFreshClientNonces() {
		var nonces = new HashSet<String>();
		for (int index = 0; index < 128; index++) {
			String nonce = DrtSessionAuth.newClientNonce();
			assertTrue(nonce.matches("[0-9a-f]{64}"));
			assertTrue(nonces.add(nonce));
		}
	}

	@Test
	void maliciousCredentialCannotEnterHeaderOrDiagnostic() {
		var response = new JsonObject();
		response.addProperty("token", "fixture-secret\n");
		var failure = assertThrows(IllegalArgumentException.class, () -> DrtSessionAuth.requiredToken(response));
		assertFalse(failure.getMessage().contains("fixture-secret"));
		assertEquals("unknown", DrtSessionAuth.unauthorizedCause("{\"cause\":\"fixture_secret\"}"));
		assertEquals("request_replayed", DrtSessionAuth.unauthorizedCause("{\"cause\":\"request_replayed\"}"));
		response.addProperty("token", "abc.def.ghi");
		assertEquals("abc.def.ghi", DrtSessionAuth.requiredToken(response));
		URI outside = URI.create("https://example.invalid/v1/drt/presence");
		var builder = HttpRequest.newBuilder(outside);
		assertFalse(DrtSessionAuth.applyAuthHeaders(builder, outside, "GET"));
		assertTrue(builder.build().headers().firstValue("Authorization").isEmpty());
	}
}
