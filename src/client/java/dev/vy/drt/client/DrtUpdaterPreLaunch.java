package dev.vy.drt.client;

import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;
import dev.vy.updater.UpdateManifest;

public final class DrtUpdaterPreLaunch implements PreLaunchEntrypoint {
    @Override public void onPreLaunch() {
        if(UpdateManifest.reserveFixed(System.getProperties(), "drt")) {
            try {
                var root=net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().toRealPath().resolve("config/vyriv-updater");
                java.nio.file.Files.createDirectories(root);
                dev.vy.updater.InstallWorker.holdLifetimeLock(root.resolve("game.lock"),true);
            } catch(java.io.IOException error) {
                throw new IllegalStateException("Cannot acquire Minecraft updater session lock; an installation may be running",error);
            }
        }
    }
}
