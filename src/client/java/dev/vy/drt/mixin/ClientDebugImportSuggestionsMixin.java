package dev.vy.drt.mixin;

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import dev.vy.drt.client.DrtClient;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.multiplayer.ClientSuggestionProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ClientSuggestionProvider.class)
abstract class ClientDebugImportSuggestionsMixin {
	@Inject(method = "customSuggestion", at = @At("HEAD"), cancellable = true)
	private void drt$keepImportSuggestionsLocal(CommandContext<?> context,
		CallbackInfoReturnable<CompletableFuture<Suggestions>> cir) {
		if (DrtClient.isLocalImportCommand(context.getInput())) cir.setReturnValue(Suggestions.empty());
	}
}
