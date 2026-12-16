package dev.vy.drt.client.sync;

import com.google.gson.JsonParser;
import dev.vy.drt.config.DebugHistory;
import dev.vy.drt.config.DrtConfigManager;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;

public final class DebugTransfer {
	private static final String CODE = "DRT-[A-Za-z0-9_-]{22}";
	private static final ImportConfirmation CONFIRMATION = new ImportConfirmation();
	private static boolean busy;

	private DebugTransfer() {}

	public static boolean startExport() {
		Minecraft client = Minecraft.getInstance();
		String account = DrtAccount.currentUuid();
		if (account == null || busy) {
			DrtChat.send(client, ImportChat.error("Wait for account authentication or the current transfer to finish."));
			return false;
		}
		transfer(client, account, "export", null, null);
		return true;
	}

	public static boolean startImport(String mode, String code, String command, Runnable refresh) {
		Minecraft client = Minecraft.getInstance();
		String account = DrtAccount.currentUuid();
		if (account == null || busy) {
			DrtChat.send(client, ImportChat.error("Wait for account authentication or the current transfer to finish."));
			return false;
		}
		var link = CONFIRMATION.submit(mode, code, command, account, System.nanoTime());
		if (link != null) {
			DrtChat.send(client, ImportChat.warning(mode, link));
			return true;
		}
		transfer(client, account, mode, code, refresh);
		return true;
	}

	public static String commandForImportLink(String link) {
		return CONFIRMATION.commandForLink(link, DrtAccount.currentUuid(), System.nanoTime());
	}

	public static void disconnect() {
		CONFIRMATION.clear();
	}

	private static void transfer(Minecraft client, String account, String action, String code, Runnable refresh) {
		if (busy || !account.equals(DrtAccount.currentUuid())) return;
		var connection = client.getConnection();
		busy = true;
		CompletableFuture.supplyAsync(() -> {
			try {
				return switch (action) {
					case "export" -> post("", DrtConfigManager.debugExport());
					default -> post("/redeem", "{\"code\":\"" + code + "\"}");
				};
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return new Response(null, "Transfer interrupted. Try again.");
			} catch (IOException e) {
				return new Response(null, "Could not reach the export service. Try again.");
			}
		}).whenComplete((response, error) -> client.execute(() -> {
			busy = false;
			if (client.player == null || client.getConnection() != connection || !account.equals(DrtAccount.currentUuid())) return;
			if (error != null || response.problem() != null) {
				DrtChat.send(client, ImportChat.error(error != null
					? "Transfer failed. Check account authentication and try again." : response.problem()));
				return;
			}
			String body = response.body();
			try {
				if ("export".equals(action)) {
					String generated = JsonParser.parseString(body).getAsJsonObject().get("code").getAsString();
					if (!generated.matches(CODE)) throw new IOException();
					client.keyboardHandler.setClipboard(generated);
					DrtChat.send(client, ImportChat.success("Export code copied"));
				} else {
					boolean combine = "combine".equals(action);
					DrtConfigManager.debugImport(body, combine);
					refresh.run();
					DrtChat.send(client, ImportChat.success(combine ? "Successfully merged local run history."
						: "Successfully replaced local run history."));
				}
			} catch (IOException | RuntimeException e) {
				DrtChat.send(client, ImportChat.error("Unable to process history. Check the data and config directory."));
			}
		}));
	}

	private record Response(String body, String problem) {}

	private static Response post(String suffix, String body) throws IOException, InterruptedException {
		URI uri = URI.create(DrtApi.BASE_URL + "/v1/drt/exports" + suffix);
		var response = DrtApi.HTTP.send(DrtApi.post(uri, body, null), HttpResponse.BodyHandlers.ofInputStream());
		try (var input = response.body()) {
			String problem = switch (response.statusCode()) {
				case 200 -> null;
				case 400 -> "The export service rejected the transfer data.";
				case 401, 403 -> "Account authentication failed. Sign in and retry.";
				case 404 -> "Export code not found or already used.";
				case 413 -> "The export exceeds 16 MiB.";
				case 429 -> "Too many transfers. Wait before retrying.";
				default -> "Export service unavailable. Try again.";
			};
			if (problem != null) return new Response(null, problem);
			byte[] bytes = input.readNBytes(DebugHistory.MAX_BYTES + 1);
			if (bytes.length > DebugHistory.MAX_BYTES) return new Response(null, "The export exceeds 16 MiB.");
			return new Response(new String(bytes, StandardCharsets.UTF_8), null);
		}
	}
}
