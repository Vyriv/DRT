package dev.vy.drt.mixin;

import dev.vy.drt.client.DrtClient;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ClientPacketListener.class, priority = 1100)
abstract class ClientDebugImportMixin {
	@Inject(method = "sendCommand", at = @At("HEAD"), cancellable = true, order = 900)
	private void drt$executeDebugImport(String command, CallbackInfo ci) {
		if (!DrtClient.isLocalImportCommand(command)) return;
		ci.cancel();
		// Dispatch directly because Fabric logs full commands when they fail to parse or execute.
		var connection = (ClientPacketListener) (Object) this;
		DrtClient.executeLocalImport(command, (FabricClientCommandSource) connection.getSuggestionsProvider());
	}

	@Inject(method = "sendUnattendedCommand", at = @At("HEAD"), cancellable = true, order = 900)
	private void drt$executeUnattendedDebugImport(String command, Screen parent, CallbackInfo ci) {
		drt$executeDebugImport(command, ci);
	}
}
