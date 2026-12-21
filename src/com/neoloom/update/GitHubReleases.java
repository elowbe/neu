package com.neoloom.update;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Properties;
import java.util.Set;
import java.util.function.LongConsumer;
import java.util.regex.Pattern;

import org.json.JSONArray;
import org.json.JSONObject;

/** The release workflow and the desktop updater share one tag and asset naming convention. */
final class GitHubReleases {
    private static final String VERSION = "[1-9][0-9]{0,8}\\.(?:0|[1-9][0-9]{0,8})\\.(?:0|[1-9][0-9]{0,8})";
    private static final long MAX_DOWNLOAD = 1024L * 1024 * 1024;
    private static final Set<String> ASSET_HOSTS = Set.of("release-assets.githubusercontent.com",
            "objects.githubusercontent.com", "github-releases.githubusercontent.com");

    record Build(String repository, String version, String timestamp, String channel) {
        static Build read(InputStream stream) throws IOException {
            Properties properties = new Properties();
            if (stream != null) properties.load(stream);
            return new Build(properties.getProperty("repository", ""), properties.getProperty("version", ""),
                    properties.getProperty("build", ""), properties.getProperty("channel", ""));
        }

        boolean configured() {
            return repository.matches("[A-Za-z0-9-]+/[A-Za-z0-9_.-]+") && !repository.endsWith("/..")
                    && !repository.endsWith("/.") && version.matches(VERSION) && timestamp.matches("[0-9]{14}")
                    && (channel.equals("stable") || channel.equals("nightly"));
        }

        boolean nightly() { return channel.equals("nightly"); }
        String tag() { return nightly() ? "nightly-" + timestamp : "v" + version; }

        private int[] parts() {
            return Arrays.stream(version.split("\\.")).mapToInt(Integer::parseInt).toArray();
        }

        boolean newerThan(Build installed) {
            int order = Arrays.compare(parts(), installed.parts());
            if (order != 0) return order > 0;
            // A stable release can supersede a nightly with the same base version.
            return (nightly() || installed.nightly()) && timestamp.compareTo(installed.timestamp) > 0;
        }
    }

    record Asset(Build build, URI url, long size, String digest) {}

    static Asset check(Build installed, String platform, boolean nightlies) throws IOException {
        if (!installed.configured()) throw new IOException("This build has no release repository.");
        String path = nightlies ? "?per_page=30" : "/latest";
        URI api = URI.create("https://api.github.com/repos/" + installed.repository() + "/releases" + path);
        HttpURLConnection connection = open(api);
        connection.setRequestProperty("Accept", "application/vnd.github+json");
        try {
            if (connection.getResponseCode() == 404) return null;
            if (connection.getResponseCode() != 200)
                throw new IOException("GitHub returned HTTP " + connection.getResponseCode() + ". Try again later.");
            try (InputStream stream = connection.getInputStream()) {
                int limit = 4 * 1024 * 1024;
                byte[] bytes = stream.readNBytes(limit + 1);
                if (bytes.length > limit) throw new IOException("GitHub returned an oversized release list.");
                String json = new String(bytes, StandardCharsets.UTF_8);
                JSONArray releases = nightlies ? new JSONArray(json) : new JSONArray().put(new JSONObject(json));
                return select(releases, installed, platform, nightlies);
            }
        } finally {
            connection.disconnect();
        }
    }

    static Asset select(JSONArray releases, Build installed, String platform, boolean nightlies) throws IOException {
        Pattern filename = Pattern.compile("Neu-(" + VERSION + ")-([0-9]{14})-" + Pattern.quote(platform) + "\\.zip");
        Asset best = null;
        for (int i = 0; i < releases.length(); i++) {
            JSONObject release = releases.getJSONObject(i);
            if (release.getBoolean("draft")) continue;
            boolean preview = release.getBoolean("prerelease");
            if (preview && !nightlies) continue;
            JSONArray assets = release.getJSONArray("assets");
            for (int j = 0; j < assets.length(); j++) {
                JSONObject asset = assets.getJSONObject(j);
                var match = filename.matcher(asset.getString("name"));
                if (!match.matches()) continue;
                Build build = new Build(installed.repository(), match.group(1), match.group(2), preview ? "nightly" : "stable");
                if (!build.tag().equals(release.getString("tag_name")) || !build.newerThan(installed)) continue;
                if (best != null && !build.newerThan(best.build())) continue;
                URI expected = URI.create("https://github.com/" + build.repository() + "/releases/download/"
                        + build.tag() + "/" + match.group());
                long size = asset.getLong("size");
                String digest = asset.optString("digest");
                if (!expected.toString().equals(asset.optString("browser_download_url"))
                        || !"uploaded".equals(asset.optString("state")) || size <= 0 || size > MAX_DOWNLOAD
                        || !digest.matches("sha256:[0-9a-f]{64}"))
                    throw new IOException("GitHub could not verify the release asset. No changes were made.");
                best = new Asset(build, expected, size, digest.substring(7));
            }
        }
        return best;
    }

    private static HttpURLConnection open(URI uri) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(10_000);
        connection.setReadTimeout(30_000);
        connection.setRequestProperty("User-Agent", "Neu-desktop-updater");
        return connection;
    }

    static boolean trustedRedirect(URI uri) {
        return "https".equals(uri.getScheme()) && uri.getHost() != null && ASSET_HOSTS.contains(uri.getHost())
                && uri.getUserInfo() == null && uri.getPort() == -1;
    }

    static void download(Asset asset, Path output, LongConsumer progress) throws IOException {
        URI uri = asset.url();
        for (int hop = 0; hop < 4; hop++) {
            HttpURLConnection connection = open(uri);
            try {
                int code = connection.getResponseCode();
                if (code == 200) {
                    try (InputStream stream = connection.getInputStream()) {
                        copyVerified(asset, stream, output, progress);
                    }
                    return;
                }
                String location = connection.getHeaderField("Location");
                if (code < 300 || code >= 400 || location == null || !trustedRedirect(URI.create(location)))
                    throw new IOException("Unexpected response downloading the release (HTTP " + code + ").");
                uri = URI.create(location);
            } finally {
                connection.disconnect();
            }
        }
        throw new IOException("Too many redirects downloading the release.");
    }

    static void copyVerified(Asset asset, InputStream stream, Path output, LongConsumer progress) throws IOException {
        MessageDigest hash;
        try {
            hash = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
        try (var file = Files.newOutputStream(output)) {
            byte[] block = new byte[65536];
            long total = 0;
            for (int n; (n = stream.read(block)) != -1;) {
                total += n;
                if (total > asset.size()) throw new IOException("The update exceeds its advertised size.");
                hash.update(block, 0, n);
                file.write(block, 0, n);
                progress.accept(total);
            }
            if (total != asset.size() || !HexFormat.of().formatHex(hash.digest()).equals(asset.digest()))
                throw new IOException("Update size or SHA-256 mismatch. The download was discarded.");
        }
    }
}
