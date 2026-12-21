package dev.vy.drt.http;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import com.google.gson.JsonParser;
import org.slf4j.LoggerFactory;
import net.fabricmc.loader.api.FabricLoader;

public final class VyrivHttp {
	private static final Object NOTICE_LOCK = new Object();
	private static volatile Consumer<String> restrictionNotifier = message -> {};
	private static long lastNotice = System.nanoTime() - TimeUnit.MINUTES.toNanos(1);

	public static void restrictionNotifier(Consumer<String> notifier) {
		restrictionNotifier = notifier;
	}

	public static HttpResponse.BodyHandler<String> textBody() {
		return restrictionAware(HttpResponse.BodyHandlers.ofString());
	}

	public static HttpResponse.BodyHandler<byte[]> binaryBody() {
		return restrictionAware(HttpResponse.BodyHandlers.ofByteArray());
	}

	public static <T> HttpResponse.BodyHandler<T> restrictionAware(HttpResponse.BodyHandler<T> delegate) {
		return info -> {
			var subscriber = delegate.apply(info);
			if (info.statusCode() != 403) return subscriber;
			return HttpResponse.BodySubscribers.mapping(subscriber, body -> {
				String json = body instanceof String value ? value
					: body instanceof byte[] bytes && bytes.length <= 8192 ? new String(bytes, StandardCharsets.UTF_8) : "";
				reportRestriction(info.statusCode(), json);
				return body;
			});
		};
	}

	public static String reportRestriction(int status, String json) {
		String notice = restrictionMessage(status, json);
		if (notice != null) {
			synchronized (NOTICE_LOCK) {
				long now = System.nanoTime();
				if (now - lastNotice >= TimeUnit.MINUTES.toNanos(1)) {
					lastNotice = now;
					LoggerFactory.getLogger("DRT").warn("Vyriv access restricted. {}", notice);
					restrictionNotifier.accept(notice);
				}
			}
		}
		return notice;
	}

	public static String restrictionMessage(int status, String json) {
		if (status != 403 || json == null || json.length() > 8192) return null;
		try {
			var value = JsonParser.parseString(json);
			if (!value.isJsonObject()) return null;
			var object = value.getAsJsonObject();
			if (!"ACCESS_RESTRICTED".equals(text(object.get("error"), 40))
				&& !"access_restricted".equals(text(object.get("cause"), 40))) return null;
			String message = text(object.get("message"), 500);
			String reference = text(object.get("supportReference"), 80);
			return (message.isEmpty() ? "Your access to this Vyriv service has been restricted." : message)
				+ (reference.isEmpty() ? "" : " Support reference: " + reference);
		} catch (com.google.gson.JsonParseException malformed) {
			return null;
		}
	}

	private static String text(com.google.gson.JsonElement value, int limit) {
		if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) return "";
		String text = value.getAsString().replaceAll("[\\p{Cntrl}§]", " ").trim();
		return text.substring(0, Math.min(limit, text.length()));
	}

	private static final String MOD_ID = "drt";
	private static final String APPLICATION = "DRT";

	private VyrivHttp() {
	}

	public static HttpRequest.Builder request(URI uri) {
		return HttpRequest.newBuilder(uri).setHeader("User-Agent", userAgent(APPLICATION));
	}

	public static HttpRequest.Builder updateRequest(URI uri) {
		return HttpRequest.newBuilder(uri).setHeader("User-Agent",
			userAgent("VyAddons-Update-Checker") + " " + APPLICATION + "/" + version(MOD_ID));
	}

	private static String userAgent(String application) {
		return application + "/" + version(MOD_ID) + " (Minecraft/" + version("minecraft") + ")";
	}

	private static String version(String modId) {
		return FabricLoader.getInstance().getModContainer(modId)
			.map(mod -> mod.getMetadata().getVersion().getFriendlyString())
			.orElse("unknown");
	}
}
