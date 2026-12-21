package dev.vy.announcements;

import com.google.gson.*;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.network.chat.Component;

import java.net.http.HttpResponse;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/** The updater and cosmetics use JVM properties to coordinate installed Vyriv mods. */
public final class SharedAnnouncements {
    private static final String UPDATE_OWNER_PROPERTY = "vyaddons.updateChecker.v2";
    private static final String CLAIM_PROPERTY = "vyaddons.announcementHandler.v1";
    private static final List<String> MODS = List.of("betterpv", "drt");
    private static final Pattern NON_TEXT = Pattern.compile("[§\\p{Cc}\\p{Cf}\\p{Cs}\\p{Zl}\\p{Zp}]");
    private static final AtomicReference<Delivery> READY = new AtomicReference<>();
    private static final Set<String> seen = ConcurrentHashMap.newKeySet();
    private static final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "vyriv-announcements");
        thread.setDaemon(true);
        return thread;
    });
    private static volatile boolean polling;
    private static volatile long nextPollAt;
    private static String etag;
    private static int failures;
    private static Map<String, String> installed;
    private static boolean legacyBetterPv;
    private static Function<String, HttpResponse<String>> publicFetcher;
    private static Supplier<String> privateFetcher;
    private static Path registry;

    private SharedAnnouncements() {}

    static boolean claim(Properties properties, String self, Predicate<String> supportsAnnouncements) {
        String updaterOwner = properties.getProperty(UPDATE_OWNER_PROPERTY);
        if (updaterOwner != null && !self.equals(updaterOwner) && supportsAnnouncements.test(updaterOwner)) return false;
        // A released updater may own update notices without supporting shared announcements.
        return properties.putIfAbsent(CLAIM_PROPERTY, self) == null;
    }

    private static boolean supportsAnnouncements(String mod) {
        return FabricLoader.getInstance().getModContainer(mod)
            .map(container -> container.getMetadata().containsCustomValue("vyriv:shared_announcements")).orElse(false);
    }

    public static void initialize(String self, CompletableFuture<JsonObject> startup,
            Function<String, HttpResponse<String>> publicRequest, Supplier<String> privateRequest) {
        if (!claim(System.getProperties(), self, SharedAnnouncements::supportsAnnouncements)) return;
        installed = new LinkedHashMap<>();
        for (String mod : MODS) FabricLoader.getInstance().getModContainer(mod).ifPresent(container ->
            installed.put(mod, container.getMetadata().getVersion().getFriendlyString()));
        legacyBetterPv = FabricLoader.getInstance().getModContainer("betterpv")
            .map(container -> !container.getMetadata().containsCustomValue("vyriv:shared_announcements")
                && container.findPath("dev/vy/betterpv/client/BetterPvAnnouncements.class").isPresent()).orElse(false);
        publicFetcher = publicRequest;
        privateFetcher = privateRequest;
        registry = FabricLoader.getInstance().getConfigDir().resolve("vyriv-announcements.json");
        worker.execute(SharedAnnouncements::loadSeen);
        nextPollAt = System.nanoTime() + TimeUnit.SECONDS.toNanos(startup == null ? 2 : 10);
        if (startup != null) startup.thenAcceptAsync(root -> prepare(root, null), worker);
        ClientTickEvents.END_CLIENT_TICK.register(SharedAnnouncements::tick);
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            try { worker.submit(SharedAnnouncements::saveSeen).get(2, TimeUnit.SECONDS); }
            catch (Exception ignored) {}
        });
    }

    private static void loadSeen() {
        seen.addAll(readRegistry(registry));
        importLegacySeen();
        if (!seen.isEmpty()) saveSeen();
    }

    static Set<String> readRegistry(Path file) {
        Set<String> result = new HashSet<>();
        try {
            if (Files.isRegularFile(file)) {
                JsonArray entries = JsonParser.parseString(Files.readString(file)).getAsJsonArray();
                for (JsonElement entry : entries) if (entry instanceof JsonPrimitive value && value.isString()) result.add(value.getAsString());
            }
        } catch (Exception ignored) {}
        return result;
    }

    private static void importLegacySeen() {
        seen.addAll(readLegacyRegistry(registry.resolveSibling("betterpv.json")));
    }

    static Set<String> readLegacyRegistry(Path file) {
        Set<String> result = new HashSet<>();
        try {
            if (!Files.isRegularFile(file)) return result;
            JsonObject config = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            if (config.get("seenAnnouncements") instanceof JsonArray entries) {
                for (JsonElement entry : entries) if (entry instanceof JsonPrimitive value && value.isString()) result.add("public:" + value.getAsString());
            }
        } catch (Exception ignored) {}
        return result;
    }

    private static void saveSeen() {
        try { writeRegistry(registry, seen); } catch (Exception ignored) {}
    }

    static void writeRegistry(Path file, Set<String> seen) throws java.io.IOException {
        JsonArray entries = new JsonArray();
        Set<String> merged = readRegistry(file);
        merged.addAll(seen);
        merged.stream().sorted().forEach(entries::add);
        Files.createDirectories(file.getParent());
        Path temporary = Files.createTempFile(file.getParent(), "vyriv-announcements", ".tmp");
        try {
            Files.writeString(temporary, entries.toString());
            try { Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException ignored) { Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(temporary); }
    }

    private static String account(Minecraft client) {
        return client.getUser().getProfileId().toString().replace("-", "").toLowerCase(Locale.ROOT);
    }

    private static void tick(Minecraft client) {
        if (client.player == null || client.level == null || client.gui == null) return;
        long now = System.nanoTime();
        String account = account(client);
        if (!polling && now - nextPollAt >= 0) {
            polling = true;
            worker.execute(() -> poll(account));
        }
        Delivery delivery = READY.getAndSet(null);
        if (delivery == null || now - delivery.fetchedAt() >= TimeUnit.SECONDS.toNanos(45)) return;
        boolean changed = false;
        for (Notice notice : delivery.items()) {
            if (notice.expiresAt() <= System.currentTimeMillis() || (notice.account() != null && !notice.account().equals(account))) continue;
            if (!seen.add(notice.key())) continue;
            int width = Math.min(ChatComponent.getWidth(client.options.chatWidth().get()), client.getWindow().getGuiScaledWidth() - 8);
            int dashes = Math.max(1, (int) Math.floor(width / Math.max(0.1, client.options.chatScale().get())) / Math.max(1, client.font.width("-")));
            //? if >=26.2 {
            client.gui.hud.getChat().addClientSystemMessage(chatLine(notice, dashes));
            //?} else {
            /*client.player.sendSystemMessage(chatLine(notice, dashes));
            *///?}
            changed = true;
        }
        if (changed) worker.execute(SharedAnnouncements::saveSeen);
    }

    static Component chatLine(Notice notice, int dashes) {
        int color = notice.mod().equals("drt") ? 0xFF8A8A : 0xC9A7FF;
        String label = notice.mod().equals("drt") ? "DRT" : "BetterPV";
        String separator = "-".repeat(dashes);
        return Component.empty().append(Component.literal(separator + "\n").withColor(color))
            .append(Component.literal("[" + label + "] ").withColor(color))
            .append(Component.literal(notice.message()).withColor(0xFFFFFF))
            .append(Component.literal("\n" + separator).withColor(color));
    }

    private static void poll(String account) {
        boolean success = false;
        try {
            if (legacyBetterPv) importLegacySeen();
            String privateBody = privateFetcher.get();
            if (privateBody != null) {
                JsonObject root = JsonParser.parseString(privateBody).getAsJsonObject();
                if (account.equals(string(root, "account"))) {
                    prepare(root, account);
                    success = true;
                }
            }
            if (!success) {
                HttpResponse<String> response = publicFetcher.apply(etag);
                if (response != null && response.statusCode() == 304 && etag != null) success = true;
                else if (response != null && response.statusCode() == 200) {
                    JsonObject root = JsonParser.parseString(response.body()).getAsJsonObject();
                    prepare(root, null);
                    etag = response.headers().firstValue("ETag").filter(value -> value.length() <= 128).orElse(null);
                    success = true;
                }
            }
        } catch (RuntimeException ignored) {
        } finally {
            failures = success ? 0 : Math.min(4, failures + 1);
            nextPollAt = System.nanoTime() + TimeUnit.SECONDS.toNanos(pollDelaySeconds(failures, ThreadLocalRandom.current().nextInt(-10, 11)));
            polling = false;
        }
    }

    private static void prepare(JsonObject root, String account) {
        if (root == null) return;
        List<Notice> items = collect(root, installed, legacyBetterPv, account, System.currentTimeMillis());
        if (!items.isEmpty()) READY.set(new Delivery(items, System.nanoTime()));
    }

    static List<Notice> collect(JsonObject root, Map<String, String> installed, boolean legacyBetterPv, String account, long now) {
        if (account != null && !account.equals(string(root, "account"))) account = null;
        Map<UUID, Notice> publicItems = new LinkedHashMap<>();
        Map<UUID, Notice> privateItems = new LinkedHashMap<>();
        for (String mod : MODS) {
            String version = installed.get(mod);
            if (version == null) continue;
            String latest = root.get(mod) instanceof JsonObject release ? string(release, "version") : null;
            String publicField = mod + "Announcements";
            String privateField = mod.equals("betterpv") ? "privateBetterpvAnnouncements" : "privateDrtAnnouncements";
            for (Notice item : read(root, publicField, mod, version, latest, null, now)) publicItems.putIfAbsent(item.id(), item);
            if (account != null) for (Notice item : read(root, privateField, mod, version, latest, account, now)) privateItems.putIfAbsent(item.id(), item);
        }
        // A released BetterPV client still owns its legacy feed. Let it display every public notice it qualifies for.
        if (legacyBetterPv) publicItems.values().removeIf(item -> item.mod().equals("betterpv"));
        List<Notice> results = new ArrayList<>(publicItems.values());
        results.addAll(privateItems.values());
        return List.copyOf(results);
    }

    private static List<Notice> read(JsonObject root, String field, String mod, String installed, String latest, String account, long now) {
        if (!(root.get(field) instanceof JsonArray array) || array.size() > 20) return List.of();
        List<Notice> items = new ArrayList<>();
        for (JsonElement entry : array) {
            if (!(entry instanceof JsonObject item)) continue;
            try {
                String rawId = string(item, "id");
                String message = string(item, "message");
                if (rawId == null || message == null || message.isBlank() || message.length() > 500 || message.codePointCount(0, message.length()) > 250 || NON_TEXT.matcher(message).find()) continue;
                UUID id = UUID.fromString(rawId);
                if (!id.toString().equals(rawId) || id.version() != 4) continue;
                if (!(item.get("expiresAt") instanceof JsonPrimitive expiryValue) || !expiryValue.isNumber()) continue;
                long expiry = Long.parseLong(expiryValue.getAsString());
                String targeting = string(item, "targeting");
                if (expiry > now && matches(item, targeting, installed, latest)) items.add(new Notice(id, message, expiry, mod, account));
            } catch (IllegalArgumentException ignored) {}
        }
        return items;
    }

    private static boolean matches(JsonObject item, String targeting, String installed, String latest) {
        if ("all".equals(targeting)) return true;
        if ("outdated".equals(targeting)) return compareVersions(installed, latest) < 0;
        if (!"specific".equals(targeting) || !(item.get("versions") instanceof JsonArray versions) || versions.size() > 12) return false;
        String normalized = normalize(installed);
        String base = normalized.split("\\+", 2)[0];
        for (JsonElement version : versions) if (version instanceof JsonPrimitive primitive && primitive.isString()) {
            String target = normalize(primitive.getAsString());
            if (target.equals(target.contains("+") ? normalized : base)) return true;
        }
        return false;
    }

    static int compareVersions(String installed, String latest) {
        String[] a = normalize(installed).split("\\+", 2)[0].split("-", 2);
        String[] b = normalize(latest).split("\\+", 2)[0].split("-", 2);
        String[] x = a[0].split("\\."), y = b[0].split("\\.");
        if (!a[0].matches("\\d{1,9}(\\.\\d{1,9})+") || !b[0].matches("\\d{1,9}(\\.\\d{1,9})+")) return 0;
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int cmp = Integer.compare(i < x.length ? Integer.parseInt(x[i]) : 0, i < y.length ? Integer.parseInt(y[i]) : 0);
            if (cmp != 0) return cmp;
        }
        int stability = Boolean.compare(a.length == 1, b.length == 1);
        if (stability != 0 || a.length == 1) return stability;
        String[] preA = a[1].split("\\."), preB = b[1].split("\\.");
        for (int i = 0; i < Math.min(preA.length, preB.length); i++) {
            String left = preA[i], right = preB[i];
            boolean leftNumeric = left.matches("\\d+"), rightNumeric = right.matches("\\d+");
            int cmp = leftNumeric && rightNumeric ? new java.math.BigInteger(left).compareTo(new java.math.BigInteger(right))
                : leftNumeric != rightNumeric ? Boolean.compare(rightNumeric, leftNumeric) : left.compareTo(right);
            if (cmp != 0) return cmp;
        }
        return Integer.compare(preA.length, preB.length);
    }

    static int pollDelaySeconds(int failures, int jitter) { return Math.min(900, (60 << failures) + jitter); }

    private static String normalize(String value) { return value == null ? "" : value.trim().toLowerCase(Locale.ROOT).replaceFirst("^v", ""); }
    private static String string(JsonObject object, String key) {
        return object.get(key) instanceof JsonPrimitive value && value.isString() ? value.getAsString() : null;
    }
    record Notice(UUID id, String message, long expiresAt, String mod, String account) {
        String key() { return (account == null ? "public" : account) + ":" + id; }
    }
    private record Delivery(List<Notice> items, long fetchedAt) {}
}