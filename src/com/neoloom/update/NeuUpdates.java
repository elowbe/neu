package com.neoloom.update;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import javax.swing.SwingUtilities;

import org.json.JSONObject;

import com.jinteractive.gui.Display;
import com.loom.LoomSettings;
import com.loom.NeuDistribution;
import com.neoloom.gui.NeuModal;
import com.neoloom.main.Neu;
import com.neoloom.main.NeuFiles;
import com.neoloom.update.GitHubReleases.Asset;
import com.neoloom.update.GitHubReleases.Build;

/** Editor-only update controls. Network and file work run off the UI thread. */
public final class NeuUpdates implements AutoCloseable {
    private static final String NIGHTLIES = "include_nightly_updates";
    private static final Build CURRENT = currentBuild();
    private final Neu editor;
    private final BooleanSupplier safeToRestart;
    private final DesktopInstall install = DesktopInstall.current();
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("Neu updates").factory());
    private boolean nightlies;
    private boolean busy;
    private String offered;

    public NeuUpdates(Neu editor, JSONObject settings, BooleanSupplier safeToRestart) {
        this.editor = editor;
        this.safeToRestart = safeToRestart;
        nightlies = includeNightlies(settings);
    }

    static boolean includeNightlies(JSONObject settings) {
        return Boolean.TRUE.equals(settings.opt(NIGHTLIES));
    }

    private static Build currentBuild() {
        try (var input = NeuUpdates.class.getResourceAsStream("/version.properties")) {
            return Build.read(input);
        } catch (IOException e) {
            return new Build("", "", "", "");
        }
    }

    public static String displayVersion() {
        return NeuDistribution.VERSION + (CURRENT.nightly() ? " nightly" : "");
    }

    public static String versionDetails() {
        return displayVersion() + (CURRENT.configured() ? "  •  " + CURRENT.timestamp() : "");
    }

    public void start() {
        if (install != null && CURRENT.configured()) {
            worker.scheduleWithFixedDelay(() -> SwingUtilities.invokeLater(() -> check(false)), 15, 21600, TimeUnit.SECONDS);
        }
    }

    public void settings() {
        if (!available()) return;
        if (busy) {
            message("Wait for the current update check or download to finish.");
            return;
        }
        String message = "Neu is set to " + (nightlies ? "include nightly builds" : "check for stable releases only")
                + ".\n\nNightly builds are previews and may be less reliable. "
                + "Neu asks before installing and restarting. Switching back to stable waits for a newer stable build.";
        NeuModal.choose(editor, "Update Settings", message, choice -> {
            if (choice != 0 && choice != 1) return;
            boolean selected = choice == 1;
            try {
                LoomSettings.edit(json -> json.put(NIGHTLIES, selected));
                nightlies = selected;
                check(true);
            } catch (IllegalStateException e) {
                message("Could not save update settings. Check the data folder permissions.");
            }
        }, "Stable Only", "Include Nightlies", "Cancel");
    }

    private boolean available() {
        if (install != null && CURRENT.configured()) return true;
        message("Automatic updates are available in the desktop ZIPs on GitHub Releases. "
                + "For a source build, rebuild the project with Maven.");
        return false;
    }

    public void check(boolean interactive) {
        if (worker.isShutdown()) return;
        if (busy) {
            if (interactive) message("An update check or download is in progress.");
            return;
        }
        if (!available()) return;
        busy = true;
        boolean previews = nightlies;
        NeuModal checking = interactive ? NeuModal.progress(editor, "Check for Updates", "Checking GitHub Releases…") : null;
        if (checking != null) checking.updateProgress(-1, "Looking for a compatible desktop build…");
        worker.execute(() -> {
            try {
                Asset asset = GitHubReleases.check(CURRENT, install.platform(), previews);
                SwingUtilities.invokeLater(() -> {
                    if (checking != null) checking.destroy();
                    offer(asset, interactive, previews);
                });
            } catch (Exception error) {
                SwingUtilities.invokeLater(() -> {
                    if (checking != null) checking.destroy();
                    busy = false;
                    if (interactive && !worker.isShutdown()) message("Could not check GitHub Releases. " + error.getMessage());
                });
            }
        });
    }

    private void offer(Asset asset, boolean interactive, boolean previews) {
        busy = false;
        if (worker.isShutdown() || previews != nightlies) return;
        if (asset == null) {
            if (interactive) message("No newer " + (nightlies ? "stable or nightly" : "stable")
                    + " release is available for " + install.platform() + ".");
            return;
        }
        if (!interactive && (asset.build().tag().equals(offered) || Display.getFocused() instanceof NeuModal)) return;
        offered = asset.build().tag();
        busy = true;
        String version = asset.build().nightly() ? asset.build().version() + " nightly " + asset.build().timestamp()
                : asset.build().version();
        NeuModal.choose(editor, "Update " + NeuDistribution.NAME,
                "Version " + version + " is available from " + CURRENT.repository() + " on GitHub.\n\n"
                + "Neu will download and verify " + (asset.size() / 1048576) + " MB, replace the entire app folder "
                + "and restart. Keep your projects outside the app folder.", choice -> {
                    busy = false;
                    if (choice == 1 && canRestart()) download(asset);
                }, "Later", "Install and Restart");
    }

    private boolean canRestart() {
        if (!safeToRestart.getAsBoolean()) {
            message("Save your changes and stop running graphs first. Then choose Help → Check for Updates.");
            return false;
        }
        return true;
    }

    private void download(Asset asset) {
        busy = true;
        NeuModal progress = NeuModal.progress(editor, "Installing Update", "Downloading from GitHub Releases…");
        worker.execute(() -> {
            try {
                if (NeuFiles.root().toPath().toRealPath().startsWith(install.root()))
                    throw new IOException("Move your data folder outside the application before updating.");
                Path stage = install.stage(asset, count -> progress.updateProgress((float) count / asset.size(),
                        count == asset.size() ? "Verifying package…" : (count / 1048576) + " MB downloaded"));
                SwingUtilities.invokeLater(() -> finish(progress, stage));
            } catch (Exception error) {
                SwingUtilities.invokeLater(() -> {
                    busy = false;
                    progress.destroy();
                    if (!worker.isShutdown()) message("Could not install the update. " + error.getMessage()
                            + "\n\nYou can also extract a fresh ZIP from GitHub Releases into a writable folder.");
                });
            }
        });
    }

    private void finish(NeuModal progress, Path stage) {
        progress.destroy();
        busy = false;
        if (!worker.isShutdown() && canRestart()) {
            try {
                install.handOff(stage);
                editor.onWindowClose();
                return;
            } catch (IOException e) {
                message("Could not start the update helper. " + e.getMessage());
            }
        }
        Thread.startVirtualThread(() -> DesktopInstall.discard(stage));
    }

    private void message(String text) {
        NeuModal.message(editor, NeuDistribution.NAME + " Updates", text);
    }

    @Override public void close() { worker.shutdownNow(); }
}
