package dev.vy.drt.client;

import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;
import dev.vy.updater.UpdateManifest;

public final class DrtUpdaterPreLaunch implements PreLaunchEntrypoint {
    @Override public void onPreLaunch() {
        UpdateManifest.reserve(System.getProperties(), "drt");
    }
}
