package dev.vy.drt.client.sync;

import java.util.concurrent.TimeUnit;
import java.util.UUID;

final class ImportConfirmation {
	private static final long WINDOW = TimeUnit.SECONDS.toNanos(60);
	private Pending pending;

	/** Returns the link for a new warning, or null when the matching repeat confirms. */
	UUID submit(String mode, String code, String command, String account, long now) {
		if (isCurrent(account, now) && pending.mode().equals(mode) && pending.code().equals(code)) {
			clear();
			return null;
		}
		UUID link = UUID.randomUUID();
		pending = new Pending(mode, code, command, account, now, link);
		return link;
	}

	String commandForLink(String link, String account, long now) {
		return isCurrent(account, now) && pending.link().toString().equals(link) ? pending.command() : null;
	}

	private boolean isCurrent(String account, long now) {
		return pending != null && pending.account().equals(account) && now - pending.startedAt() < WINDOW;
	}

	void clear() {
		pending = null;
	}

	private record Pending(String mode, String code, String command, String account, long startedAt, UUID link) {}
}
