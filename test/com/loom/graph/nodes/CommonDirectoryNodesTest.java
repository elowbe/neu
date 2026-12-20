package com.loom.graph.nodes;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.jinteractive.main.AppDirs;
import com.loom.NodeLoader;
import com.loom.graph.Graph;
import com.loom.graph.Node;

/** Cross-platform resolver and node regression tests. */
public final class CommonDirectoryNodesTest {

	@Test
	void regression() {
		verifyMacDirectories();
		verifyWindowsDirectories();
		verifyLinuxDirectories();
		verifyNodes();
		verifyDiscovery();
		System.out.println("Common directory node tests passed");
	}

	private static void verifyMacDirectories() {
		String home = Path.of("build-test", "mac-home").toAbsolutePath().toString();
		checkPath(resolve(CommonDirectoryType.APPLICATION_DATA, "Mac OS X", home, Map.of(), null),
				Path.of(home, "Library", "Application Support"));
		checkPath(resolve(CommonDirectoryType.CONFIGURATION, "Mac OS X", home, Map.of(), null),
				Path.of(home, "Library", "Preferences"));
		checkPath(resolve(CommonDirectoryType.CACHE, "Mac OS X", home, Map.of(), null),
				Path.of(home, "Library", "Caches"));
		checkPath(resolve(CommonDirectoryType.VIDEOS, "Mac OS X", home, Map.of(), null),
				Path.of(home, "Movies"));
	}

	private static void verifyWindowsDirectories() {
		String home = Path.of("build-test", "windows-home").toAbsolutePath().toString();
		Map<String, String> env = new HashMap<>();
		env.put("USERPROFILE", home);
		env.put("APPDATA", Path.of(home, "RoamingData").toString());
		env.put("LOCALAPPDATA", Path.of(home, "LocalData").toString());
		checkPath(resolve(CommonDirectoryType.APPLICATION_DATA, "Windows 11", "ignored", env, null),
				Path.of(home, "RoamingData"));
		checkPath(resolve(CommonDirectoryType.LOCAL_APPLICATION_DATA, "Windows 11", "ignored", env, null),
				Path.of(home, "LocalData"));
		checkPath(resolve(CommonDirectoryType.CACHE, "Windows 11", "ignored", env, null),
				Path.of(home, "LocalData"));
		checkPath(resolve(CommonDirectoryType.DOCUMENTS, "Windows 11", "ignored", env, null),
				Path.of(home, "Documents"));
	}

	private static void verifyLinuxDirectories() {
		String home = Path.of("build-test", "linux-home").toAbsolutePath().toString();
		Map<String, String> env = new HashMap<>();
		env.put("XDG_DATA_HOME", Path.of(home, "xdg-data").toString());
		env.put("XDG_CONFIG_HOME", Path.of(home, "xdg-config").toString());
		env.put("XDG_CACHE_HOME", Path.of(home, "xdg-cache").toString());
		env.put("XDG_STATE_HOME", Path.of(home, "xdg-state").toString());
		String userDirs = "XDG_DESKTOP_DIR=\"$HOME/Work Surface\"\n"
				+ "XDG_DOWNLOAD_DIR=\"$HOME/Incoming\"\n"
				+ "XDG_VIDEOS_DIR=\"$HOME/Clips\"\n";

		checkPath(resolve(CommonDirectoryType.APPLICATION_DATA, "Linux", home, env, userDirs),
				Path.of(home, "xdg-data"));
		checkPath(resolve(CommonDirectoryType.CONFIGURATION, "Linux", home, env, userDirs),
				Path.of(home, "xdg-config"));
		checkPath(resolve(CommonDirectoryType.CACHE, "Linux", home, env, userDirs),
				Path.of(home, "xdg-cache"));
		checkPath(resolve(CommonDirectoryType.LOGS, "Linux", home, env, userDirs),
				Path.of(home, "xdg-state"));
		checkPath(resolve(CommonDirectoryType.DESKTOP, "Linux", home, env, userDirs),
				Path.of(home, "Work Surface"));
		checkPath(resolve(CommonDirectoryType.DOWNLOADS, "Linux", home, env, userDirs),
				Path.of(home, "Incoming"));
	}

	private static void verifyNodes() {
		Node[] nodes = {
				new UserHomeDirectoryNode(new Graph()),
				new DesktopDirectoryNode(new Graph()),
				new DocumentsDirectoryNode(new Graph()),
				new DownloadsDirectoryNode(new Graph()),
				new MusicDirectoryNode(new Graph()),
				new PicturesDirectoryNode(new Graph()),
				new VideosDirectoryNode(new Graph()),
				new PublicDirectoryNode(new Graph()),
				new ApplicationDataDirectoryNode(new Graph()),
				new LocalApplicationDataDirectoryNode(new Graph()),
				new ConfigurationDirectoryNode(new Graph()),
				new CacheDirectoryNode(new Graph()),
				new StateDirectoryNode(new Graph()),
				new LogsDirectoryNode(new Graph()),
				new SystemTemporaryDirectoryNode(new Graph())
		};

		for (Node node : nodes) {
			node.execute();
			check(node.getAttributeValueAs("directory", File.class) != null,
					node.getClass().getSimpleName() + " must return a File");
			String path = node.getAttributeValueAs("path", String.class);
			check(path != null && !path.isBlank(),
					node.getClass().getSimpleName() + " must return a path");
			check(node.getAttributeValueAs("exists", Boolean.class) != null,
					node.getClass().getSimpleName() + " must report whether the directory exists");
			check(node.getAttributeValueAs("error", Object.class) == null,
					node.getClass().getSimpleName() + " must not report an error");
		}
	}

	private static void verifyDiscovery() {
		System.setProperty("app.dir", Path.of("target", "test-common-directory-nodes").toAbsolutePath().toString());
		AppDirs.init("CommonDirectoryNodesTest");
		List<String> classNames = NodeLoader.getAllNodeClassNames(false);
		String packageName = CommonDirectoryNodesTest.class.getPackageName();
		String[] expected = {
				"UserHomeDirectoryNode",
				"DesktopDirectoryNode",
				"DocumentsDirectoryNode",
				"DownloadsDirectoryNode",
				"MusicDirectoryNode",
				"PicturesDirectoryNode",
				"VideosDirectoryNode",
				"PublicDirectoryNode",
				"ApplicationDataDirectoryNode",
				"LocalApplicationDataDirectoryNode",
				"ConfigurationDirectoryNode",
				"CacheDirectoryNode",
				"StateDirectoryNode",
				"LogsDirectoryNode",
				"SystemTemporaryDirectoryNode"
		};
		for (String simpleName : expected) {
			check(classNames.contains(packageName + "." + simpleName),
					simpleName + " must be discoverable by NodeLoader");
		}
	}

	private static Path resolve(CommonDirectoryType type, String osName, String home,
			Map<String, String> environment, String userDirectories) {
		return CommonDirectoryResolver.resolve(type, osName, home, environment, userDirectories);
	}

	private static void checkPath(Path actual, Path expected) {
		check(actual.equals(expected.toAbsolutePath().normalize()),
				"Expected " + expected.toAbsolutePath().normalize() + " but got " + actual);
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
