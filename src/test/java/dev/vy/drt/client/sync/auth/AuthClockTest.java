package dev.vy.drt.client.sync.auth;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AuthClockTest {

	@Test
	public void serverClockCorrectionSurvivesWallClockChangeAndRecoversAfterPause() {
		var wall = new java.util.concurrent.atomic.AtomicLong(1_800_000_000_000L);
		var nano = new java.util.concurrent.atomic.AtomicLong(0L);
		var clock = new AuthClock(() -> java.time.Instant.ofEpochMilli(wall.get()), nano::get);
		long server = wall.get() - 120_000L;
		assertTrue(clock.calibrate(server, 0L, 0L));
		assertEquals(server, clock.millis());
		wall.addAndGet(3_600_000L);
		nano.addAndGet(1_000_000_000L);
		assertEquals(server + 1000L, clock.millis());
		// Simulate suspension on a platform where the monotonic clock pauses.
		assertTrue(clock.calibrate(server + 60_000L, nano.get(), nano.get()));
		assertEquals(server + 60_000L, clock.millis());
		assertFalse(clock.calibrate(server + 60_000L, nano.get(), nano.get()));
	}

	@Test
	public void clockRejectsExcessiveOffsetAndSlowSamples() {
		long local = 1_800_000_000_000L;
		var clock = new AuthClock(() -> java.time.Instant.ofEpochMilli(local), () -> 0L);
		assertFalse(clock.calibrate(local + 86_400_001L, 0L, 0L));
		assertFalse(clock.calibrate(local - 86_400_001L, 0L, 0L));
		assertFalse(clock.calibrate(local + 60_000L, 0L, 11_000_000_000L));
		assertEquals(local, clock.millis());
		assertTrue(clock.calibrate(local + 60_000L, 0L, 0L));
		assertEquals(local + 60_000L, clock.millis());
	}


	@Test
	public void timeSamplesRequireFreshProductionHttpsResponse() throws Exception {
		long local = 1_800_000_000_000L;
		var clock = new AuthClock(() -> java.time.Instant.ofEpochMilli(local), () -> 0L);
		long server = local + 120_000L;
		String date = java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME.format(
			java.time.Instant.ofEpochMilli(server).atZone(java.time.ZoneOffset.UTC));
		var header = java.util.Map.of("Date", java.util.List.of(date));
		assertFalse(clock.observe(timeResponse("http://api.vyriv.dev", true, header), 0L, 0L));
		assertFalse(clock.observe(timeResponse("https://example.com", true, header), 0L, 0L));
		assertFalse(clock.observe(timeResponse("https://api.vyriv.dev", false, header), 0L, 0L));
		assertFalse(clock.observe(timeResponse("https://api.vyriv.dev", true,
			java.util.Map.of("Date", java.util.List.of(date, date))), 0L, 0L));
		assertFalse(clock.observe(timeResponse("https://api.vyriv.dev", true,
			java.util.Map.of("Date", java.util.List.of(date), "Age", java.util.List.of("5"))), 0L, 0L));
		assertEquals(local, clock.millis());
		assertTrue(clock.observe(timeResponse("https://api.vyriv.dev", true, header), 0L, 0L));
		assertEquals(server, clock.millis());
	}

	private static java.net.http.HttpResponse<?> timeResponse(String origin, boolean tls,
		java.util.Map<String, java.util.List<String>> headers) throws Exception {
		var uri = java.net.URI.create(origin + "/hypixel/auth/v3/refresh");
		var request = java.net.http.HttpRequest.newBuilder(uri).build();
		var session = javax.net.ssl.SSLContext.getDefault().createSSLEngine().getSession();
		return (java.net.http.HttpResponse<?>) java.lang.reflect.Proxy.newProxyInstance(
			java.net.http.HttpResponse.class.getClassLoader(), new Class<?>[] {java.net.http.HttpResponse.class},
			(proxy, method, args) -> switch (method.getName()) {
				case "uri" -> uri;
				case "request" -> request;
				case "previousResponse" -> java.util.Optional.empty();
				case "sslSession" -> tls ? java.util.Optional.of(session) : java.util.Optional.empty();
				case "headers" -> java.net.http.HttpHeaders.of(headers, (name, value) -> true);
				default -> throw new UnsupportedOperationException(method.getName());
			});
	}
	@Test
	void clockRejectionRetriesOnlyOnceAndRetainsCredential() throws Exception {
		var originalTransport = DrtSessionAuth.renewTransport;
		var originalSigner = DrtSessionAuth.requestSigner;
		var requests = new java.util.ArrayList<java.net.http.HttpRequest>();
		var renew = DrtSessionAuth.class.getDeclaredMethod("renewOnce");
		renew.setAccessible(true);
		try {
			DrtSessionAuth.invalidate();
			field("cachedJwt").set(null, "current");
			field("expiresAtMillis").setLong(null, System.currentTimeMillis() + 300_000L);
			DrtSessionAuth.requestSigner = transcript -> "signature";
			DrtSessionAuth.renewTransport = request -> {
				requests.add(request);
				return new DrtSessionAuth.RenewReply(401, "{\"cause\":\"request_timestamp_out_of_window\"}", "application", true);
			};
			assertEquals(java.util.Optional.of("current"), renew.invoke(null));
			assertEquals(2, requests.size());
			assertNotEquals(requests.get(0).headers().firstValue("X-BetterPV-Nonce"),
				requests.get(1).headers().firstValue("X-BetterPV-Nonce"));
			assertEquals("current", field("cachedJwt").get(null));
			assertTrue(field("clockRetryAtMillis").getLong(null) > System.currentTimeMillis());
		} finally {
			DrtSessionAuth.invalidate();
			field("lastFailure").set(null, DrtSessionAuth.Failure.NONE);
			DrtSessionAuth.renewTransport = originalTransport;
			DrtSessionAuth.requestSigner = originalSigner;
		}
	}

	private static java.lang.reflect.Field field(String name) throws Exception {
		var field = DrtSessionAuth.class.getDeclaredField(name);
		field.setAccessible(true);
		return field;
	}
}
