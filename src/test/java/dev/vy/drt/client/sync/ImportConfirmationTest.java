package dev.vy.drt.client.sync;

import static org.junit.jupiter.api.Assertions.*;

import java.util.concurrent.TimeUnit;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.HoverEvent;
import org.junit.jupiter.api.Test;

class ImportConfirmationTest {
	private static final String ACCOUNT = "account";
	private static final String CODE = "DRT-" + "a".repeat(22);

	@Test
	void manualRepeatOrClickUsesTheSamePendingCommand() {
		for (String mode : new String[] {"override", "combine"}) {
			for (boolean click : new boolean[] {false, true}) {
				var pending = new ImportConfirmation();
				String command = "drt import " + CODE + " " + mode;
				var token = pending.submit(mode, CODE, command, ACCOUNT, 0);
				assertNotNull(token);
				long time = TimeUnit.SECONDS.toNanos(59);
				if (click) {
					var warning = ImportChat.warning(mode, token);
					var link = warning.getSiblings().get(3);
					assertEquals("Click here", link.getString());
					assertEquals(0x9CA8FF, warning.getSiblings().getFirst().getStyle().getColor().getValue());
					assertEquals(0xE5C07B, warning.getSiblings().get(1).getStyle().getColor().getValue());
					assertEquals(0xE5E7F0, warning.getSiblings().get(2).getStyle().getColor().getValue());
					assertEquals(0x9CA8FF, link.getStyle().getColor().getValue());
					assertEquals(0x78829D, warning.getSiblings().get(4).getStyle().getColor().getValue());
					assertTrue(link.getStyle().isUnderlined());
					var hover = assertInstanceOf(HoverEvent.ShowText.class, link.getStyle().getHoverEvent());
					assertEquals("Click to confirm import", hover.value().getString());
					var event = assertInstanceOf(ClickEvent.RunCommand.class, link.getStyle().getClickEvent());
					assertFalse(event.command().contains(CODE));
					String clickedToken = event.command().substring(1 + ImportChat.CONFIRM_COMMAND.length());
					assertEquals(command, pending.commandForLink(clickedToken, ACCOUNT, time));
				}
				assertNull(pending.submit(mode, CODE, command, ACCOUNT, time));
				assertNull(pending.commandForLink(token.toString(), ACCOUNT, time));
			}
		}
	}

	@Test
	void staleExpiredAndDisconnectedLinksCannotConfirm() {
		var pending = new ImportConfirmation();
		var first = pending.submit("combine", CODE, "first", ACCOUNT, 0);
		var second = pending.submit("override", CODE, "second", ACCOUNT, 1);
		assertNull(pending.commandForLink(first.toString(), ACCOUNT, 1));
		var third = pending.submit("override", "other", "third", ACCOUNT, 2);
		assertNull(pending.commandForLink(second.toString(), ACCOUNT, 2));
		assertNull(pending.commandForLink(third.toString(), "different", 2));
		long expired = 2 + TimeUnit.SECONDS.toNanos(60);
		assertNull(pending.commandForLink(third.toString(), ACCOUNT, expired));
		var renewed = pending.submit("override", "other", "third", ACCOUNT, expired);
		assertNotNull(renewed);
		assertNull(pending.commandForLink(third.toString(), ACCOUNT, expired));
		pending.clear();
		assertNull(pending.commandForLink(renewed.toString(), ACCOUNT, expired));
	}
}
