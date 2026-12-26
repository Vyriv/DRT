package dev.vy.drt.tracking;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Evidence from one container revision. Prices and pending loot cannot identify a screen. */
public final class RewardMenu {
	public enum Kind { NONE, RUNS, OFFERS, PREVIEW, OPENED }

	public record View(Kind kind, String title, String tier, boolean browsing, int openSlot) {
		public static final View NONE = new View(Kind.NONE, "", null, false, -1);

		public boolean chest() {
			return kind == Kind.PREVIEW || kind == Kind.OPENED;
		}

		public boolean fancy(boolean enabled) {
			return enabled && browsing && chest() && !tier.equals("FREE CHEST") && !tier.equals("PAID CHEST");
		}

		public boolean profit(boolean enabled) {
			return enabled && kind == Kind.OFFERS
				&& (RewardMenuTitles.isCatacombsRewardMenu(title) || RewardMenuTitles.isBrowser(title));
		}

		private boolean acceptsAutoOpen(String expectedTier, String sourceTitle) {
			return kind == Kind.PREVIEW && openSlot >= 0 && tier.equals(expectedTier)
				&& (title.equals(sourceTitle) || tier.equals(RewardMenuTitles.tier(title)));
		}
	}

	/** A right-click authorizes one transition, then only that preview's own revisions. */
	public record PendingOpen(String sourceTitle, String tier, boolean arrived) {
		public PendingOpen follow(View next, boolean changedContainer) {
			if (!arrived && !changedContainer && next.kind == Kind.OFFERS && sourceTitle.equals(next.title)) return this;
			if (arrived && changedContainer) return null;
			if (!next.acceptsAutoOpen(tier, sourceTitle)) return null;
			return arrived ? this : new PendingOpen(sourceTitle, tier, true);
		}
	}

	private final String title;
	private final boolean browser;
	private final boolean run;
	private final String direct;
	private final Map<Integer, String> offers = new HashMap<>();
	private final Set<Integer> runs = new HashSet<>();
	private int openSlot = -1;
	private boolean back;
	private boolean close;
	private boolean loot;
	private boolean cost;
	private boolean populated;

	public RewardMenu(String title, boolean kuudraRewards) {
		this.title = title;
		browser = RewardMenuTitles.isBrowser(title);
		run = RewardMenuTitles.isRun(title) || kuudraRewards;
		direct = RewardMenuTitles.tier(title);
	}

	public boolean candidate() {
		return browser || run || direct != null;
	}

	public boolean hasOffers() {
		return !offers.isEmpty();
	}

	public boolean populated() {
		return populated;
	}

	public boolean runAt(int slot) {
		return runs.contains(slot);
	}

	public String offerAt(int slot) {
		return offers.get(slot);
	}

	public static boolean openButton(String name) {
		return name.equals("OPEN REWARD CHEST") || name.equals("OPEN REWARD CHEST!")
			|| name.equals("CLICK TO OPEN REWARD CHEST!");
	}

	public void inspect(int slot, boolean serverOwned, String name, List<String> lore, boolean rewardItem) {
		if (!serverOwned) return;
		populated = true;
		if (browser && (RewardMenuTitles.isRun(name) || lore.stream().anyMatch(RewardMenuTitles::isRun))
				&& lore.stream().anyMatch(RewardMenu::runDetail)) {
			runs.add(slot);
			return;
		}
		String tier = RewardMenuTitles.tier(name);
		if ((browser || run) && tier != null && lore.stream().anyMatch(RewardMenu::offerDetail)) {
			offers.put(slot, tier);
			return;
		}
		if (openButton(name)) {
			openSlot = slot;
			cost = lore.stream().anyMatch(RewardMenu::costLine);
		} else if (name.equals("GO BACK") && !rewardItem) back = true;
		else if (name.equals("CLOSE") && !rewardItem) close = true;
		else if (rewardItem) loot = true;
	}

	private static boolean runDetail(String line) {
		return line.startsWith("SCORE:") || line.startsWith("TIME:") || line.startsWith("PLAYERS")
			|| line.startsWith("COMPLETED:") || line.startsWith("OPENED CHEST")
			|| line.contains("CHESTS EXPIRE") || line.contains("CHESTS OPENED")
			|| line.startsWith("NO CHESTS OPENED") || line.startsWith("ALL CHESTS OPENED")
			|| line.startsWith("NO MORE CHESTS") || line.startsWith("CLICK TO VIEW");
	}

	private static boolean offerDetail(String line) {
		return line.equals("CONTENTS") || line.equals("CONTENTS:") || line.equals("ALREADY OPENED")
			|| line.equals("CHEST OPENED") || line.equals("CLICK TO VIEW CHEST!") || costLine(line);
	}

	private static boolean costLine(String line) {
		return line.equals("COST") || line.equals("COST:") || line.startsWith("CHEST COST:") || line.startsWith("COST: ");
	}

	/** Only a contiguous visit can supply a tier for a shared floor title. */
	public View identify(View previous, boolean hub, boolean live, String selectedTier) {
		if (browser && !runs.isEmpty()) return new View(Kind.RUNS, title, null, true, -1);
		if ((run || browser) && !offers.isEmpty()) {
			boolean browsing = browser || (!live && (hub || previous.kind == Kind.RUNS
				|| (previous.browsing && title.equals(previous.title))));
			return new View(Kind.OFFERS, title, null, browsing, -1);
		}
		if (!run && direct == null) return View.NONE;
		boolean fromList = previous.kind == Kind.OFFERS && (direct != null || title.equals(previous.title));
		boolean fromChest = previous.chest() && (direct != null ? direct.equals(previous.tier) : title.equals(previous.title));
		String tier = direct;
		if (tier == null && fromList) tier = RewardMenuTitles.tier(selectedTier);
		if (tier == null && fromChest) tier = previous.tier;
		if (tier == null) return View.NONE;

		boolean browsing = !live && ((previous.browsing && (fromList || fromChest)) || (hub && back));
		if (openSlot >= 0) {
			if (cost || back || (loot && (close || live))) {
				return new View(Kind.PREVIEW, title, tier, browsing, openSlot);
			}
			return View.NONE;
		}
		if (loot && (back || close) && (fromList || fromChest || live || hub)) {
			return new View(Kind.OPENED, title, tier, browsing, -1);
		}
		return View.NONE;
	}
}
