package dev.vy.updater;

import com.google.gson.*;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.util.*;
import java.util.zip.ZipFile;

public final class UpdateManifest {
    public static final long MAX_BYTES = 64 * 1024 * 1024;
    public record Artifact(String id, String version, String game, String loader, String project,
                           String release, String filename, String url, long size, String sha256, String changelog,
                           String loaderRange, String javaRange, String gameRange) {}
    public record Payload(int schema, long issuedAt, long expiresAt, List<Artifact> entries) {}
    public record Envelope(String payload, String signature) {}
    public static final Gson JSON = new Gson();
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
        .followRedirects(HttpClient.Redirect.NEVER).build();

    /** The established property is also understood by released notification-only clients. */
    public static boolean claim(Properties properties, String modId) {
        if(!Set.of("betterpv","drt").contains(modId))return false;
        return properties.putIfAbsent("vyaddons.updateChecker.v2",modId)==null;
    }

    /** Reserve the established property before legacy client initializers run. */
    public static boolean reserve(Properties properties, String modId) {
        if(!Set.of("betterpv","drt").contains(modId))return false;
        synchronized(properties) {
            if(properties.putIfAbsent("vyaddons.updateChecker.v2",modId)!=null)return false;
            properties.setProperty("vyriv.updater.reserved",modId);
            return true;
        }
    }

    /** Prefer a fixed updater over a previously distributed reservation. */
    public static boolean reserveFixed(Properties properties, String modId) {
        if(!Set.of("betterpv","drt").contains(modId)) return false;
        synchronized(properties) {
            if(properties.containsKey("vyriv.updater.fixed") || properties.containsKey("vyriv.updater.initialized")) return false;
            properties.setProperty("vyriv.updater.fixed",modId);
            properties.setProperty("vyaddons.updateChecker.v2",modId);
            properties.setProperty("vyriv.updater.reserved",modId);
            return true;
        }
    }

    public static boolean claimReserved(Properties properties, String modId) {
        synchronized(properties) {
            if(modId.equals(properties.getProperty("vyriv.updater.reserved")) &&
                modId.equals(properties.getProperty("vyaddons.updateChecker.v2"))) {
                return properties.putIfAbsent("vyriv.updater.initialized",modId)==null;
            }
            return claim(properties,modId);
        }
    }

    public static Integer compareVersions(String left, String right) {
        if(left==null||right==null)return null;
        String[] a=left.trim().replaceFirst("^[vV]","").split("\\+",2)[0].split("-",2);
        String[] b=right.trim().replaceFirst("^[vV]","").split("\\+",2)[0].split("-",2);
        if(!a[0].matches("[0-9]{1,9}(\\.[0-9]{1,9})+")||!b[0].matches("[0-9]{1,9}(\\.[0-9]{1,9})+"))return null;
        String[] x=a[0].split("\\."),y=b[0].split("\\.");
        for(int i=0;i<Math.max(x.length,y.length);i++){
            int cmp=Integer.compare(i<x.length?Integer.parseInt(x[i]):0,i<y.length?Integer.parseInt(y[i]):0);
            if(cmp!=0)return cmp;
        }
        int stable=Boolean.compare(a.length==1,b.length==1);
        if(stable!=0||a.length==1)return stable;
        String[] p=a[1].split("\\."),q=b[1].split("\\.");
        for(int i=0;i<Math.min(p.length,q.length);i++){
            boolean pn=p[i].matches("[0-9]+"),qn=q[i].matches("[0-9]+");
            int cmp=pn&&qn?new java.math.BigInteger(p[i]).compareTo(new java.math.BigInteger(q[i])):
                pn!=qn?Boolean.compare(qn,pn):p[i].compareTo(q[i]);
            if(cmp!=0)return cmp;
        }
        return Integer.compare(p.length,q.length);
    }

    public static String startupPath() {
        try { trustedKey(); return "/v1/updates?manifest=1"; }
        catch(Exception unavailable) { return "/v1/updates"; }
    }

    public static PublicKey trustedKey() throws Exception {
        try (InputStream in = UpdateManifest.class.getResourceAsStream("update-public-key.txt")) {
            if (in == null) throw new GeneralSecurityException("Missing update trust key");
            String value = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).trim();
            if (value.isEmpty()) throw new GeneralSecurityException("Update signing is not configured");
            return KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(value)));
        }
    }

    public static Payload verify(Envelope envelope, PublicKey key, long time) throws Exception {
        byte[] bytes = Base64.getDecoder().decode(envelope.payload());
        if (bytes.length > 200_000) throw new IOException("Manifest too large");
        Signature verifier = Signature.getInstance("Ed25519");
        verifier.initVerify(key);
        verifier.update(bytes);
        if (!verifier.verify(Base64.getDecoder().decode(envelope.signature()))) throw new GeneralSecurityException("Invalid manifest signature");
        Payload payload = JSON.fromJson(new String(bytes, java.nio.charset.StandardCharsets.UTF_8), Payload.class);
        if (payload.schema() != 1 || payload.issuedAt() > time + 60_000 || payload.expiresAt() < time ||
            payload.expiresAt() - payload.issuedAt() > 3600000 || payload.entries().size() > 20) throw new IOException("Invalid or expired manifest");
        Set<String> ids = new HashSet<>();
        for (Artifact a : payload.entries()) {
            validate(a);
            if (!ids.add(a.id() + ":" + a.game())) throw new IOException("Ambiguous release");
        }
        return payload;
    }

    public static void validate(Artifact a) throws IOException {
        String repo, prefix, project;
        if ("betterpv".equals(a.id())) { repo="Vyriv/BetterPV"; prefix="BetterPV"; project="Ti7TY4Io"; }
        else if ("drt".equals(a.id())) { repo="Vyriv/DRT"; prefix="DungeonRunTracker"; project="ZqBAVrEN"; }
        else throw new IOException("Unknown mod");
        if (!a.version().matches("[0-9]{1,9}\\.[0-9]{1,9}\\.[0-9]{1,9}") || !Set.of("26.1.2","26.2","26.3").contains(a.game()) ||
            !"fabric".equals(a.loader()) || !project.equals(a.project()) || !a.release().matches("[0-9]+") ||
            a.loaderRange()==null || a.javaRange()==null || a.gameRange()==null ||
            !a.filename().equals(prefix+"-"+a.version()+"+"+a.game()+".jar") ||
            a.size() <= 0 || a.size() > MAX_BYTES || !a.sha256().matches("[a-f0-9]{64}")) throw new IOException("Invalid release artifact");
        String base = "https://github.com/"+repo+"/releases/download/";
        if (!a.url().equals(base+a.version()+"/"+a.filename().replace("+","%2B")) && !a.url().equals(base+"v"+a.version()+"/"+a.filename().replace("+","%2B")))
            throw new IOException("Untrusted artifact URL");
    }

    public static String sha(Path file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buf = new byte[8192]; int n;
            while ((n=in.read(buf))!=-1) digest.update(buf,0,n);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    public static JsonObject metadata(Path file) throws IOException {
        try (ZipFile zip = new ZipFile(file.toFile())) {
            var entry=zip.getEntry("fabric.mod.json");
            if(entry==null || entry.getSize()>65536) throw new IOException("Missing mod metadata");
            try(var in=zip.getInputStream(entry)) {
                byte[] bytes=in.readNBytes(65537);
                if(bytes.length>65536) throw new IOException("Oversized metadata");
                return JsonParser.parseString(new String(bytes,java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
            }
        }
    }

    public static JsonObject checkArtifact(Path file, Artifact a) throws Exception {
        if (!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS) || Files.size(file)!=a.size() || !sha(file).equals(a.sha256()))
            throw new IOException("Artifact checksum or size mismatch");
        JsonObject meta=metadata(file);
        if (!a.id().equals(meta.get("id").getAsString()) || !(a.version()+"+"+a.game()).equals(meta.get("version").getAsString()))
            throw new IOException("Artifact mod identity mismatch");
        return meta;
    }

    public static void download(Artifact a, Path dest) throws Exception {
        download(a,dest,bytes -> {});
    }

    public static void download(Artifact a, Path dest, java.util.function.LongConsumer progress) throws Exception {
        validate(a);
        URI uri=URI.create(a.url());
        for(int hop=0;hop<5;hop++) {
            var request=HttpRequest.newBuilder(uri).timeout(Duration.ofMinutes(2)).header("User-Agent","VyAddons-Update-Checker/1").GET().build();
            var reply=HTTP.send(request, response -> {
                var delegate=HttpResponse.BodySubscribers.limiting(HttpResponse.BodySubscribers.ofByteArray(),a.size());
                if(response.statusCode()!=200)return delegate;
                return new HttpResponse.BodySubscriber<byte[]>() {
                    private long received;
                    public java.util.concurrent.CompletionStage<byte[]> getBody(){return delegate.getBody();}
                    public void onSubscribe(java.util.concurrent.Flow.Subscription subscription){delegate.onSubscribe(subscription);}
                    public void onNext(List<java.nio.ByteBuffer> buffers){
                        for(var buffer:buffers)received+=buffer.remaining();
                        progress.accept(Math.min(received,a.size()));
                        delegate.onNext(buffers);
                    }
                    public void onError(Throwable error){delegate.onError(error);}
                    public void onComplete(){delegate.onComplete();}
                };
            });
            if (reply.statusCode()>=300 && reply.statusCode()<400) {
                uri=uri.resolve(reply.headers().firstValue("location").orElseThrow(()->new IOException("Release download redirect missing Location header")));
                if (!"https".equals(uri.getScheme()) || uri.getUserInfo()!=null || uri.getPort()!=-1 ||
                    !Set.of("github.com","release-assets.githubusercontent.com","objects.githubusercontent.com").contains(uri.getHost()))
                    throw new IOException("Untrusted download redirect");
                continue;
            }
            if(reply.statusCode()!=200 || reply.body().length!=a.size()) throw new IOException("Incomplete release download");
            Files.write(dest,reply.body(),StandardOpenOption.CREATE_NEW);
            checkArtifact(dest,a);
            return;
        }
        throw new IOException("Too many redirects");
    }
}
