package com.loom;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Properties;

import com.jinteractive.main.AppDirs;

/** Build identity shared by the editor, standalone runtime and exported applications. */
public final class NeuDistribution {
	public static final String NAME;
	public static final String VERSION;
	public static final String PACKAGE_PREFIX;

	static {
		Properties metadata = new Properties();
		try (InputStream stream = NeuDistribution.class.getResourceAsStream("/version.properties")) {
			if (stream != null) metadata.load(new InputStreamReader(stream, StandardCharsets.UTF_8));
		} catch (IOException e) {
			throw new ExceptionInInitializerError(e);
		}
		String name = metadata.getProperty("name", "").strip();
		// A checkout opened directly in an IDE can have unfiltered Maven resources.
		NAME = name.isEmpty() || name.contains("${") ? "Neu Community" : name;
		if (NAME.equals(".") || NAME.equals("..") || NAME.matches(".*[/\\\\:].*")) {
			throw new IllegalArgumentException("Use a single folder name for the Maven project name");
		}
		String prefix = metadata.getProperty("packagePrefix", "").strip();
		PACKAGE_PREFIX = prefix.isEmpty() || prefix.contains("${") ? "com.neoloom.neu-community" : prefix;
		String version = metadata.getProperty("version", "").strip();
		VERSION = version.isEmpty() || version.contains("${") ? "development" : version;
	}

	private NeuDistribution() {}

	/** Respect a host's chosen root when the runtime is embedded. */
	public static Path dataDirectory(String path) {
		AppDirs.initIfAbsent(NAME);
		return AppDirs.dir(path).toPath();
	}
}
