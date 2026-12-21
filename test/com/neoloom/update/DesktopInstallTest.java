package com.neoloom.update;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DesktopInstallTest {
    @TempDir Path work;

    @Test void requiresMatchingLauncherJarAndArchitecture() {
        assertNull(DesktopInstall.current());
        Path exe = work.resolve("Neu/bin/Neu");
        Path jar = work.resolve("Neu/lib/app/neu.jar");
        assertNull(DesktopInstall.identify(exe, work.resolve("target/neu.jar"), "Neu", "Linux", "amd64"));
        assertNull(DesktopInstall.identify(exe, jar, "Neu", "Linux", "arm64"));
        assertNull(DesktopInstall.identify(Path.of("Neu"), jar, "Neu", "Linux", "amd64"));
        assertEquals("linux-x64", DesktopInstall.identify(exe, jar, "Neu", "Linux", "amd64").platform());
        assertEquals("macos-arm64", DesktopInstall.identify(work.resolve("Neu.app/Contents/MacOS/Neu"),
                work.resolve("Neu.app/Contents/app/neu.jar"), "Neu", "Mac OS X", "aarch64").platform());
        assertEquals("windows-x64", DesktopInstall.identify(work.resolve("Neu/Neu.exe"),
                work.resolve("Neu/app/neu.jar"), "Neu", "Windows 11", "amd64").platform());
    }

    @Test void refusesToReplaceAnInstallMergedWithUserFiles() throws Exception {
        Path root = work.resolve("Neu");
        Path image = work.resolve("stage/Neu");
        for (Path folder : new Path[]{root, image}) {
            Files.createDirectories(folder.resolve("bin"));
            Files.createDirectories(folder.resolve("lib"));
        }
        DesktopInstall install = DesktopInstall.identify(root.resolve("bin/Neu"),
                root.resolve("lib/app/neu.jar"), "Neu", "Linux", "amd64");
        install.checkInstallFolder(image);
        Path project = Files.writeString(root.resolve("project.json"), "keep me");
        assertThrows(IOException.class, () -> install.checkInstallFolder(image));
        assertEquals("keep me", Files.readString(project));
    }

    @Test void rejectsPathsOutsideImageAndDuplicateOutputs() throws Exception {
        for (String name : new String[]{"../bad", "Neu/../../bad", "Others/file", "Neu/C:/file",
                "Neu/..\\file", "Neu/dir/../file", "Neu/dir/../other", "Neu//other", "Neu/./other"}) {
            Path stage = Files.createTempDirectory(work, "update");
            var bytes = new ByteArrayOutputStream();
            try (var zip = new ZipOutputStream(bytes)) {
                zip.putNextEntry(new ZipEntry("Neu/file"));
                zip.write(1);
                zip.putNextEntry(new ZipEntry(name));
                zip.write(2);
            }
            assertThrows(IOException.class, () -> DesktopInstall.extract(
                    new ByteArrayInputStream(bytes.toByteArray()), stage.resolve("Neu")));
            assertFalse(Files.exists(work.resolve("bad")));
            DesktopInstall.discard(stage);
            assertFalse(Files.exists(stage));
        }
    }

    @Test void checksMetadataInsideTheStagedPackage() throws Exception {
        DesktopInstall install = DesktopInstall.identify(work.resolve("Neu/Neu.exe"),
                work.resolve("Neu/app/neu.jar"), "Neu", "Windows 11", "amd64");
        Path image = work.resolve("staged/Neu");
        Files.createDirectories(image.resolve("app"));
        Files.createFile(image.resolve("Neu.exe"));
        try (var jar = new JarOutputStream(Files.newOutputStream(image.resolve("app/neu.jar")))) {
            jar.putNextEntry(new JarEntry("version.properties"));
            jar.write("repository=example/neu\nversion=1.0.2\nbuild=20260211060000\nchannel=nightly\n".getBytes());
        }
        install.validate(image, GitHubReleasesTest.NIGHTLY);
        assertThrows(IOException.class, () -> install.validate(image, GitHubReleasesTest.INSTALLED));
    }
}
