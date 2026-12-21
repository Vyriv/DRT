package dev.vy.updater;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static java.nio.file.StandardCopyOption.*;

public final class InstallWorker {
    public record Item(String id, Path old, String oldHash, UpdateManifest.Artifact artifact) {}
    public record Selection(String id, String oldName, String oldHash, UpdateManifest.Artifact artifact) {}
    public record Plan(long pid, String start, long consentAt, String gameDir, UpdateManifest.Envelope envelope, List<Selection> items) {}
    public record Result(String id, String version, boolean installed, String message, String changelog) {}

    public static void save(Path file, Object value) throws IOException {
        Path temp=Files.createTempFile(file.getParent(),".record-",".tmp");
        try {
            Files.writeString(temp,UpdateManifest.JSON.toJson(value));
            try (FileChannel channel=FileChannel.open(temp,StandardOpenOption.WRITE)) { channel.force(true); }
            Files.move(temp,file,ATOMIC_MOVE,REPLACE_EXISTING);
        } finally { Files.deleteIfExists(temp); }
    }

    public static Path safeOrigin(Path game, String name) throws IOException {
        if(name==null || !name.endsWith(".jar") || !Path.of(name).getFileName().toString().equals(name) ||
            name.contains("/") || name.contains("\\") || name.contains(":")) throw new IOException("Invalid mod filename");
        Path mods=game.resolve("mods");
        if(!Files.isDirectory(mods,LinkOption.NOFOLLOW_LINKS) || !mods.toRealPath().equals(mods.toAbsolutePath().normalize()))
            throw new IOException("Unsupported mods directory");
        Path old=mods.resolve(name);
        if(!Files.isRegularFile(old,LinkOption.NOFOLLOW_LINKS) || !Files.isWritable(old)) throw new IOException("Mod file is unavailable or restricted");
        // Packwiz and Prism metadata may pin a specific file. Never rewrite that metadata.
        Path index=mods.resolve(".index");
        if(Files.isDirectory(index)) {
            try(var files=Files.list(index)) {
                for(Path entry:files.filter(p->p.getFileName().toString().endsWith(".toml")).toList()) {
                    if(Files.size(entry)>65536 || Files.readString(entry).contains(name)) throw new IOException("Launcher-managed mod");
                }
            }
        }
        if(Files.exists(game.resolve("pack.toml")) || Files.exists(game.resolve("modrinth.index.json")) ||
           game.toString().toLowerCase(Locale.ROOT).contains("modrinthapp") ||
           game.toString().toLowerCase(Locale.ROOT).contains("modrinth app") ||
           game.toString().toLowerCase(Locale.ROOT).contains("theseus"))
            throw new IOException("Use the launcher to update this installation");
        return old;
    }

    static void validateOld(Path old, String id, String hash) throws Exception {
        if(!UpdateManifest.sha(old).equals(hash) || !id.equals(UpdateManifest.metadata(old).get("id").getAsString()))
            throw new IOException("Installed mod changed since consent");
        try(var files=Files.list(old.getParent())) {
            for(Path candidate:files.filter(p->p.toString().endsWith(".jar") && !p.equals(old)).toList()) {
                try {
                    if(id.equals(UpdateManifest.metadata(candidate).get("id").getAsString()))
                        throw new IllegalStateException("Duplicate installed mod");
                } catch(IOException | NullPointerException ignored) { }
            }
        }
    }

    static void install(Path stage, Path game, Selection selection) throws Exception {
        var a=selection.artifact();
        Path old=safeOrigin(game,selection.oldName());
        Path artifact=stage.resolve(a.filename());
        validateOld(old,a.id(),selection.oldHash());
        UpdateManifest.checkArtifact(artifact,a);
        Path backup=stage.resolve(a.id()+".backup");
        Files.copy(old,backup);
        if(!UpdateManifest.sha(backup).equals(selection.oldHash())) throw new IOException("Backup verification failed");
        // Same filename avoids both a missing-mod window and duplicate mod IDs.
        // Prepare a sibling temporary file, then atomically replace. Never delete the working JAR first.
        Path temp=Files.createTempFile(old.getParent(),".vyriv-",".pending");
        try {
            Files.copy(artifact,temp,REPLACE_EXISTING);
            UpdateManifest.checkArtifact(temp,a);
            try(FileChannel channel=FileChannel.open(temp,StandardOpenOption.WRITE)) { channel.force(true); }
            for(int attempt=0;;attempt++) {
                validateOld(old,a.id(),selection.oldHash());
                try { Files.move(temp,old,ATOMIC_MOVE,REPLACE_EXISTING); break; }
                catch(AtomicMoveNotSupportedException error) { throw error; }
                catch(FileSystemException error) {
                    if(attempt>=19) throw error;
                    Thread.sleep(500);
                }
            }
        } finally { Files.deleteIfExists(temp); }
    }

    public static void main(String[] args) {
        if(args.length!=2) return;
        Path stage=Path.of(args[0]).toAbsolutePath().normalize();
        try {
            if(!UpdateManifest.sha(stage.resolve("plan.json")).equals(args[1])) throw new IOException("Installation plan was modified");
            run(stage,UpdateManifest.trustedKey());
        }
        catch(Exception error) {
            if (stage.getFileName().toString().startsWith("install-") && Files.isRegularFile(stage.resolve("plan.json"),LinkOption.NOFOLLOW_LINKS))
                try { save(stage.resolve("failure.json"),Map.of("message",error.toString())); } catch(Exception ignored) {}
        }
    }

    static void run(Path stage, java.security.PublicKey key) throws Exception {
            Plan plan=UpdateManifest.JSON.fromJson(Files.readString(stage.resolve("plan.json")),Plan.class);
            Path game=Path.of(plan.gameDir()).toRealPath();
            if(!stage.getParent().equals(game.resolve("config/vyriv-updater")) || !stage.toRealPath().equals(stage) || Files.isSymbolicLink(stage)) throw new IOException("Invalid staging path");
            var payload=UpdateManifest.verify(plan.envelope(),key,System.currentTimeMillis());
            if(plan.items().isEmpty() || plan.items().size()>2 || Math.abs(System.currentTimeMillis()-plan.consentAt())>120000) throw new IOException("Invalid consent");
            Set<String> ids=new HashSet<>();
            for(var selection:plan.items()) {
                if(!ids.add(selection.id()) || !selection.id().equals(selection.artifact().id()) || !payload.entries().contains(selection.artifact()))
                    throw new IOException("Unauthorized selection");
                Path old=safeOrigin(game,selection.oldName());
                validateOld(old,selection.id(),selection.oldHash());
                String installed=UpdateManifest.metadata(old).get("version").getAsString();
                var a=selection.artifact();
                Integer comparison=UpdateManifest.compareVersions(installed,a.version());
                if(!installed.endsWith("+"+a.game()) || comparison==null || comparison>=0)
                    throw new IOException("Incompatible or non-upgrade installation target");
                UpdateManifest.checkArtifact(stage.resolve(a.filename()),a);
            }
            var parent=ProcessHandle.of(plan.pid()).orElseThrow();
            if(!parent.info().startInstant().orElseThrow().equals(Instant.parse(plan.start()))) throw new IOException("Process identity mismatch");
            try(var channel=FileChannel.open(game.resolve("config/vyriv-updater/install.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);
                var lock=channel.tryLock()) {
                if(lock==null) throw new IOException("Another installation is pending");
                save(stage.resolve("ready.json"),Map.of("ready",true));
                parent.onExit().get(48,TimeUnit.HOURS);
                List<Result> results=new ArrayList<>();
                for(var selection:plan.items()) {
                    var a=selection.artifact();
                    try { install(stage,game,selection); results.add(new Result(a.id(),a.version()+"+"+a.game(),true,"Installed",a.changelog())); }
                    catch(Exception error) { results.add(new Result(a.id(),a.version()+"+"+a.game(),false,error.toString(),"")); }
                    save(stage.resolve("result.json"),results);
                }
            }
    }
}
