package dev.vy.drt.config;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class DrtConfig implements Cloneable {
	static DrtConfig decodeConfig(Gson gson, JsonObject root) {
		// A hand-edited position must never prevent unrelated history from loading.
		if (!CroesusPosition.valid(root.get("croesusOverlayPosition"))) root.remove("croesusOverlayPosition");
		return gson.fromJson(root, DrtConfig.class);
	}

	/** HUD overlay visibility. Does not disable tracking or onboarding. */
	public boolean enabled = true;
	/** When false, skip run detection, loot capture, and loot windows. */
	public boolean trackingEnabled = true;
	/** Croesus chest overlay and slot highlights. */
	public boolean croesusOverlayEnabled = true;
	public CroesusPosition croesusOverlayPosition = CroesusPosition.DEFAULT;
	/** Replaces Wood-Bedrock reward chest inventories with DRT's fancy reward panel. Default off. */
	public boolean fancyMenuEnabled = false;
	/** When false, essence items contribute 0 to profit calculations. */
	public boolean essenceCountsTowardProfit = true;
	public int legacyRunsCompleted;
	/** An override is not a request to delete uploads absent from the replacement history. */
	public java.util.Set<String> debugRetainedIds = new java.util.HashSet<>();
	public Map<String, Integer> floorRunCounts = new LinkedHashMap<>();
	/** Lifetime accumulated run duration per floor, in milliseconds. */
	public Map<String, Long> floorRunTimeMs = new LinkedHashMap<>();
	public int hudX = 10;
	public int hudY = 10;
	public float hudScale = 1.0F;
	public String hudVisibilityMode = "DEFAULT";
	/** null until first load/migration; fresh installs become MODERN, existing configs LEGACY. */
	public String hudOverlayPreset = null;
	public String customOverlayLayout = null;
	public List<DungeonRunRecord> runHistory = new ArrayList<>();
	/** Idempotent committed run completions; floorRunCounts is the compatibility cache. */
	public List<DungeonRunCompletionRecord> runCompletions = new ArrayList<>();
	/** Offers received before their completion event, keyed by the stable run session id. */
	public Map<String, List<DungeonChestOffer>> pendingChestOffers = new LinkedHashMap<>();
	public int nextChestLogNumber = 1;
	/**
	 * HUD / loot floor filter. null or blank = All, {@code AUTO} = follow last run,
	 * otherwise a {@link DungeonFloor} name (F1-K5).
	 */
	public String selectedFloor = null;
	/** -1 uses the live market; nonnegative values are explicit user overrides. */
	public int witherEssenceValuePer = -1;
	public int undeadEssenceValuePer = -1;
	public boolean pricingV2EssenceSettings = true;
	public boolean onboardingComplete = false;
	public String kuudraFaction = "MAGE";
	/** Last Mage/Barbarian reputation read from tab (Crimson Isle). Used for emissary key coin discounts. */
	public int kuudraReputation = 0;
	public boolean kuudraReputationKnown = false;
	/** Key costs read from the faction shop, keyed by tier (K1-K5). Preferred over the recipe estimate. */
	public Map<String, KuudraKeyShopCost> kuudraKeyShopCosts = new LinkedHashMap<>();
	/** Extra Crimson Essence percent from attribute shards, on top of the Kuudra pet. */
	public int crimsonEssenceBonusPercent = 0;
	public boolean kuudraPetEnabled = false;
	public String kuudraPetRarity = "LEGENDARY";
	public int kuudraPetLevel = 100;
	public boolean forceSalvageArmor = false;
	public boolean forceSalvageWands = false;
	public boolean forceSalvageEquipment = false;
	public boolean coolForgedEnabled = false;
	public int coolForgedLevel = 1;
	public String bazaarPriceMode = "INSTANT";
	/** Uploads completed runs and opened chests to api.vyriv.dev. On by default; a stored choice always wins. */
	public boolean statsSyncEnabled = true;
	/** When stats sync was last turned on; older records only upload through an explicit history import. */
	public long statsSyncSinceEpochMillis = 0L;
	/** Selected theme name for the future theme engine. Custom themes are discovery-only for now. */
	public String selectedTheme = "Default";

	/**
	 * A config without a stored sync choice gets the default (on) and syncs from the moment it is
	 * loaded, so history saved before that only uploads through an explicit import.
	 *
	 * @return true when the boundary was set and the config needs saving
	 */
	public boolean startStatsSyncBoundary(long nowMillis) {
		if (!statsSyncEnabled || statsSyncSinceEpochMillis > 0L) return false;
		statsSyncSinceEpochMillis = nowMillis;
		return true;
	}
	/** The writer must never read mutable collections owned by the game. */
	DrtConfig snapshot() {
		try {
			DrtConfig copy = (DrtConfig) super.clone();
			copy.debugRetainedIds = new java.util.HashSet<>(debugRetainedIds);
			copy.floorRunCounts = new LinkedHashMap<>(floorRunCounts);
			copy.floorRunTimeMs = new LinkedHashMap<>(floorRunTimeMs);
			copy.runHistory = runHistory.stream().map(DungeonRunRecord::copy).toList();
			copy.runCompletions = runCompletions.stream().map(DungeonRunCompletionRecord::copy).toList();
			copy.pendingChestOffers = new LinkedHashMap<>();
			pendingChestOffers.forEach((id, offers) -> copy.pendingChestOffers.put(id, offers.stream().map(DungeonChestOffer::copy).toList()));
			copy.kuudraKeyShopCosts = new LinkedHashMap<>();
			if (kuudraKeyShopCosts != null) kuudraKeyShopCosts.forEach((tier, original) -> {
				if (original == null) return;
				KuudraKeyShopCost cost = new KuudraKeyShopCost();
				cost.coins = original.coins;
				cost.seenAtMillis = original.seenAtMillis;
				cost.materials = original.materials == null ? null : new LinkedHashMap<>(original.materials);
				copy.kuudraKeyShopCosts.put(tier, cost);
			});
			return copy;
		} catch (CloneNotSupportedException impossible) {
			throw new AssertionError(impossible);
		}
	}
}
