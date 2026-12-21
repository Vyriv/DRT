package dev.vy.updater;

import static dev.vy.updater.UpdaterUi.*;
import static dev.vy.updater.UpdaterNavigation.*;
import com.google.gson.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.metadata.version.VersionPredicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.util.Util;

/** One session coordinator with the lifetime-lock installation protocol. */
public final class SharedUpdaterV3 {
    private record Offer(UpdateManifest.Artifact artifact, String current, Path old, String restriction) {}
    private static final List<Offer> offers=new ArrayList<>();
    private static final Set<String> selected=new HashSet<>();
    private static final List<InstallWorker.Result> post=new ArrayList<>();
    private static final Set<Path> postReceipts=new HashSet<>();
    private static final List<Hit> hits=new ArrayList<>();
    private static final ExecutorService worker=Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r,"vyriv-updater");t.setDaemon(true);return t;});
    private static volatile String status="";
    private static volatile String failure="";
    private static volatile String failureMod="";
    private record Transfer(String id,long received,long total,String phase) {}
    private static volatile List<Transfer> transfers=List.of();
    private static double mouseX,mouseY;
    private record NotesKey(String text,int width,String id,String version) {}
    private static final Map<NotesKey,Notes> notesCache=new HashMap<>();
    private static volatile boolean busy,ready;
    private static boolean dismissed,initialized;
    private static UpdateManifest.Envelope envelope;
    private static Path root;
    private static UpdaterNavigation reading;
    private static final Map<String,PopupLayout.NoteArea> scrollAreas=new LinkedHashMap<>();
    private static Object renderedScreen;
    private static PopupLayout.Viewport viewport;
    private record Hit(int x,int y,int w,int h,Runnable action) {
        boolean contains(double mx,double my){return new Rect(x,y,w,h).contains(mx,my);}
    }

    public static void initialize(CompletableFuture<JsonObject> metadata) {
        if(initialized) return;
        initialized=true;
        root=FabricLoader.getInstance().getGameDir().resolve("config/vyriv-updater");
        worker.execute(()->{
            try {
                readPost();
                var key=UpdateManifest.trustedKey();
                JsonObject response=metadata.get(30,TimeUnit.SECONDS);
                if(response==null || !response.has("signedManifest")) return;
                var signed=UpdateManifest.JSON.fromJson(response.get("signedManifest"),UpdateManifest.Envelope.class);
                var payload=UpdateManifest.verify(signed,key,System.currentTimeMillis());
                String game=FabricLoader.getInstance().getModContainer("minecraft").orElseThrow().getMetadata().getVersion().getFriendlyString();
                JsonObject skips=Files.exists(root.resolve("skipped.json")) ? JsonParser.parseString(Files.readString(root.resolve("skipped.json"))).getAsJsonObject():new JsonObject();
                List<Offer> found=new ArrayList<>();
                for(var artifact:payload.entries()) {
                    if(!artifact.game().equals(game) || !compatible(artifact)) continue;
                    var container=FabricLoader.getInstance().getModContainer(artifact.id()).orElse(null);
                    if(container==null) continue;
                    String current=container.getMetadata().getVersion().getFriendlyString();
                    if(!outdated(current,artifact.version()) || skips.has(artifact.id()) && skips.get(artifact.id()).getAsString().equals(artifact.release())) continue;
                    Path old=null; String restriction="";
                    try {
                        var paths=container.getOrigin().getPaths();
                        if(paths.size()!=1) throw new IllegalStateException("Non-standalone mod");
                        old=paths.getFirst().toRealPath();
                        if(!old.equals(InstallWorker.safeOrigin(FabricLoader.getInstance().getGameDir().toRealPath(),old.getFileName().toString())))
                            throw new IllegalStateException("Non-standalone mod");
                    } catch(Exception error) { old=null; restriction="Use your launcher or download page"; }
                    found.add(new Offer(artifact,current,old,restriction));
                }
                Minecraft.getInstance().execute(()->{
                    envelope=signed; offers.addAll(found);
                    for(var offer:found) selected.add(offer.artifact().id());
                });
            } catch(Exception failure) {
                System.getLogger("Vyriv updater").log(System.Logger.Level.WARNING,"Signed update check unavailable",failure);
            }
        });
    }

    static boolean outdated(String installed,String latest) {
        Integer comparison=UpdateManifest.compareVersions(installed,latest);
        return comparison!=null && comparison<0;
    }

    private static void readPost() throws Exception {
        if(!Files.isDirectory(root)) return;
        try(var dirs=Files.list(root)) {
            for(Path dir:dirs.filter(Files::isDirectory).toList()) {
                Path result=dir.resolve("result.json"), shown=dir.resolve("shown.json");
                if(Files.exists(shown)||!Files.isRegularFile(dir.resolve("plan.json"))) continue;
                List<InstallWorker.Result> loaded=new ArrayList<>();
                try {
                    var plan=UpdateManifest.JSON.fromJson(Files.readString(dir.resolve("plan.json")),InstallWorker.Plan.class);
                    var signed=UpdateManifest.verify(plan.envelope(),UpdateManifest.trustedKey(),plan.consentAt());
                    for(var selection:plan.items()) {
                        var a=selection.artifact();
                        if(!signed.entries().contains(a)) continue;
                        var container=FabricLoader.getInstance().getModContainer(a.id()).orElse(null);
                        if(container==null || !container.getMetadata().getVersion().getFriendlyString().equals(a.version()+"+"+a.game())) continue;
                        var paths=container.getOrigin().getPaths();
                        if(paths.size()!=1 || !UpdateManifest.sha(paths.getFirst()).equals(a.sha256())) continue;
                        if(!Files.exists(dir.resolve("ready.json"))) continue;
                        loaded.add(new InstallWorker.Result(a.id(),a.version()+"+"+a.game(),true,"Installed",a.changelog()));
                    }
                    if(Files.exists(result)||Files.exists(dir.resolve("failure.json"))) {
                        for(var selection:plan.items()) {
                            var a=selection.artifact();
                            if(!signed.entries().contains(a) || loaded.stream().anyMatch(r->r.id().equals(a.id()))) continue;
                            loaded.add(new InstallWorker.Result(a.id(),a.version()+"+"+a.game(),false,
                                "Update did not install. Check the updater log or use the download page.",""));
                        }
                    }
                }catch(Exception ignored){continue;}
                if(!loaded.isEmpty()) Minecraft.getInstance().execute(()->{
                    for(var item:loaded) if(post.stream().noneMatch(r->r.id().equals(item.id())&&r.version().equals(item.version()))) post.add(item);
                    postReceipts.add(shown);
                });
            }
        }
    }

    public static boolean hasSignedUpdates(){return !offers.isEmpty();}
    public static boolean active(){return !dismissed && (!offers.isEmpty()||!post.isEmpty());}
    public static boolean click(Object screen,double x,double y,boolean left){
        if(!active()) return false;
        if(left && renderedScreen==screen && viewport!=null) for(Hit hit:List.copyOf(hits)) if(hit.contains(viewport.x(x),viewport.y(y))){hit.action().run();break;}
        return true;
    }
    public static boolean scroll(double x,double y,double dy) {
        if(active() && viewport!=null) {
            mouseX=viewport.x(x);
            mouseY=viewport.y(y);
        }
        return scroll(dy);
    }
    public static boolean scroll(double dy){
        if(!active())return false;
        for(var entry:scrollAreas.entrySet()){
            var area=entry.getValue();
            if(area.contains(mouseX,mouseY)){
                String id=entry.getKey();
                reading.scroll(id,area,dy);
                break;
            }
        }
        return true;
    }
    public static boolean key(int key){if(!active())return false;if(key==InputConstants.KEY_ESCAPE&&!busy) dismiss();return true;}
    private static void acknowledgePost(){
        var receipts=List.copyOf(postReceipts);postReceipts.clear();
        worker.execute(()->{for(Path receipt:receipts)try{InstallWorker.save(receipt,Map.of("shown",true));}catch(Exception ignored){}});
    }
    private static void dismiss(){
        acknowledgePost();
        dismissed=true;
        if(ready && Minecraft.getInstance().player!=null) Minecraft.getInstance().player.sendSystemMessage(Component.literal("[VyAddons] Your updates will be installed when you close Minecraft."));
    }
    private static void skip(){
        var copy=List.copyOf(offers);
        var chosen=Set.copyOf(selected);
        worker.execute(()->{
            try{
                Files.createDirectories(root);
                Path path=root.resolve("skipped.json");
                JsonObject skips=Files.exists(path)?JsonParser.parseString(Files.readString(path)).getAsJsonObject():new JsonObject();
                for(var o:copy) if(chosen.contains(o.artifact().id())) skips.addProperty(o.artifact().id(),o.artifact().release());
                InstallWorker.save(path,skips);
            }catch(Exception e){System.getLogger("Vyriv updater").log(System.Logger.Level.WARNING,"Unable to save skip",e);}
        });
        dismiss();
    }
    private static void pages(){
        for(var o:offers) if(o.old()==null||selected.isEmpty()||selected.contains(o.artifact().id())) openPage(o.artifact().id());
    }
    private static void openPage(String id) {
        String url="https://modrinth.com/mod/"+id;
        //? if >=26.3 {
        /*org.lwjgl.sdl.SDLMisc.SDL_OpenURL(url);
        *///?} else {
        Util.getPlatform().openUri(java.net.URI.create(url));
        //?}
    }
    private static void start(){
        if(busy||ready||selected.isEmpty())return;
        List<Offer> jobs=offers.stream().filter(o->selected.contains(o.artifact().id())&&o.old()!=null).toList();
        if(jobs.isEmpty())return;
        failure="";
        failureMod="";
        transfers=jobs.stream().map(o->new Transfer(o.artifact().id(),0,o.artifact().size(),"Waiting")).toList();
        busy=true;
        status="Preparing downloads";
        worker.execute(()->{
            try {
                status="Verifying signed update manifest";
                UpdateManifest.verify(envelope,UpdateManifest.trustedKey(),System.currentTimeMillis());
                status="Creating installation staging directory";
                Files.createDirectories(root);
                Path stage=Files.createTempDirectory(root,"install-");
                List<InstallWorker.Selection> items=new ArrayList<>();
                for(var job:jobs) {
                    var a=job.artifact();
                    failureMod=label(a.id());
                    status="Checking installed "+label(a.id())+" JAR";
                    Path old=InstallWorker.safeOrigin(FabricLoader.getInstance().getGameDir().toRealPath(),job.old().getFileName().toString());
                    String oldHash=UpdateManifest.sha(old);
                    Path downloaded=stage.resolve(a.filename());
                    status="Downloading "+label(a.id());
                    progress(a.id(),0,a.size(),"Downloading");
                    UpdateManifest.download(a, downloaded,bytes->progress(a.id(),bytes,a.size(),"Downloading"));
                    status="Verifying "+label(a.id());
                    progress(a.id(),a.size(),a.size(),"Verifying");
                    JsonObject meta=UpdateManifest.checkArtifact(downloaded,a);
                    checkCompatibility(meta);
                    items.add(new InstallWorker.Selection(a.id(),old.getFileName().toString(),oldHash,a));
                    status="Staged "+label(a.id());
                    progress(a.id(),a.size(),a.size(),"Verified and staged");
                }
                status="Extracting installation helper";
                failureMod="Installation helper";
                Path helper=stage.resolve("worker.jar");
                try(var input=UpdateManifest.class.getResourceAsStream("worker.jar")){
                    if(input==null)throw new IllegalStateException("Missing installation helper");
                    Files.copy(input,helper);
                }
                status="Acquiring Minecraft lifetime lock";
                InstallWorker.holdLifetimeLock(stage.resolve("minecraft.lock"),false);
                var process=ProcessHandle.current();
                status="Writing installation plan";
                InstallWorker.save(stage.resolve("plan.json"),new InstallWorker.Plan(process.pid(),process.info().startInstant().map(java.time.Instant::toString).orElse(null),
                    System.currentTimeMillis(),FabricLoader.getInstance().getGameDir().toRealPath().toString(),envelope,items));
                Path java=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java");
                status="Launching installation helper";
                Process child=new ProcessBuilder(java.toString(),"-jar",helper.toString(),stage.toString(),UpdateManifest.sha(stage.resolve("plan.json"))).directory(stage.toFile())
                    .redirectErrorStream(true).redirectOutput(stage.resolve("helper.log").toFile()).start();
                status="Waiting for installation helper acknowledgement";
                failureMod="Installation helper";
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                while(!Files.exists(stage.resolve("ready.json")) && child.isAlive() && System.nanoTime()<deadline) Thread.sleep(100);
                if(!Files.exists(stage.resolve("ready.json"))||!child.isAlive()) { child.destroyForcibly(); throw new IllegalStateException("Installation helper did not acknowledge; see "+stage.resolve("helper.log")); }
                status="Accepting installation helper";
                InstallWorker.save(stage.resolve("accepted.json"),Map.of("accepted",true));
                ready=true; status="";
            } catch(Exception error){
                System.getLogger("Vyriv updater").log(System.Logger.Level.WARNING,"Update staging failed during "+status,error);
                failure=explain(error);
            }
            finally{busy=false;}
        });
    }
    private static boolean compatible(UpdateManifest.Artifact a) {
        try {
            for(var rule:Map.of("minecraft",a.gameRange(),"fabricloader",a.loaderRange(),"java",a.javaRange()).entrySet()) {
                Version installed=FabricLoader.getInstance().getModContainer(rule.getKey()).orElseThrow().getMetadata().getVersion();
                if(!VersionPredicate.parse(rule.getValue()).test(installed))return false;
            }
            return true;
        }catch(Exception error){return false;}
    }

    private static void checkCompatibility(JsonObject meta) throws Exception {
        JsonObject dependencies=meta.getAsJsonObject("depends");
        for(String id:List.of("minecraft","fabricloader","java","fabric-api")) {
            if(!dependencies.has(id))throw new IllegalStateException("Missing compatibility declaration: "+id);
            Version version=FabricLoader.getInstance().getModContainer(id).orElseThrow().getMetadata().getVersion();
            JsonElement rule=dependencies.get(id);
            boolean match=false;
            if(rule.isJsonArray()) for(JsonElement value:rule.getAsJsonArray()) match |= VersionPredicate.parse(value.getAsString()).test(version);
            else match=VersionPredicate.parse(rule.getAsString()).test(version);
            if(!match)throw new IllegalStateException("Incompatible "+id);
        }
    }
    private static String label(String id){return id.equals("betterpv")?"BetterPV":"DRT";}
    private static void progress(String id,long received,long total,String phase){
        transfers=transfers.stream().map(row->row.id().equals(id)?new Transfer(id,received,total,phase):row).toList();
    }

    private static String explain(Exception error) {
        String message=String.valueOf(error.getMessage()).toLowerCase(Locale.ROOT);
        if(message.contains("checksum")||message.contains("identity"))return "The downloaded file failed verification.";
        if(message.contains("expired")||message.contains("signature"))return "The update information could not be verified. Check again next launch.";
        if(message.contains("helper"))return "Minecraft could not prepare the installation helper.";
        if(message.contains("space")||message.contains("disk"))return "There is insufficient writable space for the update.";
        if(message.contains("compatib"))return "The downloaded release is incompatible with this installation.";
        if(message.contains("managed")||message.contains("restricted"))return "This installation is managed or restricted. Use your launcher.";
        return "The update could not be downloaded or prepared. Please try again.";
    }

    private static final UpdaterNavigation navigation=new UpdaterNavigation();
    private static final UpdaterNavigation resultsNavigation=new UpdaterNavigation();
    private static Font cachedFont;
    private record Entry(String id,String current,String version,String notes) {
        String transition() { return current.isEmpty()?version:current+" \u2192 "+version; }
    }

    private static Notes notes(Font f,String value,int width,String id,String version) {
        if(cachedFont!=f || notesCache.size()>32) {
            cachedFont=f;
            notesCache.clear();
        }
        return notesCache.computeIfAbsent(new NotesKey(value,width,id,version),
            key->UpdaterUi.wrap(f,key.text(),width,id,version));
    }

    private static boolean hover(int x,int y,int w,int h) {
        return mouseX>=x && mouseX<x+w && mouseY>=y && mouseY<y+h;
    }

    private static void button(GuiGraphicsExtractor g,Font f,String title,int x,int y,int w,
                               boolean enabled,boolean primary,Runnable action) {
        boolean over=enabled && hover(x,y,w,17);
        box(g,x,y,w,17,over?HOVER:BUTTON,over||primary&&enabled?ACCENT:BORDER);
        centered(g,f,title,x+w/2,y+5,!enabled?MUTED:over?WHITE:primary?ACCENT:TEXT);
        if(enabled)hits.add(new Hit(x,y,w,17,action));
    }

    private static void link(GuiGraphicsExtractor g,Font f,String title,int x,int y,boolean enabled,Runnable action) {
        int w=f.width(title);
        text(g,f,title,x,y,enabled&&hover(x,y-2,w,12)?ACCENT:MUTED);
        if(enabled)hits.add(new Hit(x,y-2,w,12,action));
    }

    public static void drawPopup(Object screen,GuiGraphicsExtractor g,Font f,int width,int height,int mx,int my) {
        if(!active())return;
        hits.clear();
        scrollAreas.clear();
        renderedScreen=screen;
        g.nextStratum();
        try {g.blurBeforeThisStratum();}catch(IllegalStateException alreadyBlurred){/* Another renderer reserved the blur. */}
        g.fill(0,0,width,height,0x99000000);
        var window=Minecraft.getInstance().getWindow();
        viewport=PopupLayout.Viewport.of(width,height,window.getWidth(),window.getHeight());
        mouseX=viewport.x(mx);
        mouseY=viewport.y(my);
        var pose=g.pose();
        pose.pushMatrix();
        try {
            pose.scale(viewport.scaleX(),viewport.scaleY());
            if(ready)drawReady(g,f);
            else if(!failure.isEmpty())drawFailure(g,f);
            else if(busy)drawProgress(g,f,transfers);
            else drawReleases(g,f,!post.isEmpty());
        } finally {pose.popMatrix();}
    }

    private static void header(GuiGraphicsExtractor g,Font f,PopupLayout l,String title,String description,int color) {
        int x=l.x()+PAD,y=l.y()+PAD;
        box(g,l.x(),l.y(),l.panelWidth(),l.panelHeight(),PANEL,BORDER);
        bold(g,f,title,x,y,WHITE);
        if(description!=null)text(g,f,description,x,y+14,color);
        int divider=l.contentTop()-5;
        g.fill(x,divider,l.x()+l.panelWidth()-PAD,divider+1,BORDER);
    }

    private static void drawReleases(GuiGraphicsExtractor g,Font f,boolean results) {
        List<Entry> entries=new ArrayList<>();
        List<String> failed=new ArrayList<>();
        if(results) {
            for(var row:post) {
                if(row.installed())entries.add(new Entry(row.id(),"",row.version(),row.changelog()));
                else failed.add(label(row.id()));
            }
        }else for(var offer:offers) {
            var a=offer.artifact();
            String warning=offer.old()==null?offer.restriction()+"\n":"";
            entries.add(new Entry(a.id(),offer.current().split("\\+",2)[0],a.version(),warning+a.changelog()));
        }
        String problem="Failed to install "+String.join(" and ",failed)+".";
        if(entries.isEmpty()) {
            var l=PopupLayout.fit(viewport,336,STATUS_HEADER,30,DONE,false);
            header(g,f,l,"Update failed",problem,RED);
            text(g,f,"Check the updater log or use the download page.",l.x()+PAD,l.contentTop()+8,TEXT);
            done(g,f,l);
            return;
        }
        boolean combined=entries.size()>1;
        var tabs=results?resultsNavigation:navigation;
        String activeId=tabs.current(entries.stream().map(Entry::id).toList());
        Entry active=entries.stream().filter(e->e.id().equals(activeId)).findFirst().orElseThrow();
        int transitionWidth=entries.stream().mapToInt(e->f.width(e.transition())).max().orElse(0);
        int width=PopupLayout.width(viewport,combined?WIDTH:370);
        var columns=UpdaterNavigation.columns(width,combined,transitionWidth);
        Notes block=notes(f,active.notes(),columns.bodyWidth(),active.id(),active.version());
        var l=UpdaterNavigation.layout(viewport,combined,results,block.height());
        if(results) {
            String installed="Installed "+String.join(" and ",entries.stream().map(e->label(e.id())).toList())+".";
            header(g,f,l,failed.isEmpty()?"Update complete!":"Update failed",
                failed.isEmpty()?installed:installed+" "+problem,failed.isEmpty()?TEXT:RED);
        } else {
            header(g,f,l,"Vy's Addons - Updates available!",null,TEXT);
        }
        int x=l.x()+PAD,y=l.contentTop();
        if(combined) {
            box(g,x,y,columns.selector(),l.contentHeight(),INNER,BORDER);
            int rowY=y+4;
            for(var entry:entries) {
                int rx=x+4,rw=columns.selector()-8;
                boolean selectedTab=entry.id().equals(activeId);
                boolean over=hover(rx,rowY,rw,30);
                box(g,rx,rowY,rw,30,selectedTab?PANEL:over?HOVER:TAB,selectedTab||over?ACCENT:BORDER);
                if(!results)checkbox(g,rx+5,rowY+4,entry.id());
                bold(g,f,label(entry.id()),rx+(results?5:20),rowY+6,brand(entry.id()));
                transition(g,f,entry,rx+5,rowY+18);
                // Checkbox hits are registered first. A click dispatches exactly one action.
                hits.add(new Hit(rx,rowY,rw,30,()->tabs.select(entry.id())));
                rowY+=34;
            }
            x+=columns.selector()+GAP;
        }
        int right=x+columns.reader();
        box(g,x,y,columns.reader(),l.contentHeight(),INNER,BORDER);
        if(!combined&&!results)checkbox(g,x+6,y+4,active.id());
        bold(g,f,label(active.id()),x+(!combined&&!results?21:7),y+6,brand(active.id()));
        if(combined)text(g,f,active.version(),right-7-f.width(active.version()),y+6,ACCENT);
        else transition(g,f,active,right-7-transitionWidth,y+6);
        g.fill(x+6,y+17,right-6,y+18,BORDER);
        drawNotes(g,f,active.id(),block,x+7,y+25,columns.bodyWidth(),l.contentHeight()-NOTES_INSET);
        if(results)done(g,f,l);
        else actions(g,f,l);
    }

    private static void transition(GuiGraphicsExtractor g,Font f,Entry entry,int x,int y) {
        if(!entry.current().isEmpty()) {
            String prefix=entry.current()+" \u2192 ";
            text(g,f,prefix,x,y,MUTED);
            x+=f.width(prefix);
        }
        text(g,f,entry.version(),x,y,ACCENT);
    }

    private static void checkbox(GuiGraphicsExtractor g,int x,int y,String id) {
        boolean checked=selected.contains(id);
        box(g,x,y,11,11,checked?0xFF2A3A55:BUTTON,hover(x,y,11,11)?WHITE:checked?ACCENT:BORDER);
        if(checked)check(g,x,y,WHITE);
        hits.add(new Hit(x,y,11,11,()->UpdaterNavigation.toggle(selected,id)));
    }

    private static void drawNotes(GuiGraphicsExtractor g,Font f,String id,Notes notes,int x,int y,int w,int h) {
        if(h<=0)return;
        var area=new PopupLayout.NoteArea(x,y,w+6,h,notes.height());
        reading=post.isEmpty()?navigation:resultsNavigation;
        int offset=reading.offset(id,area);
        scrollAreas.put(id,area);
        int row=y-offset;
        g.enableScissor(x-1,y,x+w+1,y+h);
        try {
            for(var note:notes.lines()) {
                if(row>=y+h)break;
                if(note.line()!=null&&row+note.height()>y) {
                    if(note.bullet())g.fill(x+2,row+3,x+5,row+6,MUTED);
                    g.text(f,note.line(),x+note.indent(),row,note.title()?WHITE:TEXT,true);
                }
                row+=note.height();
            }
        }finally{g.disableScissor();}
        if(area.maxScroll()>0) {
            int thumb=y+area.thumbOffset(offset);
            g.fill(x+w+4,y,x+w+6,y+h,0x662A2A35);
            g.fill(x+w+4,thumb,x+w+6,thumb+area.thumbHeight(),ACCENT);
        }
    }

    private static void done(GuiGraphicsExtractor g,Font f,PopupLayout l) {
        button(g,f,"Done",l.x()+PAD,l.y()+l.panelHeight()-25,l.panelWidth()-2*PAD,true,true,()->{
            acknowledgePost();
            post.clear();
            scrollAreas.clear();
            if(offers.isEmpty())dismiss();
        });
    }

    private static void actions(GuiGraphicsExtractor g,Font f,PopupLayout l) {
        int left=l.x()+PAD, right=l.x()+l.panelWidth()-PAD;
        int y=l.y()+l.panelHeight()-FOOTER+8;
        int half=(right-left-GAP)/2;
        boolean canUpdate=offers.stream().anyMatch(o->o.old()!=null&&selected.contains(o.artifact().id()));
        button(g,f,"Update selected ("+selected.size()+")",left,y,half,canUpdate,true,SharedUpdaterV3::start);
        button(g,f,"Open download pages",left+half+GAP,y,right-left-half-GAP,true,false,SharedUpdaterV3::pages);
        link(g,f,"Remind me next launch",left,y+25,true,SharedUpdaterV3::dismiss);
        String skip=selected.size()>1?"Skip versions":"Skip version";
        link(g,f,skip,right-f.width(skip),y+25,!selected.isEmpty(),SharedUpdaterV3::skip);
    }

    private static void drawProgress(GuiGraphicsExtractor g,Font f,List<Transfer> rows) {
        var l=PopupLayout.fit(viewport,324,STATUS_HEADER,rows.size()*34,23,false);
        header(g,f,l,"Preparing your updates",status,TEXT);
        int left=l.x()+PAD,w=l.panelWidth()-2*PAD,y=l.contentTop();
        for(var row:rows) {
            box(g,left,y,w,29,INNER,BORDER);
            bold(g,f,label(row.id()),left+6,y+5,brand(row.id()));
            text(g,f,row.phase(),left+w-6-f.width(row.phase()),y+5,row.phase().startsWith("Verified")?GREEN:TEXT);
            bar(g,left+6,y+18,w-12,0xFF363646);
            int fill=(int)Math.round((w-12)*Math.clamp((double)row.received()/row.total(),0,1));
            bar(g,left+6,y+18,fill,0xFF3D8B5A);
            y+=34;
        }
        centered(g,f,"Keep Minecraft open until the updates are ready.",l.x()+l.panelWidth()/2,y+3,MUTED);
    }

    private static void drawReady(GuiGraphicsExtractor g,Font f) {
        var l=PopupLayout.fit(viewport,324,STATUS_HEADER,26,48,false);
        String mods=String.join(" and ",transfers.stream().map(t->label(t.id())).toList());
        header(g,f,l,"Updates ready!",mods+" ready to install",GREEN);
        int right=l.x()+l.panelWidth()-PAD,left=l.x()+PAD,y=l.contentTop();
        check(g,right-12,l.y()+6,GREEN);
        centered(g,f,"Your updates will be installed when Minecraft closes.",(left+right)/2,y+5,TEXT);
        int half=(right-left-GAP)/2;
        button(g,f,"Close game now",left,y+26,half,true,true,()->Minecraft.getInstance().stop());
        button(g,f,"Restart later",left+half+GAP,y+26,right-left-half-GAP,true,false,SharedUpdaterV3::dismiss);
        centered(g,f,"Launch Minecraft normally after closing.",(left+right)/2,y+56,MUTED);
    }

    private static void drawFailure(GuiGraphicsExtractor g,Font f) {
        int width=PopupLayout.width(viewport,336);
        Notes block=notes(f,failure+" The existing installation remains safe.",width-24,"","");
        var l=PopupLayout.fit(viewport,width,STATUS_HEADER,block.height()+10,FOOTER,false);
        header(g,f,l,"Update failed",failureMod,RED);
        int left=l.x()+PAD,inner=width-2*PAD,half=(inner-GAP)/2;
        drawNotes(g,f,"failure",block,left,l.contentTop()+5,width-24,l.contentHeight()-10);
        int y=l.y()+l.panelHeight()-FOOTER+8;
        button(g,f,"Try again",left,y,half,true,true,SharedUpdaterV3::start);
        button(g,f,"Open download pages",left+half+GAP,y,inner-half-GAP,true,false,SharedUpdaterV3::pages);
        link(g,f,"Remind me next launch",left,y+25,true,SharedUpdaterV3::dismiss);
    }
}
