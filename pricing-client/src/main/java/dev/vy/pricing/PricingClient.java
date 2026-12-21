package dev.vy.pricing;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** One bundled library instance per Fabric classloader. All IO and JSON work runs on its worker. */
public final class PricingClient implements AutoCloseable {
    private static final List<String> CORE = List.of("catalog", "bazaar", "auction", "valuation");
    private static final Gson JSON = new GsonBuilder().disableHtmlEscaping().serializeNulls().create();
    private static final int MAX_BODY_BYTES = 12 * 1024 * 1024;
    private static final long DEMAND_MS = 120_000;
    private static final long POLL_MS = 300_000;
    private static final long SPECIALIZED_TTL_MS = 120_000;
    private static final System.Logger LOGGER = System.getLogger("VyrivPricing");
    private static final Set<String> NON_VALUATION_ATTRIBUTES = Set.of("id", "uuid", "timestamp", "originTag", "origin_tag",
        "spawned_for", "bossId", "boss_id", "interaction", "uid", "item_uuid", "boss_tier", "drill_fuel", "compact_blocks");

    private static class Shared {
        private static final PricingClient INSTANCE = createShared();
    }

    private static PricingClient createShared() {
        String endpoint = System.getProperty("vyriv.pricing.endpoint", "https://api.vyriv.dev/v2/prices/");
        URI uri = URI.create(endpoint.endsWith("/") ? endpoint : endpoint + "/");
        Path cache = Path.of(System.getProperty("vyriv.pricing.cache", Path.of(System.getProperty("user.home"), ".vyriv", "pricing-v2").toString()));
        return new PricingClient(uri, cache.resolve(digest(uri.toString()).substring(0, 16)), POLL_MS);
    }

    public static PricingClient shared() { return Shared.INSTANCE; }

    private final URI endpoint;
    private final Path cacheDirectory;
    private final long pollMs;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "Vyriv-Pricing");
        thread.setDaemon(true);
        return thread;
    });
    private final List<Consumer<MarketSnapshot>> listeners = new CopyOnWriteArrayList<>();
    private final List<Runnable> specializedListeners = new CopyOnWriteArrayList<>();
    private final Map<String, Consumer<String>> restrictionHandlers = new ConcurrentHashMap<>();
    private final AtomicBoolean queued = new AtomicBoolean();
    private final AtomicBoolean started = new AtomicBoolean();
    private final Map<String, Dataset> datasets = new LinkedHashMap<>();
    private final Map<String, Specialized> specialized = new ConcurrentHashMap<>();
    private final Map<String, Long> wantedVariants = new ConcurrentHashMap<>();
    private volatile MarketSnapshot snapshot = MarketSnapshot.empty();
    private volatile long demandUntil;
    private volatile long nextAttempt;
    private volatile long nextVariantAttempt;
    private volatile String agent = "VyrivPricing/2.0.4";
    private long lastManifestAt;
    private String manifestEtag;
    private JsonObject manifest;
    private long loadedFileTime = -1;
    private int failures;

    private record Dataset(String version, long observedAt, Long staleAfter, JsonObject rows) {}
    private record Reply(int status, String etag, JsonObject body) {}
    public record Specialized(MarketSnapshot.Auction auction, MarketSnapshot.Valuation valuation,
                              MarketSnapshot.BazaarDepth bazaarDepth, long auctionObservedAt, long valuationObservedAt, long expiresAt) {}

    public PricingClient(URI endpoint, Path cacheDirectory, long pollMs) {
        this.endpoint = endpoint;
        this.cacheDirectory = cacheDirectory;
        this.pollMs = pollMs;
    }

    public void watch(String userAgent, Consumer<MarketSnapshot> listener) {
        watch(userAgent, listener, null);
    }

    public void watch(String userAgent, Consumer<MarketSnapshot> listener, Consumer<String> restrictionHandler) {
        listeners.add(listener);
        if (userAgent != null && restrictionHandler != null) restrictionHandlers.put(userAgent, restrictionHandler);
        startWorker();
        worker.execute(() -> listener.accept(snapshot));
    }

    public void watchSpecialized(Runnable listener) { specializedListeners.add(listener); }

    public MarketSnapshot snapshot(String userAgent) {
        touch(userAgent);
        return snapshot;
    }

    public MarketSnapshot peek() { return snapshot; }

    public void touch(String userAgent) {
        agent = userAgent == null || userAgent.isBlank() ? "VyrivPricing/2.0.4" : userAgent;
        demandUntil = System.currentTimeMillis() + DEMAND_MS;
        startWorker();
        if (System.currentTimeMillis() >= nextAttempt && queued.compareAndSet(false, true)) {
            worker.execute(() -> { try { tick(); } finally { queued.set(false); } });
        }
    }

    private void startWorker() {
        if (started.compareAndSet(false, true)) worker.scheduleWithFixedDelay(this::tick, 0, 10, TimeUnit.SECONDS);
    }

    /** Non-blocking lookup. Missing specialized variants are batched by the same background worker. */
    public Specialized specialized(String key, String userAgent) {
        touch(userAgent);
        String id = snapshot.canonical(key);
        long now = System.currentTimeMillis();
        Specialized result = specialized.get(id);
        if (result != null && result.expiresAt() > now) return result;
        if (!id.isBlank() && id.length() <= 120 && wantedVariants.size() < 512) wantedVariants.put(id, now);
        return null;
    }

    private void tick() {
        long now = System.currentTimeMillis();
        if (now > demandUntil) return;
        if (now >= nextAttempt) {
            try {
                refresh();
                failures = 0;
                nextAttempt = System.currentTimeMillis() + pollMs + jitter(pollMs / 10);
            } catch (Exception error) {
                failures = Math.min(6, failures + 1);
                long backoff = Math.min(pollMs, 5000L << failures);
                if (error instanceof RetryException retry) backoff = Math.max(backoff, retry.delayMs);
                nextAttempt = System.currentTimeMillis() + backoff + jitter(backoff / 5);
                LOGGER.log(System.Logger.Level.WARNING, "Pricing refresh failed: " + error.getMessage());
            }
        }
        if (now >= nextVariantAttempt && !wantedVariants.isEmpty()) {
            try { refreshVariants(); } catch (Exception error) {
                nextVariantAttempt = System.currentTimeMillis() + 30_000;
            }
        }
    }

    private static long jitter(long bound) { return bound <= 0 ? 0 : ThreadLocalRandom.current().nextLong(bound + 1); }

    void refresh() throws Exception {
        Files.createDirectories(cacheDirectory);
        try (FileChannel channel = FileChannel.open(cacheDirectory.resolve("refresh.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
            FileLock lock;
            try { lock = channel.tryLock(); } catch (OverlappingFileLockException busy) { lock = null; }
            if (lock == null) {
                readCache();
                throw new RetryException("Shared cache refresh in progress", 2000);
            }
            try (FileLock acquired = lock) {
                readCache();
                if (System.currentTimeMillis() - lastManifestAt < pollMs && !datasets.isEmpty()) return;
                Reply response = request("manifest", manifestEtag);
                JsonObject nextManifest = response.status() == 304 ? manifest : response.body();
                if (nextManifest == null || number(nextManifest, "schema") != 2 || !nextManifest.has("datasets")) throw new IOException("Invalid pricing manifest");
                JsonObject descriptions = nextManifest.getAsJsonObject("datasets");
                for (String name : CORE) {
                    try {
                        refreshDataset(name, descriptions.getAsJsonObject(name));
                    } catch (InterruptedException interrupted) {
                        throw interrupted;
                    } catch (Exception error) {
                        // Keep this dataset's verified rows and original observation time.
                        LOGGER.log(System.Logger.Level.WARNING, "Pricing dataset " + name + " refresh failed: " + error.getMessage());
                    }
                }
                if (datasets.isEmpty()) throw new IOException("Pricing datasets unavailable");
                commit(datasets, nextManifest, response.status() == 304 ? manifestEtag : response.etag(), System.currentTimeMillis());
            }
        }
    }

    private void refreshDataset(String name, JsonObject description) throws Exception {
        if (description == null) return;
        String version = nullableString(description, "version");
        if (version == null) return;
        if (!version.matches("[a-f0-9]{64}")) throw new IOException("Invalid pricing version");
        long observedAt = number(description, "observedAt");
        Long staleAfter = nullableLong(description, "staleAfterMs");
        if (observedAt <= 0 || (staleAfter != null && staleAfter < 0)) throw new IOException("Invalid pricing freshness");
        Dataset old = datasets.get(name);
        if (old != null && observedAt < old.observedAt()) return;
        JsonObject rows = old != null && old.version().equals(version) ? old.rows() : download(name, version, old);
        Dataset next = new Dataset(version, observedAt, staleAfter, rows);
        if (!next.equals(old)) {
            datasets.put(name, next);
            publish();
        }
    }

    private JsonObject download(String name, String version, Dataset old) throws Exception {
        if (old != null) {
            try {
                Reply update = request("delta/" + name + "/" + old.version() + "/" + version, null);
                if (update.status() == 200) {
                    JsonObject result = applyDelta(name, old.version(), version, old.rows(), update.body());
                    validateDataset(name, version, result);
                    return result;
                }
            } catch (RetryException throttledOrUnavailable) {
                // Do not immediately retry the same origin after an explicit HTTP backoff.
                throw throttledOrUnavailable;
            } catch (InterruptedException interrupted) {
                throw interrupted;
            } catch (Exception invalid) {
                LOGGER.log(System.Logger.Level.DEBUG, "Pricing delta could not be verified; recovering full snapshot");
            }
        }
        Reply full = request("snapshot/" + name + "/" + version, null);
        if (full.status() != 200 || full.body() == null || !name.equals(nullableString(full.body(), "dataset"))
            || !version.equals(nullableString(full.body(), "version"))) throw new IOException("Pricing snapshot unavailable");
        JsonObject result = full.body().getAsJsonObject("rows");
        validateDataset(name, version, result);
        return result;
    }

    static JsonObject applyDelta(String dataset, String from, String to, JsonObject previous, JsonObject delta) {
        if (!dataset.equals(nullableString(delta, "dataset")) || !from.equals(nullableString(delta, "from"))
            || !to.equals(nullableString(delta, "version"))) throw new IllegalArgumentException("Wrong delta base or target");
        JsonObject result = previous.deepCopy();
        for (JsonElement id : delta.getAsJsonArray("remove")) result.remove(id.getAsString());
        for (var entry : delta.getAsJsonObject("upsert").entrySet()) result.add(entry.getKey(), entry.getValue());
        for (var entry : delta.getAsJsonObject("patch").entrySet()) {
            JsonArray changes = entry.getValue().getAsJsonArray();
            JsonArray row = result.getAsJsonArray(entry.getKey());
            if (row == null || changes.size() < 2 || row.size() > 30) throw new IllegalArgumentException("Invalid row patch");
            int mask = changes.get(0).getAsInt();
            if (mask <= 0 || (mask >>> row.size()) != 0 || Integer.bitCount(mask) != changes.size() - 1) throw new IllegalArgumentException("Invalid patch mask");
            int index = 1;
            for (int field = 0; field < row.size(); field++) if ((mask & (1 << field)) != 0) row.set(field, changes.get(index++));
        }
        return result;
    }

    static void validate(String dataset, String version, JsonObject rows) {
        if (rows == null || !version.equals(version(dataset, rows))) throw new IllegalArgumentException("Pricing snapshot checksum mismatch");
    }

    private static void validateDataset(String name, String version, JsonObject rows) {
        validate(name, version, rows);
        switch (name) {
            case "catalog" -> {
                strings(rows.getAsJsonObject("aliases"));
                strings(rows.getAsJsonObject("bookAliases"));
                strings(rows.getAsJsonObject("defaultColors"));
            }
            case "bazaar" -> rows.entrySet().forEach(e -> bazaar(e.getValue().getAsJsonArray()));
            case "auction" -> rows.entrySet().forEach(e -> auction(e.getValue().getAsJsonArray()));
            case "valuation" -> rows.entrySet().forEach(e -> valuation(e.getValue().getAsJsonArray()));
            default -> throw new IllegalArgumentException("Unknown pricing dataset");
        }
    }

    static String version(String dataset, JsonObject rows) {
        JsonArray input = new JsonArray();
        input.add(dataset);
        input.add(sorted(rows));
        return digest(JSON.toJson(input));
    }

    private static JsonElement sorted(JsonElement element) {
        if (element.isJsonObject()) {
            JsonObject result = new JsonObject();
            new TreeMap<>(element.getAsJsonObject().asMap()).forEach((key, value) -> result.add(key, sorted(value)));
            return result;
        }
        if (element.isJsonArray()) {
            JsonArray result = new JsonArray();
            element.getAsJsonArray().forEach(value -> result.add(sorted(value)));
            return result;
        }
        return element;
    }

    private static String digest(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception impossible) { throw new IllegalStateException(impossible); }
    }

    private void readCache() throws IOException {
        Path path = cacheDirectory.resolve("snapshot.json.gz");
        if (!Files.isRegularFile(path)) return;
        long modified = Files.getLastModifiedTime(path).toMillis();
        if (modified == loadedFileTime) return;
        try (InputStream stream = new GZIPInputStream(Files.newInputStream(path))) {
            JsonObject data = parse(stream);
            Map<String, Dataset> restored = new LinkedHashMap<>();
            for (var entry : data.getAsJsonObject("datasets").entrySet()) {
                JsonObject value = entry.getValue().getAsJsonObject();
                String version = nullableString(value, "version");
                JsonObject rows = value.getAsJsonObject("rows");
                validateDataset(entry.getKey(), version, rows);
                restored.put(entry.getKey(), new Dataset(version, number(value, "observedAt"), nullableLong(value, "staleAfterMs"), rows));
            }
            datasets.clear();
            datasets.putAll(restored);
            manifest = data.getAsJsonObject("manifest");
            manifestEtag = nullableString(data, "etag");
            lastManifestAt = Math.min(System.currentTimeMillis(), number(data, "lastManifestAt"));
            loadedFileTime = modified;
            publish();
        } catch (RuntimeException | IOException invalid) {
            loadedFileTime = modified;
            LOGGER.log(System.Logger.Level.WARNING, "Ignoring invalid local pricing cache");
        }
    }

    private void commit(Map<String, Dataset> next, JsonObject nextManifest, String etag, long time) throws IOException {
        JsonObject data = new JsonObject();
        data.add("manifest", nextManifest);
        data.addProperty("etag", etag);
        data.addProperty("lastManifestAt", time);
        JsonObject saved = new JsonObject();
        next.forEach((name, dataset) -> {
            JsonObject value = new JsonObject();
            value.addProperty("version", dataset.version());
            value.addProperty("observedAt", dataset.observedAt());
            value.addProperty("staleAfterMs", dataset.staleAfter());
            value.add("rows", dataset.rows());
            saved.add(name, value);
        });
        data.add("datasets", saved);
        Path path = cacheDirectory.resolve("snapshot.json.gz");
        Path temporary = Files.createTempFile(cacheDirectory, "snapshot-", ".tmp");
        try {
            try (GZIPOutputStream stream = new GZIPOutputStream(Files.newOutputStream(temporary))) { stream.write(JSON.toJson(data).getBytes(StandardCharsets.UTF_8)); }
            try { Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException unsupported) { Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING); }
            loadedFileTime = Files.getLastModifiedTime(path).toMillis();
        } finally { Files.deleteIfExists(temporary); }
        manifest = nextManifest;
        manifestEtag = etag;
        lastManifestAt = time;
    }

    private void publish() {
        Map<String, MarketSnapshot.Bazaar> bazaar = new HashMap<>();
        Map<String, MarketSnapshot.Auction> auction = new HashMap<>();
        Map<String, MarketSnapshot.Valuation> valuations = new HashMap<>();
        Map<String, MarketSnapshot.Freshness> freshness = new HashMap<>();
        datasets.forEach((name, dataset) -> {
            freshness.put(name, new MarketSnapshot.Freshness(dataset.observedAt(), dataset.staleAfter()));
            if (name.equals("catalog")) return;
            dataset.rows().entrySet().forEach(entry -> {
                JsonArray row = entry.getValue().getAsJsonArray();
                switch (name) {
                    case "bazaar" -> bazaar.put(entry.getKey(), bazaar(row));
                    case "auction" -> auction.put(entry.getKey(), auction(row));
                    case "valuation" -> valuations.put(entry.getKey(), valuation(row));
                    default -> { }
                }
            });
        });
        Dataset catalog = datasets.get("catalog");
        Map<String, String> aliases = catalog == null ? Map.of() : strings(catalog.rows().getAsJsonObject("aliases"));
        Map<String, String> bookAliases = catalog == null ? Map.of() : strings(catalog.rows().getAsJsonObject("bookAliases"));
        Map<String, String> colors = catalog == null ? Map.of() : strings(catalog.rows().getAsJsonObject("defaultColors"));
        MarketSnapshot next = new MarketSnapshot(snapshot.revision() + 1, bazaar, auction, valuations, aliases, bookAliases, freshness, colors);
        snapshot = next;
        for (Consumer<MarketSnapshot> listener : listeners) {
            try { listener.accept(next); } catch (RuntimeException error) { LOGGER.log(System.Logger.Level.WARNING, "Pricing listener failed", error); }
        }
    }

    private void refreshVariants() throws Exception {
        long now = System.currentTimeMillis();
        specialized.entrySet().removeIf(entry -> entry.getValue().expiresAt() <= now);
        List<String> ids = new ArrayList<>(wantedVariants.keySet()).stream().sorted().limit(64).toList();
        if (ids.isEmpty()) return;
        String query = URLEncoder.encode(String.join(",", ids), StandardCharsets.UTF_8);
        Reply response = request("items?ids=" + query, null);
        if (response.status() != 200) throw new IOException("Specialized pricing unavailable");
        JsonObject data = response.body().getAsJsonObject("datasets");
        boolean hasQuotes = false;
        for (String id : ids) {
            JsonObject auctions = data.getAsJsonObject("variants");
            JsonObject sales = data.getAsJsonObject("variantValuation");
            JsonObject bazaarDepth = data.getAsJsonObject("bazaarDepth");
            JsonArray ask = auctions == null ? null : auctions.getAsJsonObject("rows").getAsJsonArray(id);
            JsonArray sale = sales == null ? null : sales.getAsJsonObject("rows").getAsJsonArray(id);
            JsonArray depth = bazaarDepth == null ? null : bazaarDepth.getAsJsonObject("rows").getAsJsonArray(id);
            long auctionAt = auctions == null ? 0 : number(auctions, "observedAt");
            long saleAt = sales == null ? 0 : number(sales, "observedAt");
            MarketSnapshot.BazaarDepth liquidity = depth == null ? null : new MarketSnapshot.BazaarDepth(price(depth, 0), price(depth, 1), optionalInteger(depth, 2), optionalInteger(depth, 3), optionalInteger(depth, 4), optionalInteger(depth, 5), number(bazaarDepth, "observedAt"));
            specialized.put(id, new Specialized(ask == null ? null : auction(ask), sale == null ? null : valuation(sale), liquidity, auctionAt, saleAt, now + SPECIALIZED_TTL_MS));
            hasQuotes |= ask != null || sale != null || depth != null;
            wantedVariants.remove(id);
        }
        nextVariantAttempt = now + 5_000;
        if (hasQuotes) {
            for (Runnable listener : specializedListeners) {
                try { listener.run(); } catch (RuntimeException error) { LOGGER.log(System.Logger.Level.WARNING, "Specialized pricing listener failed", error); }
            }
        }
    }

    private Reply request(String path, String etag) throws Exception {
        String requestAgent = agent;
        HttpRequest.Builder builder = HttpRequest.newBuilder(endpoint.resolve(path)).timeout(Duration.ofSeconds(15))
            .header("Accept-Encoding", "gzip").header("Accept", "application/json").header("User-Agent", requestAgent).GET();
        if (etag != null) builder.header("If-None-Match", etag);
        var pending = http.sendAsync(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
        HttpResponse<byte[]> response;
        try { response = pending.get(15, TimeUnit.SECONDS); }
        catch (Exception error) { pending.cancel(true); throw error; }
        if (response.body().length > MAX_BODY_BYTES) throw new IOException("Pricing response exceeds size limit");
        try (InputStream body = new ByteArrayInputStream(response.body())) {
            if (response.statusCode() == 403) {
                Consumer<String> handler = restrictionHandlers.get(requestAgent);
                if (handler != null && response.body().length <= 8192) handler.accept(new String(response.body(), StandardCharsets.UTF_8));
                throw new RetryException("Pricing request forbidden", 300_000);
            }
            if (response.statusCode() == 429 || response.statusCode() == 503) {
                long retry = response.headers().firstValueAsLong("Retry-After").orElse(15);
                throw new RetryException("Pricing HTTP " + response.statusCode(), Math.min(900_000, retry * 1000));
            }
            if (response.statusCode() != 200) return new Reply(response.statusCode(), response.headers().firstValue("ETag").orElse(null), null);
            String encoding = response.headers().firstValue("Content-Encoding").orElse("identity");
            if (encoding.equalsIgnoreCase("gzip")) {
                try (GZIPInputStream decoded = new GZIPInputStream(body)) { return new Reply(200, response.headers().firstValue("ETag").orElse(null), parse(decoded)); }
            }
            if (!encoding.equalsIgnoreCase("identity")) throw new IOException("Unsupported pricing encoding");
            return new Reply(200, response.headers().firstValue("ETag").orElse(null), parse(body));
        }
    }

    private static JsonObject parse(InputStream input) throws IOException {
        byte[] bytes = input.readNBytes(MAX_BODY_BYTES + 1);
        if (bytes.length > MAX_BODY_BYTES) throw new IOException("Pricing response exceeds size limit");
        return JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static Map<String, String> strings(JsonObject object) {
        Map<String, String> map = new HashMap<>();
        if (object != null) object.entrySet().forEach(entry -> map.put(entry.getKey(), entry.getValue().getAsString()));
        return map;
    }

    private static String nullableString(JsonObject object, String key) {
        JsonElement value = object.get(key);
        return value == null || value.isJsonNull() ? null : value.getAsString();
    }

    private static Long nullableLong(JsonObject object, String key) {
        JsonElement value = object.get(key);
        return value == null || value.isJsonNull() ? null : value.getAsLong();
    }

    private static long number(JsonObject object, String key) {
        Long value = nullableLong(object, key);
        return value == null ? 0 : value;
    }

    private static Double price(JsonArray row, int index) {
        JsonElement element = index < row.size() ? row.get(index) : JsonNull.INSTANCE;
        if (element.isJsonNull()) return null;
        double value = element.getAsDouble();
        return Double.isFinite(value) && value >= 0 ? value : null;
    }

    private static Long optionalInteger(JsonArray row, int index) { return index >= row.size() || row.get(index).isJsonNull() ? null : row.get(index).getAsLong(); }
    private static long integer(JsonArray row, int index) { Long value = optionalInteger(row, index); return value == null ? 0 : value; }
    private static MarketSnapshot.Bazaar bazaar(JsonArray row) {
        return new MarketSnapshot.Bazaar(price(row, 0), price(row, 1), price(row, 2), price(row, 3),
            optionalInteger(row, 4), optionalInteger(row, 5), optionalInteger(row, 6), optionalInteger(row, 7));
    }
    private static MarketSnapshot.Auction auction(JsonArray row) { return new MarketSnapshot.Auction(price(row, 0), price(row, 1), price(row, 2), integer(row, 3)); }
    private static MarketSnapshot.Valuation valuation(JsonArray row) { return new MarketSnapshot.Valuation(price(row, 0), integer(row, 1), integer(row, 2), integer(row, 3), row.get(4).getAsString(), integer(row, 5)); }

    public static String variantKey(String base, JsonObject properties) {
        return base + "~" + digest(JSON.toJson(sorted(properties))).substring(0, 24);
    }

    public static String equipmentVariant(String base, JsonObject attributes) {
        return equipmentVariant(base, attributes, null);
    }

    public static String equipmentVariant(String base, JsonObject attributes, String defaultColor) {
        JsonObject properties = new JsonObject();
        JsonElement color = attributes.get("color");
        boolean ordinaryColor = defaultColor != null && color != null && color.isJsonPrimitive()
            && defaultColor.replace(',', ':').equals(color.getAsString().replace(',', ':'));
        attributes.entrySet().forEach(entry -> {
            if (!NON_VALUATION_ATTRIBUTES.contains(entry.getKey()) && !(ordinaryColor && (entry.getKey().equals("color") || entry.getKey().equals("cc")))
                && meaningful(entry.getValue())) properties.add(entry.getKey(), entry.getValue());
        });
        return properties.size() == 0 ? base : variantKey(base, properties);
    }

    private static boolean meaningful(JsonElement value) {
        if (value == null || value.isJsonNull()) return false;
        if (value.isJsonArray()) {
            for (JsonElement child : value.getAsJsonArray()) if (meaningful(child)) return true;
            return false;
        }
        if (value.isJsonObject()) return value.getAsJsonObject().entrySet().stream().anyMatch(entry -> meaningful(entry.getValue()));
        var primitive = value.getAsJsonPrimitive();
        if (primitive.isBoolean()) return primitive.getAsBoolean();
        if (primitive.isNumber()) return primitive.getAsDouble() != 0;
        return !primitive.getAsString().isEmpty();
    }

    private static final class RetryException extends IOException {
        final long delayMs;
        RetryException(String message, long delayMs) { super(message); this.delayMs = delayMs; }
    }

    @Override public void close() {
        worker.shutdown();
        try {
            if (!worker.awaitTermination(5, TimeUnit.SECONDS)) worker.shutdownNow();
        } catch (InterruptedException interrupted) {
            worker.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
