package dev.vy.pricing;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class PricingClientTest {
    @TempDir Path cache;

    @Test void bookQuotesRetainZeroAndMissingSidesThroughGzip() throws Exception {
        JsonObject rows = object("{\"ENCHANTMENT_ULTIMATE_BANK_1\":[0,0.8],\"ENCHANTMENT_FEATHER_FALLING_6\":[null,26.5],\"ENCHANTMENT_INFINITE_QUIVER_6\":[0.3,null],\"INVALID\":[-1,null]}");
        String version = PricingClient.version("bazaar", rows);
        long now = System.currentTimeMillis();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v2/prices/manifest", e -> send(e, "{\"schema\":2,\"datasets\":{\"bazaar\":{\"version\":\"" + version + "\",\"observedAt\":" + now + ",\"staleAfterMs\":420000}}}"));
        server.createContext("/v2/prices/snapshot/bazaar/" + version, e -> send(e, "{\"dataset\":\"bazaar\",\"version\":\"" + version + "\",\"rows\":" + rows + "}"));
        server.start();
        try (PricingClient client = new PricingClient(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/v2/prices/"), cache, 60_000)) {
            CountDownLatch loaded = new CountDownLatch(1);
            client.watch("DRT/test", snapshot -> { if (!snapshot.bazaar().isEmpty()) loaded.countDown(); });
            client.snapshot("DRT/test");
            assertTrue(loaded.await(10, TimeUnit.SECONDS));
            MarketSnapshot snapshot = client.peek();
            assertEquals(0D, snapshot.saleQuote("ENCHANTMENT_BANK_1").available());
            assertEquals(0.8D, snapshot.baseQuote("ENCHANTMENT_BANK_1").available());
            assertNull(snapshot.saleQuote("ENCHANTMENT_FEATHER_FALLING_6").available());
            assertEquals(26.5D, snapshot.baseQuote("ENCHANTMENT_FEATHER_FALLING_6").available());
            assertEquals(0.3D, snapshot.saleQuote("ENCHANTMENT_INFINITE_QUIVER_6").available());
            assertNull(snapshot.baseQuote("ENCHANTMENT_INFINITE_QUIVER_6").available());
            assertNull(snapshot.saleQuote("INVALID").available());
        } finally { server.stop(0); }
    }

    @Test void ultimateIdentityRequiresEvidenceAndPreservesDistinctRegularProducts() {
        var row = new MarketSnapshot.Bazaar(null, null, null, null, null, null, null, null);
        var snapshot = new MarketSnapshot(1, Map.of("ENCHANTMENT_ULTIMATE_COMBO_1", row,
            "ENCHANTMENT_TEST_1", row, "ENCHANTMENT_ULTIMATE_TEST_1", row), Map.of(), Map.of(), Map.of(), Map.of(), Map.of());
        assertEquals("ENCHANTMENT_ULTIMATE_COMBO_1", snapshot.canonical("enchantment_combo_1"));
        assertEquals("ENCHANTMENT_TEST_1", snapshot.canonical("ENCHANTMENT_TEST_1"));
        assertEquals("ENCHANTMENT_UNKNOWN_1", snapshot.canonical("ENCHANTMENT_UNKNOWN_1"));
        assertEquals("ENCHANTMENT_ULTIMATE_COMBO_1", snapshot.canonical("ENCHANTMENT_ULTIMATE_COMBO_1"));
    }

    @Test void verifiesServerVersionAndFieldDelta() {
        JsonObject old = object("{\"ITEM\":[1,2.5,null,3,0,4,null,7]}");
        String from = PricingClient.version("bazaar", old);
        assertEquals("68412b4691d88c7a4d34559e2e1c8e16d6a7a1ffed14ddae6963701fed3daaa4", from);
        JsonObject changed = object("{\"ITEM\":[2,2.5,null,3,0,4,null,7]}");
        String to = PricingClient.version("bazaar", changed);
        JsonObject delta = object("{\"dataset\":\"bazaar\",\"from\":\"" + from + "\",\"version\":\"" + to
            + "\",\"remove\":[],\"upsert\":{},\"patch\":{\"ITEM\":[1,2]}}");
        JsonObject result = PricingClient.applyDelta("bazaar", from, to, old, delta);
        assertEquals(changed, result);
        PricingClient.validate("bazaar", to, result);
        assertEquals(1, old.getAsJsonArray("ITEM").get(0).getAsInt());
        assertThrows(IllegalArgumentException.class, () -> PricingClient.validate("bazaar", from, result));
    }

    @Test void thinCleanQuoteCannotInflateAnUpgradedItem() {
        long now = System.currentTimeMillis();
        var market = new MarketSnapshot(1, Map.of(), Map.of(
            "CRIMSON_CHESTPLATE", new MarketSnapshot.Auction(5_574_999D, null, null, 1),
            "CRIMSON_CHESTPLATE~ANY", new MarketSnapshot.Auction(999_000D, 1_100_000D, 1_100_000D, 11)
        ), Map.of(), Map.of(), Map.of(), Map.of("auction", new MarketSnapshot.Freshness(now, 420_000L)));
        assertNull(market.baseQuote("CRIMSON_CHESTPLATE").available());
        assertEquals(999_000D, market.saleQuote("CRIMSON_CHESTPLATE").available());
    }

    @Test void threeConsumersShareOneGzipDownloadAndPersistentCache() throws Exception {
        AtomicInteger manifests = new AtomicInteger();
        AtomicInteger snapshots = new AtomicInteger();
        AtomicReference<String> userAgent = new AtomicReference<>();
        AtomicReference<String> encoding = new AtomicReference<>();
        JsonObject rows = object("{\"ITEM\":[10,12,10,12,100,100,1000,1000]}");
        for (int i = 0; i < 2262; i++) {
            var row = new com.google.gson.JsonArray();
            row.add(i + 0.125); row.add(i + 1.5);
            rows.add("FIXTURE_" + i, row);
        }
        String version = PricingClient.version("bazaar", rows);
        long observed = System.currentTimeMillis();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v2/prices/manifest", exchange -> {
            manifests.incrementAndGet();
            userAgent.set(exchange.getRequestHeaders().getFirst("User-Agent"));
            encoding.set(exchange.getRequestHeaders().getFirst("Accept-Encoding"));
            send(exchange, "{\"schema\":2,\"datasets\":{\"bazaar\":{\"version\":\"" + version + "\",\"observedAt\":" + observed + ",\"staleAfterMs\":420000}}}");
        });
        server.createContext("/v2/prices/snapshot/bazaar/" + version, exchange -> {
            snapshots.incrementAndGet();
            send(exchange, "{\"dataset\":\"bazaar\",\"version\":\"" + version + "\",\"rows\":" + rows + "}");
        });
        server.start();
        URI base = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/v2/prices/");
        try {
            CountDownLatch listeners = new CountDownLatch(3);
            try (PricingClient client = new PricingClient(base, cache, 60_000)) {
                for (String mod : new String[]{"BetterPV/1.0", "DRT/1.0", "VyAddons/1.0"}) {
                    client.watch(mod, snapshot -> { if (snapshot.bazaar("ITEM") != null) listeners.countDown(); });
                }
                assertEquals(0, manifests.get());
                Runtime runtime = Runtime.getRuntime();
                long heapBefore = runtime.totalMemory() - runtime.freeMemory();
                long loadStarted = System.nanoTime();
                for (String mod : new String[]{"BetterPV/1.0", "DRT/1.0", "VyAddons/1.0"}) client.snapshot(mod);
                assertTrue(listeners.await(10, TimeUnit.SECONDS));
                long heapAfter = runtime.totalMemory() - runtime.freeMemory();
                System.out.println("Shared 2263-row gzip load and publication: " + (System.nanoTime() - loadStarted) / 1_000_000.0
                    + " ms; JVM used-heap delta: " + (heapAfter - heapBefore) + " bytes (includes HTTP and JSON allocations)");
                assertEquals(1, manifests.get());
                assertEquals(1, snapshots.get());
                assertEquals("gzip", encoding.get());
                assertTrue(userAgent.get().contains("/1.0"));
                long started = System.nanoTime();
                for (int index = 0; index < 200_000; index++) assertNotNull(client.snapshot("BetterPV/1.0").bazaar("ITEM"));
                double milliseconds = (System.nanoTime() - started) / 1_000_000.0;
                System.out.println("200,000 nonblocking pricing reads: " + milliseconds + " ms");
                assertEquals(1, snapshots.get());
            }
            CountDownLatch restored = new CountDownLatch(1);
            try (PricingClient restarted = new PricingClient(base, cache, 60_000)) {
                restarted.watch("DRT/1.0", snapshot -> { if (snapshot.bazaar("ITEM") != null) restored.countDown(); });
                restarted.snapshot("DRT/1.0");
                assertTrue(restored.await(10, TimeUnit.SECONDS));
                assertEquals(10D, restarted.snapshot("DRT/1.0").bazaar("ITEM").bid());
                assertEquals(1, manifests.get());
                assertEquals(1, snapshots.get());
            }
        } finally { server.stop(0); }
    }

    @Test void refreshPublishesCurrentDataBeforeHistoricalFailureAndRecoversFromInvalidDelta() throws Exception {
        long now = System.currentTimeMillis();
        var phase = new AtomicInteger();
        var historicalFailures = new AtomicInteger();
        var bazaarSnapshots = new AtomicInteger();
        var seenBidDuringHistory = new AtomicReference<Double>();
        var clientRef = new AtomicReference<PricingClient>();
        JsonObject firstHistory = object("{\"ITEM\":[10,8,8," + now + ",\"medium\",8]}");
        JsonObject nextHistory = object("{\"ITEM\":[20,8,8," + now + ",\"medium\",8]}");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v2/prices/", exchange -> {
            int step = phase.get();
            JsonObject bazaar = object("{\"ITEM\":[" + (step < 2 ? 2 : 4) + ",6]}");
            JsonObject auction = object("{\"HYPERION\":[" + (step < 2 ? 500 : 600) + ",null,null,1]}");
            JsonObject valuation = step < 2 ? firstHistory : nextHistory;
            String path = exchange.getRequestURI().getPath();
            if (path.endsWith("/manifest")) {
                if (step == 3 && "\"test\"".equals(exchange.getRequestHeaders().getFirst("If-None-Match"))) {
                    exchange.sendResponseHeaders(304, -1);
                    exchange.close();
                    return;
                }
                JsonObject descriptions = new JsonObject();
                Map.of("bazaar",bazaar,"auction",auction,"valuation",valuation).forEach((name, rows) -> {
                    long observed = name.equals("valuation") && step < 2 ? now - 2_000_000 : now + step;
                    descriptions.add(name, object("{\"version\":\"" + PricingClient.version(name, rows)
                        + "\",\"observedAt\":" + observed + ",\"staleAfterMs\":" + (name.equals("valuation") ? 1800000 : 420000) + "}"));
                });
                send(exchange, "{\"schema\":2,\"datasets\":" + descriptions + "}");
            } else if (path.contains("/delta/")) {
                send(exchange, "{\"invalid\":true}");
            } else {
                String name = path.split("/")[4];
                if (name.equals("valuation")) {
                    seenBidDuringHistory.set(clientRef.get().peek().bazaar("ITEM").bid());
                    if (step == 0 || step == 2) {
                        historicalFailures.incrementAndGet();
                        exchange.sendResponseHeaders(step == 0 ? 404 : 503, -1);
                        exchange.close();
                        return;
                    }
                }
                if (name.equals("bazaar")) bazaarSnapshots.incrementAndGet();
                JsonObject rows = switch (name) {
                    case "bazaar" -> bazaar;
                    case "auction" -> auction;
                    default -> valuation;
                };
                send(exchange, "{\"dataset\":\"" + name + "\",\"version\":\"" + PricingClient.version(name, rows) + "\",\"rows\":" + rows + "}");
            }
        });
        server.start();
        URI endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/v2/prices/");
        try (PricingClient client = new PricingClient(endpoint, cache, 0)) {
            clientRef.set(client);
            client.refresh();
            assertEquals(2D, seenBidDuringHistory.get());
            assertEquals(MarketSnapshot.State.AVAILABLE, client.peek().state("auction"));
            assertEquals(MarketSnapshot.State.UNAVAILABLE, client.peek().state("valuation"));
            phase.set(1);
            client.refresh();
            assertEquals(MarketSnapshot.State.STALE, client.peek().state("valuation"));
            long oldObservation = client.peek().observedAt("valuation");
            phase.set(2);
            client.refresh();
            assertEquals(4D, seenBidDuringHistory.get());
            assertEquals(600D, client.peek().cleanAuction("HYPERION").lowestBin());
            assertEquals(2, bazaarSnapshots.get());
            assertEquals(2, historicalFailures.get());
            assertEquals(oldObservation, client.peek().observedAt("valuation"));
            assertEquals(10D, client.peek().cleanValuation("ITEM").saleMedian());
            assertEquals(MarketSnapshot.State.STALE, client.peek().state("valuation"));
            try (PricingClient restarted = new PricingClient(endpoint, cache, 60_000)) {
                restarted.refresh();
                assertEquals(4D, restarted.peek().bazaar("ITEM").bid());
                assertEquals(10D, restarted.peek().cleanValuation("ITEM").saleMedian());
                assertEquals(oldObservation, restarted.peek().observedAt("valuation"));
            }
            phase.set(3);
            client.refresh();
            assertEquals(MarketSnapshot.State.AVAILABLE, client.peek().state("valuation"));
            assertEquals(20D, client.peek().cleanValuation("ITEM").saleMedian());
        } finally { server.stop(0); }
    }

    @Test void hyperionCleanBaseAndUpgradesKeepSeparateEconomicIdentities() {
        long now = System.currentTimeMillis();
        String upgraded = PricingClient.equipmentVariant("HYPERION", object("{\"upgrade_level\":5,\"ability_scroll\":[\"WITHER_SHIELD_SCROLL\"]}"));
        assertNotEquals("HYPERION", upgraded);
        assertNotEquals("HYPERION~ANY", upgraded);
        var clean = new MarketSnapshot.Valuation(504_000_000D, 10, 10, now, "medium", 10);
        var broad = new MarketSnapshot.Valuation(1_067_500_000D, 54, 54, now, "medium", 54);
        var view = new MarketSnapshot(1, Map.of(), Map.of(), Map.of("HYPERION",clean,"HYPERION~ANY",broad,
            upgraded,new MarketSnapshot.Valuation(1_250_000_000D,12,12,now,"medium",12)),
            Map.of(), Map.of(), Map.of("valuation",new MarketSnapshot.Freshness(now,1800000L)));
        assertEquals(504_000_000D, view.baseQuote("HYPERION").available());
        assertEquals(1_067_500_000D, view.saleQuote("HYPERION").available());
        assertEquals(1_250_000_000D, view.baseQuote(upgraded).available());
    }

    private static JsonObject object(String value) { return JsonParser.parseString(value).getAsJsonObject(); }

    private static void send(HttpExchange exchange, String body) throws IOException {
        try (exchange) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (GZIPOutputStream output = new GZIPOutputStream(bytes)) { output.write(body.getBytes(StandardCharsets.UTF_8)); }
            exchange.getResponseHeaders().set("Content-Encoding", "gzip");
            exchange.getResponseHeaders().set("ETag", "\"test\"");
            exchange.sendResponseHeaders(200, bytes.size());
            exchange.getResponseBody().write(bytes.toByteArray());
        }
    }
}
