package dev.vy.updater;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;
import static org.junit.jupiter.api.Assertions.*;

class UpdateSecurityTest {
    @TempDir Path temp;
    private static UpdateManifest.Artifact artifact(Path file) throws Exception {
        return new UpdateManifest.Artifact("betterpv","1.4.0","26.3","fabric","Ti7TY4Io","123",
            "BetterPV-1.4.0+26.3.jar","https://github.com/Vyriv/BetterPV/releases/download/v1.4.0/BetterPV-1.4.0%2B26.3.jar",
            Files.size(file),UpdateManifest.sha(file),"Release notes",">=0.19.3",">=25","~26.3");
    }
    private static void jar(Path path,String id,String version) throws Exception {
        try(var z=new ZipOutputStream(Files.newOutputStream(path))){
            z.putNextEntry(new ZipEntry("fabric.mod.json"));
            z.write(("{\"id\":\""+id+"\",\"version\":\""+version+"\"}").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            z.closeEntry();
        }
    }
    @Test void eitherModCanOwnSharedCheckerAndLegacyOwnerIsRespected() {
        for(String first:List.of("betterpv","drt")){
            String other=first.equals("betterpv")?"drt":"betterpv";
            Properties properties=new Properties();
            assertTrue(UpdateManifest.claim(properties,first));
            assertFalse(UpdateManifest.claim(properties,other));
            assertEquals(first,properties.getProperty("vyaddons.updateChecker.v2"));
            Properties legacy=new Properties();
            legacy.setProperty("vyaddons.updateChecker.v2",other);
            assertFalse(UpdateManifest.claim(legacy,first));
        }
    }
    @Test void preLaunchReservationPreventsReleasedCheckersFromStealingOwnership() {
        for(String modern:List.of("betterpv","drt")) {
            String old=modern.equals("betterpv")?"drt":"betterpv";
            Properties props=new Properties();
            assertTrue(UpdateManifest.reserve(props,modern));
            // A released checker's original claim() still uses the legacy property.
            assertFalse(UpdateManifest.claim(props,old));
            assertFalse(UpdateManifest.claimReserved(props,old));
            assertTrue(UpdateManifest.claimReserved(props,modern));
            assertFalse(UpdateManifest.claimReserved(props,modern));
            assertFalse(UpdateManifest.reserve(props,old));
        }
    }
    @Test void comparesReleaseAndPrereleaseVersions() {
        assertTrue(UpdateManifest.compareVersions("1.3.1-beta.2+26.3","1.3.1-beta.10")<0);
        assertTrue(UpdateManifest.compareVersions("1.3.1-rc.1","1.3.1")<0);
        assertEquals(0,UpdateManifest.compareVersions("v1.3.1+26.3","1.3.1"));
        assertNull(UpdateManifest.compareVersions("nightly-20261201","1.3.1"));
    }
    @Test void signedManifestRejectsTamperingAndExpiry() throws Exception {
        Path file=temp.resolve("new.jar");jar(file,"betterpv","1.4.0+26.3");
        var pair=KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        long now=System.currentTimeMillis();
        byte[] bytes=UpdateManifest.JSON.toJson(new UpdateManifest.Payload(1,now,now+60000,List.of(artifact(file)))).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var signer=Signature.getInstance("Ed25519");signer.initSign(pair.getPrivate());signer.update(bytes);
        var e=new UpdateManifest.Envelope(Base64.getEncoder().encodeToString(bytes),Base64.getEncoder().encodeToString(signer.sign()));
        assertEquals(1,UpdateManifest.verify(e,pair.getPublic(),now).entries().size());
        assertThrows(Exception.class,()->UpdateManifest.verify(e,pair.getPublic(),now+60001));
        bytes[0]=0;
        assertThrows(Exception.class,()->UpdateManifest.verify(new UpdateManifest.Envelope(Base64.getEncoder().encodeToString(bytes),e.signature()),pair.getPublic(),now));
    }
    @Test void invalidIdentityAndCorruptArtifactRejected() throws Exception {
        Path file=temp.resolve("new.jar");jar(file,"drt","1.4.0+26.3");
        assertThrows(Exception.class,()->UpdateManifest.checkArtifact(file,artifact(file)));
        Path good=temp.resolve("good.jar");jar(good,"betterpv","1.4.0+26.3");
        var a=artifact(good);Files.writeString(good,"corrupted");
        assertThrows(Exception.class,()->UpdateManifest.checkArtifact(good,a));
    }
    @Test void atomicReplacementPreservesBackupAndUnrelatedData() throws Exception {
        Path game=Files.createDirectory(temp.resolve("game space"));
        Path mods=Files.createDirectory(game.resolve("mods"));
        Path stage=Files.createDirectory(game.resolve("stage"));
        Path old=mods.resolve("original.jar");jar(old,"betterpv","1.3.1+26.3");
        Path other=mods.resolve("other.jar");jar(other,"other","1");
        Path config=game.resolve("config.json");Files.writeString(config,"keep");
        Path newJar=stage.resolve("BetterPV-1.4.0+26.3.jar");jar(newJar,"betterpv","1.4.0+26.3");
        String oldHash=UpdateManifest.sha(old);
        var selection=new InstallWorker.Selection("betterpv","original.jar",oldHash,artifact(newJar));
        InstallWorker.install(stage,game,selection);
        assertEquals(selection.artifact().sha256(),UpdateManifest.sha(old));
        assertEquals(oldHash,UpdateManifest.sha(stage.resolve("betterpv.backup")));
        assertEquals("keep",Files.readString(config));assertTrue(Files.exists(other));
        try(var files=Files.list(mods)){assertEquals(2,files.count());}
    }
    public static class WaitProcess {
        public static void main(String[] args) throws Exception { Thread.sleep(30000); }
    }
    @Test void workerAcknowledgesAndWaitsForExactProcessExit() throws Exception {
        Path game=Files.createDirectory(temp.resolve("game with spaces")).toRealPath();
        Path mods=Files.createDirectory(game.resolve("mods"));
        Path stage=Files.createDirectories(game.resolve("config/vyriv-updater/install-test"));
        Path old=mods.resolve("original.jar");jar(old,"betterpv","1.3.1+26.3");
        Path newJar=stage.resolve("BetterPV-1.4.0+26.3.jar");jar(newJar,"betterpv","1.4.0+26.3");
        var a=artifact(newJar);String original=UpdateManifest.sha(old);
        var key=KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        long now=System.currentTimeMillis();
        byte[] payload=UpdateManifest.JSON.toJson(new UpdateManifest.Payload(1,now,now+60000,List.of(a))).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var signer=Signature.getInstance("Ed25519");signer.initSign(key.getPrivate());signer.update(payload);
        var envelope=new UpdateManifest.Envelope(Base64.getEncoder().encodeToString(payload),Base64.getEncoder().encodeToString(signer.sign()));
        Path javaBinary=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java");
        String cp=Path.of(WaitProcess.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        Process parent=new ProcessBuilder(javaBinary.toString(),"-cp",cp,WaitProcess.class.getName()).start();
        try {
            var plan=new InstallWorker.Plan(parent.pid(),parent.toHandle().info().startInstant().orElseThrow().toString(),now,game.toString(),envelope,
                List.of(new InstallWorker.Selection("betterpv","original.jar",original,a)));
            InstallWorker.save(stage.resolve("plan.json"),plan);
            var task=java.util.concurrent.CompletableFuture.runAsync(()->{try{InstallWorker.run(stage,key.getPublic());}catch(Exception e){throw new java.util.concurrent.CompletionException(e);}});
            long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
            while(!Files.exists(stage.resolve("ready.json"))&&System.nanoTime()<deadline)Thread.sleep(20);
            assertTrue(Files.exists(stage.resolve("ready.json")));
            assertEquals(original,UpdateManifest.sha(old));
            parent.destroy();parent.waitFor(5,java.util.concurrent.TimeUnit.SECONDS);
            task.get(10,java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(a.sha256(),UpdateManifest.sha(old));
        } finally { parent.destroyForcibly(); }
    }

    @Test void lockedWindowsJarIsPreservedAfterBoundedRetries() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(System.getProperty("os.name").startsWith("Windows"));
        Path game=Files.createDirectory(temp.resolve("locked game"));
        Path mods=Files.createDirectory(game.resolve("mods"));
        Path stage=Files.createDirectory(game.resolve("stage"));
        Path old=mods.resolve("old.jar");jar(old,"betterpv","1.3.1+26.3");
        Path next=stage.resolve("BetterPV-1.4.0+26.3.jar");jar(next,"betterpv","1.4.0+26.3");
        String hash=UpdateManifest.sha(old);
        var selection=new InstallWorker.Selection("betterpv","old.jar",hash,artifact(next));
        try(var handle=java.nio.channels.FileChannel.open(old,StandardOpenOption.READ,com.sun.nio.file.ExtendedOpenOption.NOSHARE_DELETE)){
            long start=System.nanoTime();
            assertThrows(Exception.class,()->InstallWorker.install(stage,game,selection));
            assertTrue(java.util.concurrent.TimeUnit.NANOSECONDS.toSeconds(System.nanoTime()-start)<20);
            assertEquals(hash,UpdateManifest.sha(old));
        }
    }

    @Test void corruptSecondArtifactDoesNotUndoSuccessfulFirstUpdate() throws Exception {
        Path game=Files.createDirectory(temp.resolve("game \u65e5\u672c"));
        Path mods=Files.createDirectory(game.resolve("mods"));
        Path stage=Files.createDirectory(game.resolve("stage"));
        Path old=mods.resolve("pv.jar");jar(old,"betterpv","1.3.1+26.3");
        Path other=mods.resolve("drt.jar");jar(other,"drt","1.1.2+26.3");
        String oldOther=UpdateManifest.sha(other);
        Path next=stage.resolve("BetterPV-1.4.0+26.3.jar");jar(next,"betterpv","1.4.0+26.3");
        Path drt=stage.resolve("DungeonRunTracker-1.2.0+26.3.jar");jar(drt,"drt","1.2.0+26.3");
        var a=new UpdateManifest.Artifact("drt","1.2.0","26.3","fabric","ZqBAVrEN","124",
            drt.getFileName().toString(),"https://github.com/Vyriv/DRT/releases/download/1.2.0/DungeonRunTracker-1.2.0%2B26.3.jar",
            Files.size(drt),UpdateManifest.sha(drt),"",">=0.19.3",">=25","~26.3");
        var first=new InstallWorker.Selection("betterpv","pv.jar",UpdateManifest.sha(old),artifact(next));
        var second=new InstallWorker.Selection("drt","drt.jar",oldOther,a);
        InstallWorker.install(stage,game,first);
        Files.writeString(drt,"corrupted");
        assertThrows(Exception.class,()->InstallWorker.install(stage,game,second));
        assertEquals(first.artifact().sha256(),UpdateManifest.sha(old));
        assertEquals(oldOther,UpdateManifest.sha(other));
    }

    @Test void launcherModificationAndDuplicateRefuseReplacement() throws Exception {
        Path game=Files.createDirectory(temp.resolve("game"));
        Path mods=Files.createDirectory(game.resolve("mods"));
        Path old=mods.resolve("old.jar");jar(old,"betterpv","1.3.1+26.3");
        String hash=UpdateManifest.sha(old);
        Path duplicate=mods.resolve("duplicate.jar");jar(duplicate,"betterpv","1.3.1+26.3");
        assertThrows(Exception.class,()->InstallWorker.validateOld(old,"betterpv",hash));
        Files.delete(duplicate);Files.writeString(old,"changed");
        assertThrows(Exception.class,()->InstallWorker.validateOld(old,"betterpv",hash));
        assertThrows(Exception.class,()->InstallWorker.safeOrigin(game,"../old.jar"));
    }
}
