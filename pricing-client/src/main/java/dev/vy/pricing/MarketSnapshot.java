package dev.vy.pricing;

import java.util.Map;
import java.util.Set;
import java.util.Locale;

/** Immutable, price-only view published by the background pricing worker. */
public record MarketSnapshot(long revision, Map<String, Bazaar> bazaar, Map<String, Auction> auction,
                             Map<String, Valuation> valuations, Map<String, String> aliases,
                             Map<String, String> bookAliases, Map<String, Freshness> freshness,
                             Map<String, String> defaultColors) {
    public enum State { AVAILABLE, STALE, UNAVAILABLE }

    public record Freshness(long observedAt, Long staleAfterMs) {
        public State state(long now) {
            if (observedAt <= 0) return State.UNAVAILABLE;
            return staleAfterMs != null && now - observedAt > staleAfterMs ? State.STALE : State.AVAILABLE;
        }
    }

    public record Bazaar(Double bid, Double ask, Double sell64, Double buy64, Long bidDepth, Long askDepth,
                         Long weeklySellVolume, Long weeklyBuyVolume) {}

    public record BazaarDepth(Double sell64, Double buy64, Long bidDepth, Long askDepth,
                              Long weeklySellVolume, Long weeklyBuyVolume, long observedAt) {}

    public record Auction(Double lowestBin, Double secondLowestBin, Double robustAsk, long listingCount) {}

    public record Valuation(Double saleMedian, long saleCount, long acceptedCount, long lastSaleAt,
                            String confidence, long sampleCount) {
        public Double reliableMedian() {
            if (saleMedian == null || lastSaleAt <= 0 || System.currentTimeMillis() - lastSaleAt > 7L * 86400000) return null;
            return "high".equals(confidence) || "medium".equals(confidence) ? saleMedian : null;
        }
    }

    public record Quote(Double value, State state, String source, long observedAt) {
        public Double available() { return state == State.AVAILABLE ? value : null; }
    }

    public MarketSnapshot {
        bazaar = Map.copyOf(bazaar);
        auction = Map.copyOf(auction);
        valuations = Map.copyOf(valuations);
        aliases = Map.copyOf(aliases);
        bookAliases = Map.copyOf(bookAliases);
        freshness = Map.copyOf(freshness);
        defaultColors = Map.copyOf(defaultColors);
    }

    public MarketSnapshot(long revision, Map<String, Bazaar> bazaar, Map<String, Auction> auction,
                          Map<String, Valuation> valuations, Map<String, String> aliases, Map<String, String> bookAliases,
                          Map<String, Freshness> freshness) {
        this(revision, bazaar, auction, valuations, aliases, bookAliases, freshness, Map.of());
    }

    public static MarketSnapshot empty() {
        return new MarketSnapshot(0, Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of());
    }

    public State state(String dataset) {
        Freshness age = freshness.get(dataset);
        return age == null ? State.UNAVAILABLE : age.state(System.currentTimeMillis());
    }

    public long observedAt(String dataset) {
        Freshness age = freshness.get(dataset);
        return age == null ? 0 : age.observedAt();
    }

    public String canonical(String key) {
        if (key == null) return "";
        String id = key.trim().toUpperCase(Locale.ROOT);
        int hashSeparator = id.lastIndexOf('~');
        if (hashSeparator >= 0 && id.substring(hashSeparator + 1).matches("[A-F0-9]{24}")) {
            id = id.substring(0, hashSeparator + 1) + id.substring(hashSeparator + 1).toLowerCase(Locale.ROOT);
        }
        if (id.startsWith("RUNE_") && id.matches("RUNE_.+_\\d+")) {
            int split = id.lastIndexOf('_');
            id = "RUNE-" + id.substring(5, split) + "-" + id.substring(split + 1);
        }
        if (id.startsWith("ENCHANTMENT_")) {
            int split = id.lastIndexOf('_');
            if (split > 12) {
                String enchant = id.substring(12, split);
                id = "ENCHANTMENT_" + bookAliases.getOrDefault(enchant, enchant) + id.substring(split);
            }
        }
        id = aliases.getOrDefault(id, id);
        // Legacy display-derived ids can omit Ultimate. Resolve only against actual
        // dataset identities, and never override a distinct regular enchantment.
        if (id.startsWith("ENCHANTMENT_") && !id.startsWith("ENCHANTMENT_ULTIMATE_") && !containsIdentity(id)) {
            String ultimate = "ENCHANTMENT_ULTIMATE_" + id.substring(12);
            if (containsIdentity(ultimate)) return ultimate;
        }
        return id;
    }

    private boolean containsIdentity(String id) {
        return bazaar.containsKey(id) || auction.containsKey(id) || valuations.containsKey(id);
    }

    public String bazaarId(String key) {
        String id = canonical(key);
        String mapped = ShardMappings.bazaarId(id);
        return bazaar.containsKey(mapped) ? mapped : id;
    }
    public Bazaar bazaar(String key) { return bazaar.get(bazaarId(key)); }
    public Auction cleanAuction(String key) { return auction.get(canonical(key)); }
    public Valuation cleanValuation(String key) { return valuations.get(canonical(key)); }

    public Auction marketAuction(String key) {
        String id = canonical(key);
        return auction.getOrDefault(id + "~ANY", auction.get(id));
    }

    public Valuation marketValuation(String key) {
        String id = canonical(key);
        return valuations.getOrDefault(id + "~ANY", valuations.get(id));
    }

    public Set<String> marketIds() {
        return auction.keySet();
    }

    public Quote baseQuote(String key) {
        Bazaar b = bazaar(key);
        if (b != null) return quote(b.ask(), "bazaar");
        Valuation sale = cleanValuation(key);
        if (sale != null && state("valuation") == State.AVAILABLE && sale.reliableMedian() != null) return quote(sale.reliableMedian(), "valuation");
        Auction ask = cleanAuction(key);
        if (ask != null) {
            Double candidate = ask.robustAsk() != null ? ask.robustAsk() : ask.lowestBin();
            Auction broader = marketAuction(key);
            // A thin clean market can contain an unusually expensive listing even when upgraded items cost less.
            if (candidate != null && ask.listingCount() < 3 && broader != null && broader.robustAsk() != null
                && candidate > 2 * broader.robustAsk()) return new Quote(null, State.UNAVAILABLE, "auction", observedAt("auction"));
            return quote(candidate, "auction");
        }
        return new Quote(null, State.UNAVAILABLE, "none", 0);
    }

    public Quote saleQuote(String key) {
        Bazaar b = bazaar(key);
        if (b != null) return quote(b.bid(), "bazaar");
        Valuation sale = marketValuation(key);
        if (sale != null && state("valuation") == State.AVAILABLE && sale.reliableMedian() != null) return quote(sale.reliableMedian(), "valuation");
        Auction ask = marketAuction(key);
        if (ask != null) return quote(ask.lowestBin(), "auction");
        return new Quote(null, State.UNAVAILABLE, "none", 0);
    }

    public Quote quote(Double value, String dataset) {
        return new Quote(value, value == null ? State.UNAVAILABLE : state(dataset), dataset, observedAt(dataset));
    }
}
