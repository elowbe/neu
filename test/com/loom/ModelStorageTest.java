package com.loom;

import org.junit.jupiter.api.Test;

import com.jinteractive.main.AppDirs;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/** */
public final class ModelStorageTest {
    @Test
    void regression() throws Exception {
        Path scratch = Files.createTempDirectory("model-storage-test-");
        System.setProperty("app.dir", scratch.resolve("app").toString());
        AppDirs.init("Neu");

        ProcessBuilder untouched = new ProcessBuilder("true");
        untouched.environment().remove("HF_HOME");
        ModelStorage.configure(untouched);
        check(!untouched.environment().containsKey("HF_HOME"), "The default leaves process caches alone");
        check(ModelStorage.root().equals(ModelStorage.defaultRoot()), "Default root");
        check(ModelStorage.root().endsWith("models"), "Default stays in application data");

        // A cache like Hugging Face's: a snapshot symlink pointing at a blob.
        Path hub = ModelStorage.dir("system-one", "huggingface", "hub");
        Path blob = Files.writeString(hub.resolve("blob"), "weights");
        Files.createSymbolicLink(hub.resolve("snapshot"), Path.of("blob"));
        Path venv = Files.createDirectories(ModelStorage.defaultRoot().resolve("system-one/lfm3-venv"));

        Path module = Files.writeString(ModelStorage.dir("model-modules", "fixture").resolve("data"), "weights");
        Path target = scratch.resolve("drive/Neu Models");
        ModelStorage.relocate(target, true);
        check(!Files.exists(module) && Files.readString(target.resolve("model-modules/fixture/data")).equals("weights"),
                "Model modules move with the rest of the weights");
        Path moved = target.resolve("system-one/huggingface/hub");
        check(Files.readString(moved.resolve("blob")).equals("weights"), "Weights moved");
        check(Files.isSymbolicLink(moved.resolve("snapshot")), "Symlinks stay links");
        check(Files.readString(moved.resolve("snapshot")).equals("weights"), "Links still resolve");
        check(Files.notExists(blob, LinkOption.NOFOLLOW_LINKS), "Originals removed");
        check(Files.isDirectory(venv), "Python environments stay in application data");
        check(ModelStorage.root().equals(target) && ModelStorage.isCustom(), "Setting switched");

        ProcessBuilder python = new ProcessBuilder("true");
        ModelStorage.configure(python);
        check(python.environment().get("HF_HOME").equals(target.resolve("huggingface").toString()), "HF_HOME follows");
        check(python.environment().get("TORCH_HOME").equals(target.resolve("torch").toString()), "TORCH_HOME follows");
        check(!python.environment().get("HF_TOKEN_PATH").startsWith(target.toString()), "The login stays put");

        ProcessBuilder loggedIn = new ProcessBuilder("true");
        loggedIn.environment().put("HF_HOME", scratch.resolve("own-hf").toString());
        loggedIn.environment().remove("HF_TOKEN_PATH");
        ModelStorage.configure(loggedIn);
        check(loggedIn.environment().get("HF_TOKEN_PATH").equals(scratch.resolve("own-hf/token").toString()),
                "A login under the user's own HF_HOME is kept");
        check(ModelStorage.huggingFaceLogin(java.util.Map.of()).endsWith(".cache/huggingface/token"),
                "Hugging Face's default login");
        check(ModelStorage.installDirectory().equals(target.toString()), "Install folders default to the location");

        // A failed move changes nothing: the destination is a file.
        Path blocked = Files.writeString(scratch.resolve("blocked"), "file");
        try {
            ModelStorage.relocate(blocked, true);
            throw new AssertionError("Moving onto a file must fail");
        } catch (IOException expected) {
            check(ModelStorage.moveStatus().contains("stayed where they were"), "Report the failure");
        }
        check(ModelStorage.root().equals(target) && Files.exists(moved.resolve("blob")), "Failure keeps the old location");

        try {
            ModelStorage.relocate(target.resolve("inner"), true);
            throw new AssertionError("Moving into itself must fail");
        } catch (IOException expected) {
            check(ModelStorage.root().equals(target), "Keep location");
        }

        // An unplugged drive is an error, and is never recreated.
        Path unplugged = scratch.resolve("unplugged");
        Files.move(target, unplugged);
        try {
            ModelStorage.dir("system-one", "huggingface");
            throw new AssertionError("A missing drive must fail");
        } catch (IOException expected) {
            check(expected.getMessage().contains("unavailable"), "Explain the missing drive");
        }
        check(Files.notExists(target), "Do not recreate a missing drive");
        check(ModelStorage.installDirectory().equals(System.getProperty("user.home")), "Nodes still construct");
        ProcessBuilder offline = new ProcessBuilder("true");
        ModelStorage.configure(offline);
        Files.move(unplugged, target);

        ModelStorage.relocate(null, true);
        check(!ModelStorage.isCustom(), "Back to the default");
        check(Files.readString(ModelStorage.defaultRoot().resolve("system-one/huggingface/hub/blob")).equals("weights"), "Moved back");
        check(Files.isDirectory(target) && Files.notExists(moved), "The old location is emptied");

        Path same = ModelStorage.resolveSelection(scratch);
        check(same.equals(scratch.toAbsolutePath().normalize()), "A plain folder is used as chosen");
        System.out.println("Model storage tests passed");
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
