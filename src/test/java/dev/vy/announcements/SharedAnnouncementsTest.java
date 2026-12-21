package dev.vy.announcements;

import com.google.gson.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SharedAnnouncementsTest {
    private static final long NOW = 1000;
    private static final String ACCOUNT = "a".repeat(32);

    private static JsonObject item(String message, String targeting, String... versions) {
        JsonObject item = new JsonObject();
        item.addProperty("id", UUID.randomUUID().toString());
        item.addProperty("message", message);
        item.addProperty("targeting", targeting);
        item.addProperty("expiresAt", NOW + 1000);
        JsonArray array = new JsonArray();
        for (String version : versions) array.add(version);
        item.add("versions", array);
        return item;
    }

    private static JsonObject feed() {
        JsonObject root = new JsonObject();
        JsonObject betterpv = new JsonObject(), drt = new JsonObject();
        betterpv.addProperty("version", "1.3.1"); drt.addProperty("version", "1.1.2");
        root.add("betterpv", betterpv); root.add("drt", drt);
        JsonObject all = item("All", "all");
        JsonArray pv = new JsonArray(), d = new JsonArray();
        pv.add(all); d.add(all.deepCopy());
        pv.add(item("BetterPV update", "outdated"));
        pv.add(item("BetterPV build", "specific", "1.3.0+26.2"));
        d.add(item("DRT update", "outdated"));
        d.add(item("DRT build", "specific", "1.1.1+26.3"));
        d.add(item("Wrong DRT build", "specific", "1.1.1+26.2"));
        root.add("betterpvAnnouncements", pv); root.add("drtAnnouncements", d);
        JsonArray privatePv = new JsonArray(), privateDrt = new JsonArray();
        JsonObject bothPrivate = item("Private both", "all");
        privatePv.add(bothPrivate); privateDrt.add(bothPrivate.deepCopy());
        privatePv.add(item("Private BetterPV", "all")); privateDrt.add(item("Private DRT", "all"));
        root.add("privateBetterpvAnnouncements", privatePv); root.add("privateDrtAnnouncements", privateDrt);
        root.addProperty("account", ACCOUNT);
        return root;
    }

    @Test void eitherUpdaterOwnerHandlesBothInstalledModsExactlyOnce() {
        for (String first : List.of("betterpv", "drt")) {
            Properties claims = new Properties();
            String second = first.equals("betterpv") ? "drt" : "betterpv";
            claims.setProperty("vyaddons.updateChecker.v2", first);
            assertFalse(SharedAnnouncements.claim(claims, second, mod -> true));
            assertTrue(SharedAnnouncements.claim(claims, first, mod -> true));
            assertFalse(SharedAnnouncements.claim(claims, second, mod -> true));
            Properties mixed = new Properties();
            mixed.setProperty("vyaddons.updateChecker.v2", first);
            assertTrue(SharedAnnouncements.claim(mixed, second, mod -> mod.equals(second)));
            assertFalse(SharedAnnouncements.claim(mixed, first, mod -> mod.equals(second)));
            List<SharedAnnouncements.Notice> items = SharedAnnouncements.collect(feed(),
                Map.of("betterpv", "1.3.0+26.2", "drt", "1.1.1+26.3"), false, ACCOUNT, NOW);
            assertEquals(List.of("All", "BetterPV update", "BetterPV build", "DRT update", "DRT build", "Private both", "Private BetterPV", "Private DRT"), items.stream().map(SharedAnnouncements.Notice::message).toList());
            assertEquals(items.size(), items.stream().map(SharedAnnouncements.Notice::key).distinct().count());
        }
    }

    @Test void standaloneAndMixedReleasedClientsMatchOnlyEligibleAnnouncements() {
        assertEquals(List.of("All", "DRT update", "DRT build"), SharedAnnouncements.collect(feed(),
            Map.of("drt", "1.1.1+26.3"), false, null, NOW).stream().map(SharedAnnouncements.Notice::message).toList());
        assertEquals(List.of("All", "BetterPV update", "BetterPV build"), SharedAnnouncements.collect(feed(),
            Map.of("betterpv", "1.3.0+26.2"), false, null, NOW).stream().map(SharedAnnouncements.Notice::message).toList());
        assertEquals(List.of("DRT update", "DRT build"), SharedAnnouncements.collect(feed(),
            Map.of("betterpv", "1.3.0+26.2", "drt", "1.1.1+26.3"), true, null, NOW).stream().map(SharedAnnouncements.Notice::message).toList());
        assertTrue(SharedAnnouncements.collect(feed(), Map.of("drt", "1.1.2"), false, "b".repeat(32), NOW).stream().noneMatch(item -> item.account() != null));
    }

    @Test void rejectsExpiredMalformedMessagesAndUsesLiteralFormatting() {
        JsonObject root = feed();
        JsonArray rows = root.getAsJsonArray("betterpvAnnouncements");
        rows.add(item("§aInjected", "all")); rows.add(item("a\nb", "all")); rows.add(item("x".repeat(251), "all"));
        rows.add(item("/tellraw @a <notice>", "all"));
        JsonObject expired = item("Expired", "all"); expired.addProperty("expiresAt", NOW); rows.add(expired);
        List<SharedAnnouncements.Notice> result = SharedAnnouncements.collect(root, Map.of("betterpv", "1.3.1"), false, null, NOW);
        assertEquals(List.of("All", "/tellraw @a <notice>"), result.stream().map(SharedAnnouncements.Notice::message).toList());
        var line = SharedAnnouncements.chatLine(result.get(1), 5);
        assertEquals("-----\n[BetterPV] /tellraw @a <notice>\n-----", line.getString());
        assertTrue(line.getSiblings().stream().allMatch(piece -> piece.getStyle().getClickEvent() == null));
        assertEquals(50, SharedAnnouncements.pollDelaySeconds(0, -10));
        assertEquals(900, SharedAnnouncements.pollDelaySeconds(4, 10));
        assertTrue(SharedAnnouncements.compareVersions("1.1.2-beta.2", "1.1.2-beta.10") < 0);
        assertEquals(0, SharedAnnouncements.compareVersions("1.1.2+26.3", "1.1.2"));
    }
    @Test void sharedRegistryImportsLegacyAndPersistsAcrossOwners() throws Exception {
        java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("vyriv-announcement-test");
        java.nio.file.Path file = dir.resolve("vyriv-announcements.json"), old = dir.resolve("betterpv.json");
        try {
            UUID publicId = UUID.randomUUID(), privateId = UUID.randomUUID();
            java.nio.file.Files.writeString(old, "{\"seenAnnouncements\":[\"" + publicId + "\"]}");
            Set<String> seen = SharedAnnouncements.readLegacyRegistry(old);
            assertTrue(seen.contains("public:" + publicId));
            seen.add(ACCOUNT + ":" + privateId);
            SharedAnnouncements.writeRegistry(file, seen);
            Set<String> reloaded = SharedAnnouncements.readRegistry(file);
            assertEquals(seen, reloaded);
            assertFalse(reloaded.add("public:" + publicId));
            assertTrue(reloaded.add("b".repeat(32) + ":" + privateId));
            SharedAnnouncements.writeRegistry(file, reloaded);
            assertEquals(3, SharedAnnouncements.readRegistry(file).size());
        } finally {
            java.nio.file.Files.deleteIfExists(old);
            java.nio.file.Files.deleteIfExists(file);
            java.nio.file.Files.deleteIfExists(dir);
        }
    }
}