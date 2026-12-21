package com.neoloom.update;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.neoloom.update.GitHubReleases.Asset;
import com.neoloom.update.GitHubReleases.Build;

class GitHubReleasesTest {
    static final String REPO = "example/neu";
    static final String TARGET = "macos-arm64";
    static final String SHA = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    static final Build INSTALLED = new Build(REPO, "1.0.2", "20260210060000", "stable");
    static final Build NIGHTLY = new Build(REPO, "1.0.2", "20260211060000", "nightly");

    private static JSONObject release(Build build, String platform) {
        String file = "Neu-" + build.version() + "-" + build.timestamp() + "-" + platform + ".zip";
        JSONObject asset = new JSONObject().put("state", "uploaded").put("name", file)
                .put("digest", "sha256:" + SHA).put("size", 3)
                .put("browser_download_url", "https://github.com/" + build.repository() + "/releases/download/"
                        + build.tag() + "/" + file);
        return new JSONObject().put("draft", false).put("tag_name", build.tag())
                .put("prerelease", build.nightly()).put("assets", new JSONArray().put(asset));
    }

    @Test void stableIsDefaultEvenOnNightlyInstalls() throws Exception {
        assertFalse(NeuUpdates.includeNightlies(new JSONObject()));
        assertFalse(NeuUpdates.includeNightlies(new JSONObject().put("include_nightly_updates", "true")));
        assertTrue(NeuUpdates.includeNightlies(new JSONObject().put("include_nightly_updates", true)));
        JSONArray list = new JSONArray().put(release(NIGHTLY, TARGET));
        assertNull(GitHubReleases.select(list, INSTALLED, TARGET, false));
        assertEquals(NIGHTLY, GitHubReleases.select(list, INSTALLED, TARGET, true).build());
        assertNull(GitHubReleases.select(list, NIGHTLY, TARGET, true));
        assertNull(GitHubReleases.select(new JSONArray().put(release(INSTALLED, TARGET)), NIGHTLY, TARGET, false));
        Build stable = new Build(REPO, "1.0.2", "20260212060000", "stable");
        list.put(release(stable, TARGET));
        assertEquals(stable, GitHubReleases.select(list, NIGHTLY, TARGET, false).build());
        assertEquals(stable, GitHubReleases.select(list, NIGHTLY, TARGET, true).build());
        assertNull(GitHubReleases.select(list, stable, TARGET, true));
    }

    @Test void comparesVersionsNumericallyAndIgnoresDraftsWrongPlatformsAndTags() throws Exception {
        Build next = new Build(REPO, "1.0.10", "20260214060000", "stable");
        Build major = new Build(REPO, "2.0.0", "20260215060000", "stable");
        JSONArray list = new JSONArray().put(release(major, TARGET).put("draft", true))
                .put(release(major, "macos-x64")).put(release(major, TARGET).put("tag_name", "v1.0.0"))
                .put(release(next, TARGET)).put(release(INSTALLED, TARGET));
        assertEquals(next, GitHubReleases.select(list, INSTALLED, TARGET, false).build());
        list.put(release(major, TARGET));
        assertEquals(major, GitHubReleases.select(list, INSTALLED, TARGET, false).build());
        assertNull(GitHubReleases.select(list, major, TARGET, true));
        assertNull(GitHubReleases.select(list, INSTALLED, "windows-x64", true));
        assertFalse(new Build("", "1.0.2", "", "").configured());
        assertFalse(new Build("example/../other", "1.0.2", "20260210060000", "stable").configured());
    }

    @Test void rejectsUnverifiedAssetsAndUnexpectedDownloadHosts() {
        for (String key : new String[]{"digest", "state", "browser_download_url", "size"}) {
            JSONObject release = release(NIGHTLY, TARGET);
            release.getJSONArray("assets").getJSONObject(0).put(key, key.equals("size") ? 0 : "unexpected");
            assertThrows(IOException.class, () ->
                    GitHubReleases.select(new JSONArray().put(release), INSTALLED, TARGET, true));
        }
        assertTrue(GitHubReleases.trustedRedirect(URI.create("https://release-assets.githubusercontent.com/download")));
        for (String url : new String[]{"http://objects.githubusercontent.com/x", "https://objects.githubusercontent.com.invalid/",
                "https://user@release-assets.githubusercontent.com/x", "https://example.com/"}) {
            assertFalse(GitHubReleases.trustedRedirect(URI.create(url)));
        }
    }

    @Test void checksSizeAndDigestBeforeExtraction(@TempDir Path directory) throws Exception {
        Asset asset = GitHubReleases.select(new JSONArray().put(release(NIGHTLY, TARGET)), INSTALLED, TARGET, true);
        Path file = directory.resolve("download");
        for (String bad : new String[]{"ab", "abcd", "xyz"}) {
            assertThrows(IOException.class, () -> GitHubReleases.copyVerified(asset,
                    new ByteArrayInputStream(bad.getBytes()), file, n -> {}));
        }
        GitHubReleases.copyVerified(asset, new ByteArrayInputStream("abc".getBytes()), file, n -> assertEquals(3, n));
        assertEquals("abc", Files.readString(file));
    }
}
