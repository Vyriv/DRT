package dev.vy.drt.price;

import dev.vy.drt.http.VyrivHttp;
import dev.vy.pricing.MarketSnapshot;
import dev.vy.pricing.PricingClient;
import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

public final class PriceCache {
	private static final String AGENT = VyrivHttp.request(URI.create("https://api.vyriv.dev/"))
		.build().headers().firstValue("User-Agent").orElse("DRT/unknown");
	private static final PricingClient CLIENT = PricingClient.shared();
	private static final AtomicBoolean STARTED = new AtomicBoolean();
	private static volatile MarketSnapshot market = MarketSnapshot.empty();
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
		if (STARTED.compareAndSet(false, true)) CLIENT.watch(AGENT, PriceCache::install, body -> VyrivHttp.reportRestriction(403, body));
	}

	private static void demand() {
		if (STARTED.get()) CLIENT.touch(AGENT);
	}

	private static boolean fresh(String dataset) {
		return market.revision() == 0 || market.state(dataset) == MarketSnapshot.State.AVAILABLE;
	}

	public static synchronized PriceLookup get(String itemId) {
		demand();
		if (itemId == null || itemId.isBlank()) return null;
		String id = market.bazaarId(itemId);
		String source = itemIdToSource.getOrDefault(id, "unknown");
		if (market.revision() > 0 && source.equals("auction_house")) {
			AuctionPriceData row = getAuctionHouse(id);
			Double price = row == null ? null : row.lbin() == null ? row.saleMedian() : row.lbin();
			return price == null ? null : new PriceLookup(id, price, source);
		}
		if (source.equals("bazaar") && !fresh("bazaar") || source.equals("auction_house") && !fresh("auction") && !fresh("valuation")) return null;
		Double price = itemIdToPrice.get(id);
		return price == null ? null : new PriceLookup(id, price, source);
	}

	public static boolean hasAuctionAndBazaarPrices() {
		demand();
		return fresh("auction") && fresh("bazaar") && !itemIdToAuctionData.isEmpty() && !itemIdToBazaarData.isEmpty();
	}

	public static long revision() {
		demand();
		return revision;
	}

	public static boolean containsItemId(String itemId) { return get(itemId) != null; }

	public static synchronized AuctionPriceData getAuctionHouse(String itemId) {
		demand();
		if (itemId == null || itemId.isBlank()) return null;
		AuctionPriceData row = itemIdToAuctionData.get(market.canonical(itemId));
		if (row == null) return null;
		if (fresh("auction") && fresh("valuation")) return row;
		Double lbin = fresh("auction") ? row.lbin() : null;
		Double sale = fresh("valuation") ? row.saleMedian() : null;
		Double ask = fresh("auction") ? row.robustAsk() : null;
		return lbin == null && sale == null && ask == null ? null : new AuctionPriceData(row.itemId(), lbin, sale, ask);
	}

	public static synchronized BazaarPriceData getBazaar(String itemId) {
		demand();
		if (itemId == null || itemId.isBlank()) return null;
		return fresh("bazaar") ? itemIdToBazaarData.get(market.bazaarId(itemId)) : null;
	}

	public static boolean hasBazaarProduct(String itemId) {
		return itemId != null && itemIdToBazaarData.containsKey(market.bazaarId(itemId));
	}

	public static List<SearchResult> search(String query, int limit) {
		return searchIndexed(query, limit);
	}

	public static synchronized List<SearchResult> searchIndexed(String query, int limit) {
		demand();
		ensureSearchIndex();
		if (searchIndex.isEmpty()) return List.of();

		String normalized = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
		if (normalized.isEmpty()) return List.of();

		List<SearchResult> results = new ArrayList<>();
		for (SearchResult entry : searchIndex) {
			String idLower = entry.itemId().toLowerCase(Locale.ROOT);
			String nameLower = entry.displayName().toLowerCase(Locale.ROOT);
			if (!idLower.contains(normalized) && !nameLower.contains(normalized)) continue;
			PriceLookup quote = get(entry.itemId());
			if (quote == null) continue;
			int rank = idLower.startsWith(normalized) || nameLower.startsWith(normalized) ? 0 : 1;
			results.add(new SearchResult(entry.itemId(), entry.displayName(), quote.price(), quote.source(), rank));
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

	private static synchronized void install(MarketSnapshot snapshot) {
		Map<String, Double> prices = new HashMap<>();
		Map<String, String> sources = new HashMap<>();
		Map<String, AuctionPriceData> auction = new HashMap<>();
		Map<String, BazaarPriceData> bazaar = new HashMap<>();
		java.util.Set<String> ids = new java.util.HashSet<>();
		ids.addAll(snapshot.auction().keySet());
		ids.addAll(snapshot.valuations().keySet());
		for (String key : ids) {
			String id = key.endsWith("~ANY") ? key.substring(0, key.length() - 4) : key;
			MarketSnapshot.Auction ask = snapshot.marketAuction(id);
			MarketSnapshot.Valuation sale = snapshot.marketValuation(id);
			Double current = ask == null ? null : ask.lowestBin();
			Double robustAsk = ask == null ? null : ask.robustAsk();
			Double median = sale == null ? null : sale.reliableMedian();
			if (current == null && median == null) continue;
			auction.put(id, new AuctionPriceData(id, current, median, robustAsk));
			prices.put(id, current == null ? median : current);
			sources.put(id, "auction_house");
		}
		for (var entry : snapshot.bazaar().entrySet()) {
			String id = entry.getKey();
			MarketSnapshot.Bazaar row = entry.getValue();
			bazaar.put(id, new BazaarPriceData(id, row.bid(), row.ask(), row.ask(), row.bid()));
			if (row.bid() != null) {
				prices.put(id, row.bid());
				sources.put(id, "bazaar");
			}
		}
		market = snapshot;
		itemIdToPrice = Map.copyOf(prices);
		itemIdToSource = Map.copyOf(sources);
		itemIdToAuctionData = Map.copyOf(auction);
		itemIdToBazaarData = Map.copyOf(bazaar);
		revision++;
		invalidateSearchIndex();
		ensureSearchIndex();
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

	public record AuctionPriceData(String itemId, Double lbin, Double saleMedian, Double robustAsk) {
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
