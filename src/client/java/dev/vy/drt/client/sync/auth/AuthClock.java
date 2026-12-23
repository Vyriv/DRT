package dev.vy.drt.client.sync.auth;

import java.net.URI;
import java.net.http.HttpResponse;
import java.time.InstantSource;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** In-memory server clock estimate. Only samples from the authenticated production API are accepted. */
final class AuthClock {
	private static final long MAX_OFFSET_MILLIS = TimeUnit.HOURS.toMillis(24);
	private static final long MAX_SAMPLE_NANOS = TimeUnit.SECONDS.toNanos(10);
	private final InstantSource wall;
	private final LongSupplier monotonic;
	private long anchorMillis;
	private long anchorNanos;
	private boolean calibrated;

	AuthClock(InstantSource wall, LongSupplier monotonic) {
		this.wall = wall;
		this.monotonic = monotonic;
	}

	synchronized long millis() {
		return calibrated
			? anchorMillis + TimeUnit.NANOSECONDS.toMillis(monotonic.getAsLong() - anchorNanos)
			: wall.millis();
	}

	synchronized boolean observe(HttpResponse<?> response, long startedNanos, long finishedNanos) {
		if (!trusted(response) || response.headers().allValues("Date").size() != 1
			|| response.headers().firstValue("Age").filter(age -> !age.equals("0")).isPresent()) return false;
		try {
			long date = ZonedDateTime.parse(response.headers().firstValue("Date").orElseThrow(),
				DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli();
			return calibrate(date, startedNanos, finishedNanos);
		} catch (RuntimeException invalid) {
			return false;
		}
	}

	static boolean trusted(HttpResponse<?> response) {
		URI uri = response.uri();
		return "https".equalsIgnoreCase(uri.getScheme()) && "api.vyriv.dev".equalsIgnoreCase(uri.getHost())
			&& (uri.getPort() == -1 || uri.getPort() == 443) && uri.getUserInfo() == null
			&& uri.equals(response.request().uri()) && response.previousResponse().isEmpty()
			&& response.sslSession().isPresent();
	}

	synchronized boolean calibrate(long serverMillis, long startedNanos, long finishedNanos) {
		long elapsed = finishedNanos - startedNanos;
		if (elapsed < 0L || elapsed > MAX_SAMPLE_NANOS) return false;
		long estimate = serverMillis + TimeUnit.NANOSECONDS.toMillis(elapsed / 2L);
		long local = wall.millis();
		if (estimate < local - MAX_OFFSET_MILLIS || estimate > local + MAX_OFFSET_MILLIS) return false;
		long previous = millis();
		anchorMillis = estimate;
		anchorNanos = finishedNanos;
		calibrated = true;
		return Math.abs(estimate - previous) >= 2_000L;
	}
}
