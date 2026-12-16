package dev.vy.drt.client.sync;

import dev.vy.drt.config.DrtTheme;
import java.util.UUID;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;

public final class ImportChat {
	public static final String CONFIRM_COMMAND = "drt confirm-import ";

	private ImportChat() {}

	private static int accent() {
		return DrtTheme.color("text.accent", 0xFF9CA8FF) & 0xFFFFFF;
	}

	private static MutableComponent prefix() {
		return Component.empty().append(Component.literal("[DRT] ").withColor(accent()));
	}

	static Component warning(String mode, UUID link) {
		String action = "override".equals(mode) ? "replace your local history with" : "merge your local history with";
		return prefix()
			.append(Component.literal("Warning: ").withColor(0xE5C07B))
			.append(Component.literal("This will " + action + " the imported runs. ")
				.withColor(DrtTheme.color("text.primary", 0xFFE5E7F0) & 0xFFFFFF))
			.append(Component.literal("Click here").withStyle(style -> style.withColor(accent()).withUnderlined(true)
				.withClickEvent(new ClickEvent.RunCommand("/" + CONFIRM_COMMAND + link))
				.withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to confirm import")))))
			.append(Component.literal(" or run again to confirm.").withColor(DrtTheme.color("text.muted", 0xFF78829D) & 0xFFFFFF));
	}

	static Component success(String text) {
		return prefix().append(Component.literal(text).withColor(0x8BCF9A));
	}

	public static Component error(String text) {
		return prefix().append(Component.literal(text).withColor(0xFF7A7A));
	}
}
