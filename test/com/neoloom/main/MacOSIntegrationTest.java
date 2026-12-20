package com.neoloom.main;

import org.junit.jupiter.api.Test;

/** Regression checks for macOS menu-bar startup configuration. */
public final class MacOSIntegrationTest {
	private static final String[] PROPERTIES = {
			"apple.laf.useScreenMenuBar",
			"apple.awt.application.name",
			"apple.awt.application.appearance"
	};


	@Test
	void regression() {
		check(MacOSIntegration.isMacOS("Mac OS X"), "Mac OS X must be detected");
		check(MacOSIntegration.isMacOS("Darwin"), "Darwin must be detected");
		check(!MacOSIntegration.isMacOS("Windows 11"), "Windows must not be detected as macOS");
		check(!MacOSIntegration.isMacOS(null), "a missing OS name must be handled safely");

		String[] original = new String[PROPERTIES.length];
		for (int i = 0; i < PROPERTIES.length; i++) {
			original[i] = System.getProperty(PROPERTIES[i]);
			System.clearProperty(PROPERTIES[i]);
		}
		try {
			MacOSIntegration.configureSystemProperties("Linux");
			check(System.getProperty(PROPERTIES[0]) == null, "non-macOS startup must not enable the screen menu");

			MacOSIntegration.configureSystemProperties("Darwin");
			check("true".equals(System.getProperty(PROPERTIES[0])), "macOS must enable the screen menu bar");
			check(NeuFiles.APP_NAME.equals(System.getProperty(PROPERTIES[1])), "the native application menu must match this build");
			check("NSAppearanceNameDarkAqua".equals(System.getProperty(PROPERTIES[2])),
					"the native menu must use Neu's dark appearance");
		} finally {
			for (int i = 0; i < PROPERTIES.length; i++) {
				if (original[i] == null) {
					System.clearProperty(PROPERTIES[i]);
				} else {
					System.setProperty(PROPERTIES[i], original[i]);
				}
			}
		}
		System.out.println("macOS integration tests passed");
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
