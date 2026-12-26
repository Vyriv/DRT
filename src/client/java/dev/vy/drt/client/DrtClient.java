package dev.vy.drt.client;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.regex.Pattern;
import dev.vy.drt.DungeonRunTracker;
import dev.vy.drt.client.cosmetics.DrtCosmetics;
import dev.vy.drt.client.screen.DrtNavTab;
import dev.vy.drt.client.screen.DrtOnboardingScreen;
import dev.vy.drt.client.screen.DrtScreen;
import dev.vy.drt.client.screen.CroesusPositionScreen;
import dev.vy.drt.client.screen.DungeonTrackerPositionScreen;
import dev.vy.drt.client.sync.DrtAccount;
import dev.vy.drt.client.sync.DebugTransfer;
import dev.vy.drt.client.sync.ImportChat;
import dev.vy.drt.client.sync.DrtActivityPinger;
import dev.vy.drt.client.sync.DrtStatsSync;
import dev.vy.drt.client.tracker.DungeonRunTrackerFeature;
import dev.vy.drt.config.DrtConfigManager;
import dev.vy.drt.config.DungeonFloor;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
//? if >= 26.1 {
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
//? } else {
/*import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
*///?}
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
//? if >= 26.1 {
import net.minecraft.resources.Identifier;
//?}

public final class DrtClient implements ClientModInitializer {
	private static DungeonRunTrackerFeature tracker;
	private static boolean openUnifiedScreenNextTick;
	private static DrtNavTab pendingUnifiedTab = DrtNavTab.OVERVIEW;
	/** Only the tracker's own Loot requests carry a floor and search; command shortcuts open the tab as clicked. */
	private static boolean pendingUsesTrackerLootFilters;
	private static boolean openOnboardingNextTick;
	private static boolean autoOpenedOnboardingThisSession;
	private static boolean iconCachesLoaded;
	private static final Pattern LOCAL_IMPORT = Pattern.compile("^/?drt\\s+(?:import|confirm-import|debug\\s+import)(?:\\s+.*)?$");

	public static boolean isLocalImportCommand(String command) {
		return LOCAL_IMPORT.matcher(command).matches();
	}

	public static void executeLocalImport(String command, FabricClientCommandSource source) {
		var dispatcher = ClientCommands.getActiveDispatcher();
		if (dispatcher == null) {
			source.sendError(ImportChat.error("Import is unavailable until the world is ready."));
			return;
		}
		try {
			if (command.startsWith(ImportChat.CONFIRM_COMMAND)) {
				command = DebugTransfer.commandForImportLink(command.substring(ImportChat.CONFIRM_COMMAND.length()));
				if (command == null) {
					source.sendError(ImportChat.error("This confirmation is no longer active. Run the import command again."));
					return;
				}
			}
			dispatcher.execute(command, source);
		} catch (CommandSyntaxException e) {
			source.sendError(ImportChat.error(DrtCommands.importError(e)));
		} catch (RuntimeException e) {
			source.sendError(ImportChat.error("Unable to start the import."));
		}
	}

	@Override
	public void onInitializeClient() {
		dev.vy.drt.http.VyrivHttp.restrictionNotifier(message -> {
			var client = net.minecraft.client.Minecraft.getInstance();
			client.execute(() -> {
				if (client.player != null) client.player.sendSystemMessage(
					net.minecraft.network.chat.Component.literal("§c[DRT] §r" + message));
			});
		});
		DrtConfigManager.setAccountUuidSupplier(DrtAccount::currentUuid);
		tracker = new DungeonRunTrackerFeature();
		tracker.applyConfig(DrtConfigManager.getConfig());
		DrtCosmetics.initialize();
		VyaddonsUpdateChecker.initialize();
		net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents.CLIENT_STOPPING.register(client -> DrtConfigManager.flushDeferredSaves());

        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.INIT.register((handler, client) -> dev.vy.drt.client.sync.auth.DrtSessionAuth.onPlayInit(handler));
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> dev.vy.drt.client.sync.auth.DrtSessionAuth.onPlayReady(handler));
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
			DebugTransfer.disconnect();
			dev.vy.drt.client.sync.auth.DrtSessionAuth.onPlayDisconnect(handler);
		});
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			if (!iconCachesLoaded && client.player != null && client.level != null) {
				iconCachesLoaded = DungeonRunTrackerFeature.loadIconCachesFromConfig();
			}

			tracker.tick(client);
			DrtConfigManager.tickDeferredSaves();
			DrtActivityPinger.tick(client);
			DrtStatsSync.tick(client);

			if (!autoOpenedOnboardingThisSession
				&& client.player != null
				&& client.gui.screen() == null
				&& !openUnifiedScreenNextTick
				&& !DrtConfigManager.getConfig().onboardingComplete) {
				autoOpenedOnboardingThisSession = true;
				openOnboardingNextTick = true;
			}

			boolean lootPending = tracker.consumeLootScreenPending();
			boolean lootRequested = tracker.consumeOpenLootScreenRequest();
			if (lootPending || lootRequested) {
				openUnifiedScreenNextTick = true;
				openOnboardingNextTick = false;
				pendingUnifiedTab = DrtNavTab.LOOT;
				pendingUsesTrackerLootFilters = true;
			}

			if (!openUnifiedScreenNextTick && !openOnboardingNextTick) {
				return;
			}
			if (client.player == null) {
				openUnifiedScreenNextTick = false;
				openOnboardingNextTick = false;
				return;
			}

			if (openOnboardingNextTick) {
				openOnboardingNextTick = false;
				client.gui.setScreen(new DrtOnboardingScreen(tracker));
				return;
			}

			openUnifiedScreenNextTick = false;
			boolean trackerFilters = pendingUsesTrackerLootFilters;
			pendingUsesTrackerLootFilters = false;
			DungeonFloor floor = trackerFilters ? tracker.getPendingLootScreenFloorFilter() : null;
			String search = trackerFilters ? tracker.getPendingLootScreenSearchFilter() : null;
			client.gui.setScreen(new DrtScreen(pendingUnifiedTab, floor, search));
		});

		ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
			dispatcher.register(DrtCommands.drt(new DrtCommands.Handler<FabricClientCommandSource>() {
				@Override
				public boolean inGame(FabricClientCommandSource source) {
					if (source.getClient().player != null) return true;
					source.sendError(Component.literal("§c[DRT] Not in game"));
					return false;
				}

				@Override
				public void openTab(DrtNavTab tab) {
					openUnifiedScreenNextTick = true;
					openOnboardingNextTick = false;
					pendingUnifiedTab = tab;
					pendingUsesTrackerLootFilters = false;
				}

				@Override
				public boolean exportHistory() {
					return DebugTransfer.startExport();
				}

				@Override
				public boolean importHistory(String mode, String code, String command) {
					return DebugTransfer.startImport(mode, code, command, () -> tracker.applyConfig(DrtConfigManager.getConfig()));
				}

				@Override
				public boolean copyReport(String reportId) {
					return tracker.copyDiagnosticReportToClipboard(reportId);
				}

				@Override
				public boolean saveReplay(String reportId) {
					return tracker.saveDiagnosticReplay(reportId);
				}

				@Override
				public boolean exportBug(String reportId) {
					return tracker.exportDiagnosticBug(reportId);
				}

				@Override
				public boolean reprice(Integer chestNumber) {
					return tracker.repriceHistory(chestNumber);
				}

				@Override
				public boolean renumber(FabricClientCommandSource source) {
					var numbering = DrtConfigManager.renumberHistory();
					int total = numbering.totalRuns();
					int floors = numbering.countsByFloor().size();
					source.sendFeedback(Component.literal("[DRT] Successfully renumbered " + total
						+ (total == 1 ? " run across " : " runs across ") + floors + (floors == 1 ? " floor." : " floors.")));
					if (floors > 0) {
						var counts = new java.util.StringJoiner(" | ", "[DRT] ", "");
						numbering.countsByFloor().forEach((floor, count) -> counts.add(floor + ": " + count));
						source.sendFeedback(Component.literal(counts.toString()));
					}
					return true;
				}

				@Override
				public boolean openFolder(String reportId) {
					return tracker.openDiagnosticBugFolder(reportId);
				}

				@Override
				public boolean copyZip(String reportId) {
					return tracker.copyDiagnosticZipToClipboard(reportId);
				}
			})));

		ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
			tracker.handleGameMessage(message, overlay);
		});
		ClientReceiveMessageEvents.ALLOW_CHAT.register((message, signedMessage, sender, params, receptionTimestamp) -> {
			tracker.handleChatMessage(message);
			return true;
		});

		//? if >= 26.1 {
		HudElementRegistry.attachElementAfter(VanillaHudElements.HOTBAR, Identifier.fromNamespaceAndPath(DungeonRunTracker.MOD_ID, "tracker"), (guiGraphics, deltaTracker) -> {
		//? } else {
		/*HudRenderCallback.EVENT.register((guiGraphics, deltaTracker) -> {
		*///?}
			Minecraft client = Minecraft.getInstance();
			double gsx = (double) client.getWindow().getGuiScaledWidth() / Math.max(1, client.getWindow().getWidth());
			double gsy = (double) client.getWindow().getGuiScaledHeight() / Math.max(1, client.getWindow().getHeight());
			int mx = (int) Math.round(client.mouseHandler.xpos() * gsx);
			int my = (int) Math.round(client.mouseHandler.ypos() * gsy);
			if (!(client.gui.screen() instanceof CroesusPositionScreen)) tracker.extractRenderState(client, guiGraphics, mx, my);
		});

		ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
			if (tracker != null) tracker.onScreenInitialized(screen);
			ScreenMouseEvents.allowMouseClick(screen).register(new ScreenMouseEvents.AllowMouseClick() {
				@Override
				public boolean allowMouseClick(Screen s, MouseButtonEvent event) {
					if (s != client.gui.screen() || s instanceof DungeonTrackerPositionScreen || s instanceof CroesusPositionScreen) {
						return true;
					}
					if (tracker != null && tracker.handleScreenMouseClick(client, event.x(), event.y(), event.button())) {
						return false;
					}
					return true;
				}
			});
			ScreenMouseEvents.allowMouseDrag(screen).register((s, event, horizontalAmount, verticalAmount) -> {
				if (s == client.gui.screen() && tracker != null && tracker.shouldBlockContainerMouseInput(client)) {
					return false;
				}
				return true;
			});
			ScreenMouseEvents.allowMouseScroll(screen).register((s, mouseX, mouseY, horizontalAmount, verticalAmount) -> {
				if (s == client.gui.screen() && tracker != null && tracker.shouldBlockContainerMouseInput(client)) {
					return false;
				}
				return true;
			});
			ScreenMouseEvents.allowMouseRelease(screen).register((s, event) -> {
				if (s == client.gui.screen() && tracker != null && tracker.shouldBlockContainerMouseInput(client)) {
					return false;
				}
				return true;
			});
		});

		DungeonRunTracker.LOGGER.info("[DRT] Client initialized for {}", DungeonRunTracker.version());
	}

	/** Used by mixin to skip vanilla AbstractContainerScreen extract when Fancy Menu owns the UI. */
	public static boolean shouldSuppressVanillaContainerPresentation(Minecraft client) {
		return tracker != null && tracker.shouldSuppressVanillaContainerPresentation(client);
	}

	/** Slot borders drawn during container extract, under vanilla item tooltips. */
	/** Croesus profit panel, drawn with the container contents so it stays beside the chest GUI. */
	public static void extractChestOverlay(
		Minecraft client,
		GuiGraphicsExtractor graphics,
		int mouseX,
		int mouseY
	) {
		if (tracker != null) tracker.extractChestOverlayRenderState(client, graphics, mouseX, mouseY);
	}

	public static void extractCroesusSlotHighlights(
		Minecraft client,
		GuiGraphicsExtractor graphics,
		int mouseX,
		int mouseY
	) {
		if (tracker != null) tracker.extractCroesusSlotHighlights(client, graphics, mouseX, mouseY);
	}

	public static DungeonRunTrackerFeature getTracker() {
		return tracker;
	}
}
