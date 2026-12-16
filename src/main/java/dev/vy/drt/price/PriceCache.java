package dev.vy.drt.price;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.vy.drt.DungeonRunTracker;
import dev.vy.drt.http.VyrivHttp;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class PriceCache {
	private static final URI PRICES_URI = URI.create("https://api.vyriv.dev/v1/prices");
	private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);
	private static final long REFRESH_MINUTES = 10L;
	private static final Pattern COFL_META_PRICE = Pattern.compile("<meta name=\"description\" content=\"[^\"]*?Price: ([0-9,]+) Coins", Pattern.CASE_INSENSITIVE);
	private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
		.connectTimeout(Duration.ofSeconds(5))
		.build();
	private static final ScheduledExecutorService EXECUTOR = Executors.newSingleThreadScheduledExecutor(runnable -> {
		Thread thread = new Thread(runnable, "DRT-PriceCache");
		thread.setDaemon(true);
		return thread;
	});

	private static volatile Map<String, Double> itemIdToPrice = Map.of();
	private static volatile Map<String, String> itemIdToSource = Map.of();
	private static volatile Map<String, AuctionPriceData> itemIdToAuctionData = Map.of();
	private static volatile Map<String, BazaarPriceData> itemIdToBazaarData = Map.of();
	private static volatile long revision;
	private static volatile List<SearchResult> searchIndex = List.of();
	private static volatile int searchIndexSourceSize = -1;

	private PriceCache() {
	}

	public static void start() {
		EXECUTOR.execute(PriceCache::refreshSafely);
		EXECUTOR.scheduleAtFixedRate(PriceCache::refreshSafely, REFRESH_MINUTES, REFRESH_MINUTES, TimeUnit.MINUTES);
	}

	public static PriceLookup get(String itemId) {
		if (itemId == null || itemId.isBlank()) return null;
		Double price = itemIdToPrice.get(itemId);
		if (price == null) return null;
		return new PriceLookup(itemId, price, itemIdToSource.getOrDefault(itemId, "unknown"));
	}

	public static boolean hasAuctionAndBazaarPrices() {
		return !itemIdToAuctionData.isEmpty() && !itemIdToBazaarData.isEmpty();
	}

	/** Changes whenever a complete price snapshot is replaced. UI caches use this instead of polling. */
	public static long revision() {
		return revision;
	}

	public static boolean containsItemId(String itemId) {
		return itemId != null && itemIdToPrice.containsKey(itemId);
	}

	public static AuctionPriceData getAuctionHouse(String itemId) {
		if (itemId == null || itemId.isBlank()) return null;
		return itemIdToAuctionData.get(itemId);
	}

	public static BazaarPriceData getBazaar(String itemId) {
		if (itemId == null || itemId.isBlank()) return null;
		return itemIdToBazaarData.get(itemId);
	}

	public static List<SearchResult> search(String query, int limit) {
		return searchIndexed(query, limit);
	}

	public static List<SearchResult> searchIndexed(String query, int limit) {
		ensureSearchIndex();
		if (searchIndex.isEmpty()) return List.of();

		String normalized = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
		if (normalized.isEmpty()) return List.of();

		List<SearchResult> results = new ArrayList<>();
		for (SearchResult entry : searchIndex) {
			String idLower = entry.itemId().toLowerCase(Locale.ROOT);
			String nameLower = entry.displayName().toLowerCase(Locale.ROOT);
			if (!idLower.contains(normalized) && !nameLower.contains(normalized)) continue;
			int rank = idLower.startsWith(normalized) || nameLower.startsWith(normalized) ? 0 : 1;
			results.add(new SearchResult(entry.itemId(), entry.displayName(), entry.price(), entry.source(), rank));
		}
		if (!normalized.isEmpty()) {
			results.sort(Comparator
				.comparingInt(SearchResult::rank)
				.thenComparing(SearchResult::displayName, String.CASE_INSENSITIVE_ORDER)
				.thenComparing(SearchResult::itemId));
		}
		if (results.size() > limit) return List.copyOf(results.subList(0, limit));
		return List.copyOf(results);
	}

	private static void ensureSearchIndex() {
		Map<String, Double> prices = itemIdToPrice;
		if (prices.isEmpty()) {
			searchIndex = List.of();
			searchIndexSourceSize = 0;
			return;
		}
		if (searchIndexSourceSize == prices.size() && !searchIndex.isEmpty()) return;

		List<SearchResult> built = new ArrayList<>(prices.size());
		for (Map.Entry<String, Double> entry : prices.entrySet()) {
			String itemId = entry.getKey();
			built.add(new SearchResult(
				itemId,
				prettyDisplayName(itemId),
				entry.getValue(),
				itemIdToSource.getOrDefault(itemId, "unknown"),
				0
			));
		}
		built.sort(Comparator.comparing(SearchResult::displayName, String.CASE_INSENSITIVE_ORDER));
		searchIndex = List.copyOf(built);
		searchIndexSourceSize = prices.size();
	}

	private static void invalidateSearchIndex() {
		searchIndex = List.of();
		searchIndexSourceSize = -1;
	}

	private static void refreshSafely() {
		try {
			refresh();
		} catch (Exception exception) {
			DungeonRunTracker.LOGGER.warn("[DRT] Failed to refresh Vyriv prices, keeping previous cache", exception);
		}
	}

	private static void refresh() throws IOException, InterruptedException {
		HttpRequest request = VyrivHttp.request(PRICES_URI)
			.timeout(REQUEST_TIMEOUT)
			.GET()
			.build();
		HttpResponse<String> response = HTTP_CLIENT.send(request, VyrivHttp.textBody());
		if (VyrivHttp.restrictionMessage(response.statusCode(), response.body()) != null) return;
		if (response.statusCode() < 200 || response.statusCode() >= 300) {
			throw new IOException("Unexpected price response status: " + response.statusCode());
		}

		JsonObject root = JsonParser.parseString(response.body()).getAsJsonObject();
		Map<String, Double> nextPrices = new ConcurrentHashMap<>();
		Map<String, String> nextSources = new ConcurrentHashMap<>();
		Map<String, AuctionPriceData> nextAuctionData = new ConcurrentHashMap<>();
		Map<String, BazaarPriceData> nextBazaarData = new ConcurrentHashMap<>();
		loadAuctionHouse(root.getAsJsonObject("auction_house"), nextPrices, nextSources, nextAuctionData);
		if (nextAuctionData.isEmpty() && !itemIdToAuctionData.isEmpty()) {
			DungeonRunTracker.LOGGER.warn("[DRT] Price response had no auction house entries, keeping previous auction prices");
			carryOverSection("auction_house", itemIdToAuctionData.keySet(), nextPrices, nextSources);
			nextAuctionData.putAll(itemIdToAuctionData);
		}
		loadBazaar(root.getAsJsonObject("bazaar"), nextPrices, nextSources, nextBazaarData);
		if (nextBazaarData.isEmpty() && !itemIdToBazaarData.isEmpty()) {
			DungeonRunTracker.LOGGER.warn("[DRT] Price response had no bazaar entries, keeping previous bazaar prices");
			carryOverSection("bazaar", itemIdToBazaarData.keySet(), nextPrices, nextSources);
			nextBazaarData.putAll(itemIdToBazaarData);
		}
		loadMasterSkullFallbacks(nextPrices, nextSources);
		loadCoflFallback("PET_SPIRIT", "PET_SPIRIT", nextPrices, nextSources);
		if (!nextPrices.isEmpty()) {
			itemIdToPrice = Map.copyOf(nextPrices);
			itemIdToSource = Map.copyOf(nextSources);
			itemIdToAuctionData = Map.copyOf(nextAuctionData);
			itemIdToBazaarData = Map.copyOf(nextBazaarData);
			revision++;
			invalidateSearchIndex();
			DungeonRunTracker.LOGGER.info("[DRT] Loaded {} Vyriv price entries", nextPrices.size());
		}
	}

	private static void carryOverSection(
		String source,
		Set<String> itemIds,
		Map<String, Double> prices,
		Map<String, String> sources
	) {
		Map<String, Double> previousPrices = itemIdToPrice;
		Map<String, String> previousSources = itemIdToSource;
		for (String itemId : itemIds) {
			if (prices.containsKey(itemId)) continue;
			if (!source.equals(previousSources.get(itemId))) continue;
			Double price = previousPrices.get(itemId);
			if (price == null) continue;
			prices.put(itemId, price);
			sources.put(itemId, source);
		}
	}

	private static void loadMasterSkullFallbacks(Map<String, Double> prices, Map<String, String> sources) {
		for (int tier = 1; tier <= 10; tier++) {
			String itemId = "MASTER_SKULL_TIER_" + tier;
			loadCoflFallback(itemId, itemId, prices, sources);
		}
	}

	private static void loadAuctionHouse(
		JsonObject section,
		Map<String, Double> prices,
		Map<String, String> sources,
		Map<String, AuctionPriceData> auctionData
	) {
		if (section == null) return;
		for (Map.Entry<String, JsonElement> entry : section.entrySet()) {
			if (!entry.getValue().isJsonObject()) continue;
			JsonObject priceObject = entry.getValue().getAsJsonObject();
			Double lbin = number(priceObject, "lbin");
			Double p3d = number(priceObject, "p3d");
			Double p7d = number(priceObject, "p7d");
			Double price = firstNumber(lbin, p3d, p7d);
			if (price == null) continue;
			prices.put(entry.getKey(), price);
			sources.put(entry.getKey(), "auction_house");
			auctionData.put(entry.getKey(), new AuctionPriceData(entry.getKey(), lbin, p3d, p7d));
		}
	}

	static void loadBazaar(
		JsonObject section,
		Map<String, Double> prices,
		Map<String, String> sources,
		Map<String, BazaarPriceData> bazaarData
	) {
		if (section == null) return;
		for (Map.Entry<String, JsonElement> entry : section.entrySet()) {
			if (!entry.getValue().isJsonObject()) continue;
			JsonObject priceObject = entry.getValue().getAsJsonObject();
			Double instantSell = number(priceObject, "is");
			Double sellOffer = number(priceObject, "ts");
			Double instantBuy = number(priceObject, "ib");
			Double buyOrder = number(priceObject, "tb");
			Double price = firstNumber(
				instantSell,
				sellOffer,
				instantBuy,
				buyOrder
			);
			if (price == null) continue;
			bazaarData.put(entry.getKey(), new BazaarPriceData(entry.getKey(), instantSell, sellOffer, instantBuy, buyOrder));
			if (!prices.containsKey(entry.getKey())) {
				prices.put(entry.getKey(), price);
				sources.put(entry.getKey(), "bazaar");
			}
		}
	}

	/** Reads a provider quote without treating zero or fractional coins as missing. */
	private static Double number(JsonObject object, String key) {
		JsonElement element = object.get(key);
		if (element == null || element.isJsonNull() || !element.isJsonPrimitive()) return null;
		try {
			double value;
			if (element.getAsJsonPrimitive().isNumber()) {
				value = element.getAsDouble();
			} else if (element.getAsJsonPrimitive().isString()) {
				String raw = element.getAsString();
				if (raw == null || raw.isBlank()) return null;
				value = Double.parseDouble(raw.trim().replace(",", ""));
			} else {
				return null;
			}
			if (Double.isFinite(value) && value >= 0.0D) return value;
		} catch (NumberFormatException ignored) {
			return null;
		}
		return null;
	}

	private static Double firstNumber(Double... values) {
		for (Double value : values) {
			if (value != null) return value;
		}
		return null;
	}

	private static void loadCoflFallback(String itemId, String coflTag, Map<String, Double> prices, Map<String, String> sources) {
		if (prices.containsKey(itemId)) return;
		try {
			Double price = fetchCoflItemPrice(coflTag);
			if (price == null || price <= 0.0D) return;
			prices.put(itemId, price);
			sources.put(itemId, "cofl_item_page");
		} catch (Exception exception) {
			DungeonRunTracker.LOGGER.debug("[DRT] Failed Cofl fallback price fetch for {}", itemId, exception);
		}
	}

	private static Double fetchCoflItemPrice(String tag) throws IOException, InterruptedException {
		HttpRequest request = HttpRequest.newBuilder(URI.create("https://sky.coflnet.com/item/" + tag))
			.timeout(REQUEST_TIMEOUT)
			.GET()
			.build();
		HttpResponse<String> response = HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
		if (response.statusCode() < 200 || response.statusCode() >= 300) return null;
		Matcher matcher = COFL_META_PRICE.matcher(response.body());
		if (!matcher.find()) return null;
		try {
			return Double.parseDouble(matcher.group(1).replace(",", ""));
		} catch (NumberFormatException ignored) {
			return null;
		}
	}

	private static String prettyDisplayName(String itemId) {
		if (itemId == null || itemId.isBlank()) return "Unknown";
		String lower = itemId.toLowerCase(Locale.ROOT).replace('_', ' ').replace('-', ' ');
		String[] parts = lower.split("\\s+");
		StringBuilder sb = new StringBuilder();
		for (String part : parts) {
			if (part.isEmpty()) continue;
			if (sb.length() > 0) sb.append(' ');
			sb.append(Character.toUpperCase(part.charAt(0)));
			if (part.length() > 1) sb.append(part.substring(1));
		}
		return sb.isEmpty() ? itemId : sb.toString();
	}

	private static String toDisplayName(String itemId) {
		return prettyDisplayName(itemId);
	}

	public record PriceLookup(String itemId, double price, String source) {
		public PriceLookup {
			Objects.requireNonNull(itemId, "itemId");
			Objects.requireNonNull(source, "source");
		}
	}

	public record SearchResult(String itemId, String displayName, double price, String source, int rank) {
	}

	public record AuctionPriceData(String itemId, Double lbin, Double p3d, Double p7d) {
		public AuctionPriceData {
			Objects.requireNonNull(itemId, "itemId");
		}
	}

	public record BazaarPriceData(String itemId, Double instantSell, Double sellOffer, Double instantBuy, Double buyOrder) {
		public BazaarPriceData {
			Objects.requireNonNull(itemId, "itemId");
		}
	}
}
