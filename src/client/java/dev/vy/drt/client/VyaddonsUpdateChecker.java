package dev.vy.drt.client;

import dev.vy.drt.http.VyrivHttp;
import dev.vy.announcements.SharedAnnouncements;
import dev.vy.drt.client.sync.auth.DrtSessionAuth;
import dev.vy.drt.client.sync.DrtApi;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;

/**
 * One combined update notice per session for the Vyaddons mods (BetterPV, DRT). Both mods ship
 * an identical copy of this class; the first to initialize claims the check through a JVM system
 * property and reports on every installed Vyaddons mod, so the message is never printed twice.
 * Notification only: any network or parse failure is silently ignored.
 */
public final class VyaddonsUpdateChecker {
	private static final String SELF = "drt";
	private static final Duration TIMEOUT = Duration.ofSeconds(3);
	private static final String UPDATE_URL = "https://api.vyriv.dev/v1/updates";
	private static final int HEADER_COLOR = 0xAAAAAA;
	private static final int UP_TO_DATE_COLOR = 0x55FF55;
	private static final int DISCORD_COLOR = 0x5865F2;
	private static final String DISCORD_URL = "https://discord.gg/PFfhe9MWnr";
	private static final List<Target> TARGETS = List.of(
		new Target("betterpv", "BetterPV", "https://modrinth.com/mod/betterpv", 0xC9A7FF),
		new Target("drt", "DRT", "https://modrinth.com/mod/drt", 0xFF8A8A)
	);
	private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();

	private static CompletableFuture<List<Result>> pending;
	private static boolean shown;
	private static long hypixelJoinedAt;
	private static final long NOTICE_DELAY_NANOS = Duration.ofSeconds(10).toNanos();

	private VyaddonsUpdateChecker() {
	}

	public static void initialize() {
		boolean ownsCheck = dev.vy.updater.UpdateManifest.claimReserved(System.getProperties(), SELF);
		CompletableFuture<JsonObject> metadata = ownsCheck ? fetchMetadata(dev.vy.updater.UpdateManifest.startupPath(), null).thenApply(VyaddonsUpdateChecker::parseMetadata) : null;
		if (ownsCheck) dev.vy.updater.SharedUpdaterV3.initialize(metadata);
		SharedAnnouncements.initialize(SELF, metadata, VyaddonsUpdateChecker::publicAnnouncements, VyaddonsUpdateChecker::privateAnnouncements);
		if (!ownsCheck) return;
		List<Result> installed = new ArrayList<>();
		for (Target target : TARGETS) {
			Optional<ModContainer> mod = FabricLoader.getInstance().getModContainer(target.modId());
			if (mod.isEmpty()) {
				continue;
			}
			String installedVersion = mod.get().getMetadata().getVersion().getFriendlyString();
			installed.add(new Result(target, installedVersion, null));
		}
		if (installed.isEmpty()) {
			return;
		}
		pending = metadata.thenApply(VyaddonsUpdateChecker::parseVersions).thenApply(versions -> installed.stream()
			.map(result -> new Result(
				result.target(),
				result.installed(),
				versions == null ? null : versions.get(result.target().modId())
			))
			.toList());
		ClientTickEvents.END_CLIENT_TICK.register(VyaddonsUpdateChecker::tick);
		net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
			hypixelJoinedAt = 0;
			shown = false;
		});
	}

	private static void tick(Minecraft client) {
		var connection = client.getConnection();
		var server = connection == null ? null : connection.getServerData();
		if (server == null || !isHypixelHost(server.ip)) {
			hypixelJoinedAt = 0;
			return;
		}
		if (client.player == null || client.level == null || client.gui == null) return;
		long now = System.nanoTime();
		if (hypixelJoinedAt == 0) hypixelJoinedAt = now;
		if (shown || pending == null || !pending.isDone() || now - hypixelJoinedAt < NOTICE_DELAY_NANOS) return;
		shown = true;
		if (dev.vy.updater.SharedUpdaterV3.hasSignedUpdates()) return;
		for (Component line : buildLines(pending.join())) {
			//? if >= 26.1 {
			client.player.sendSystemMessage(line);
			//? } else {
			/*client.player.displayClientMessage(line, false);
			*///?}
		}
	}

	static boolean isHypixelHost(String serverAddress) {
		if (serverAddress == null) return false;
		String host = serverAddress.trim().toLowerCase(java.util.Locale.ROOT).replaceFirst(":\\d+$", "");
		return host.equals("hypixel.net") || host.endsWith(".hypixel.net");
	}

	private static HttpResponse<String> publicAnnouncements(String etag) {
		var response = fetchMetadata("/v1/updates/announcements", etag).join();
		return response != null && response.statusCode() == 404 ? fetchMetadata("/v1/updates", null).join() : response;
	}

	private static String privateAnnouncements() {
		try {
			URI uri = DrtApi.base().resolve("/v1/drt/announcements");
			HttpRequest.Builder builder = VyrivHttp.request(uri).timeout(TIMEOUT).GET();
			if (!DrtSessionAuth.applyAuthHeaders(builder, uri, "GET")) return null;
			HttpRequest request = builder.build();
			HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.limiting(VyrivHttp.textBody(), 96 * 1024));
			if (response.statusCode() == 401) DrtSessionAuth.handleUnauthorized(request, response.body());
			return response.statusCode() == 200 ? response.body() : null;
		} catch (Exception ignored) { return null; }
	}

	private static CompletableFuture<HttpResponse<String>> fetchMetadata(String path, String etag) {
		try {
			HttpRequest.Builder builder = VyrivHttp.updateRequest(URI.create(UPDATE_URL).resolve(path))
				.timeout(path.contains("manifest=1") ? Duration.ofSeconds(25) : TIMEOUT).header("Accept", "application/json").GET();
			if (etag != null) builder.header("If-None-Match", etag);
			return HTTP.sendAsync(builder.build(), HttpResponse.BodyHandlers.limiting(VyrivHttp.textBody(), path.contains("manifest=1") ? 300_000 : 96 * 1024)).exceptionally(error -> null);
		} catch (RuntimeException ignored) { return CompletableFuture.completedFuture(null); }
	}

	private static JsonObject parseMetadata(HttpResponse<String> response) {
		if (response == null || response.statusCode() != 200 || response.body() == null) return null;
		try {
			JsonElement parsed = JsonParser.parseString(response.body());
			return parsed instanceof JsonObject root ? root : null;
		} catch (RuntimeException ignored) { return null; }
	}

	private static Map<String, String> parseVersions(JsonObject root) {
		if (root == null) return null;
		Map<String, String> versions = new HashMap<>();
		for (Target target : TARGETS) {
			JsonElement entry = root.get(target.modId());
			if (entry == null || !entry.isJsonObject()) continue;
			JsonElement version = entry.getAsJsonObject().get("version");
			if (version != null && version.isJsonPrimitive()) {
				versions.put(target.modId(), version.getAsString());
			}
		}
		return versions.isEmpty() ? null : versions;
	}

	private static List<Component> buildLines(List<Result> results) {
		List<Result> outdated = new ArrayList<>();
		boolean unknown = false;
		for (Result result : results) {
			Integer cmp = result.latest() == null ? null : compareVersions(result.installed(), result.latest());
			if (cmp == null) {
				unknown = true;
			} else if (cmp < 0) {
				outdated.add(result);
			}
		}
		if (outdated.isEmpty() && unknown) {
			return List.of();
		}
		List<Component> lines = new ArrayList<>();
		lines.add(Component.literal("Vyaddons update checker:").withColor(HEADER_COLOR));
		if (outdated.isEmpty()) {
			lines.add(Component.literal("All up to date :)").withColor(UP_TO_DATE_COLOR));
		}
		for (Result result : outdated) {
			lines.add(outdatedLine(result));
		}
		lines.add(discordLine());
		return lines;
	}

	private static Component discordLine() {
		return Component.literal("Join the discord!").setStyle(Style.EMPTY
			.withColor(DISCORD_COLOR)
			.withBold(true)
			.withClickEvent(new ClickEvent.OpenUrl(URI.create(DISCORD_URL)))
			.withHoverEvent(new HoverEvent.ShowText(Component.literal("Open the Vyaddons Discord"))));
	}

	private static Component outdatedLine(Result result) {
		Target target = result.target();
		MutableComponent button = Component.literal("[Update]").setStyle(Style.EMPTY
			.withColor(target.color())
			.withBold(true)
			.withClickEvent(new ClickEvent.OpenUrl(URI.create(target.modrinthUrl())))
			.withHoverEvent(new HoverEvent.ShowText(Component.literal("Open " + target.label() + " on Modrinth"))));
		return Component.literal(target.label() + " new version available (" + displayVersion(result.installed())
				+ " -> " + displayVersion(result.latest()) + ") ")
			.withColor(target.color())
			.append(button);
	}

	private static String displayVersion(String raw) {
		String normalized = normalizeVersion(raw);
		int plus = normalized.indexOf('+');
		return plus >= 0 ? normalized.substring(0, plus) : normalized;
	}

	// Strips whitespace and a leading "v"; installed versions also carry "+<mc version>" build metadata.
	static String normalizeVersion(String raw) {
		String value = raw == null ? "" : raw.trim();
		if (value.startsWith("v") || value.startsWith("V")) {
			value = value.substring(1).trim();
		}
		return value;
	}

	/** Numeric comparison ("1.0.10" > "1.0.9"). Null when either side isn't a plain dotted version. */
	static Integer compareVersions(String installedRaw, String latestRaw) {
		return dev.vy.updater.UpdateManifest.compareVersions(installedRaw, latestRaw);
	}

	private record Target(String modId, String label, String modrinthUrl, int color) {
	}

	private record Result(Target target, String installed, String latest) {
	}
}
