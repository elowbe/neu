package com.neoloom.main;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Regression checks for the jpackage macOS application property list. */
public final class MacPackagingResourcesTest {

	@Test
	void regression() throws Exception {
		Path plist = Path.of("res", "Info.plist");
		check(Files.isRegularFile(plist), "res/Info.plist must be supplied to jpackage's resource directory");
		String contents = Files.readString(plist, StandardCharsets.UTF_8);
		check(contents.contains("<key>NSPrefersDisplaySafeAreaCompatibilityMode</key>\n  <false/>"),
				"macOS camera-housing compatibility mode must be disabled to prevent fullscreen letterboxing");
		check(contents.contains("<key>NSHighResolutionCapable</key>\n  <true/>"),
				"the macOS bundle must declare Retina/high-resolution support with a Boolean value");
		System.out.println("macOS packaging resource tests passed");
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
