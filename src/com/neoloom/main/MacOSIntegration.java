package com.neoloom.main;

import java.lang.reflect.InvocationTargetException;
import java.util.Locale;
import java.util.function.Supplier;

import javax.swing.JFrame;
import javax.swing.JMenuBar;
import javax.swing.SwingUtilities;

/** macOS setup that must happen before AWT/Swing initializes. */
final class MacOSIntegration {
	private static final String SCREEN_MENU_BAR_PROPERTY = "apple.laf.useScreenMenuBar";
	private static final String APPLICATION_NAME_PROPERTY = "apple.awt.application.name";
	private static final String APPEARANCE_PROPERTY = "apple.awt.application.appearance";

	private MacOSIntegration() {
	}

	static boolean isMacOS() {
		return isMacOS(System.getProperty("os.name", ""));
	}

	static boolean isMacOS(String osName) {
		String normalized = osName == null ? "" : osName.toLowerCase(Locale.ROOT);
		return normalized.contains("mac") || normalized.contains("darwin");
	}

	static void configureSystemProperties() {
		configureSystemProperties(System.getProperty("os.name", ""));
	}

	static void configureSystemProperties(String osName) {
		if (!isMacOS(osName)) {
			return;
		}
		System.setProperty(SCREEN_MENU_BAR_PROPERTY, "true");
		System.setProperty(APPLICATION_NAME_PROPERTY, NeuFiles.APP_NAME);
		System.setProperty(APPEARANCE_PROPERTY, "NSAppearanceNameDarkAqua");
	}

	/** Installs the screen menu before the application loop can start using it. */
	static void installMenuBar(JFrame frame, Supplier<JMenuBar> menuBarFactory) {
		Runnable install = () -> {
			frame.setJMenuBar(menuBarFactory.get());
			frame.revalidate();
			frame.repaint();
		};
		if (SwingUtilities.isEventDispatchThread()) {
			install.run();
			return;
		}
		try {
			SwingUtilities.invokeAndWait(install);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted while installing the macOS menu bar", e);
		} catch (InvocationTargetException e) {
			throw new IllegalStateException("Could not install the macOS menu bar", e.getCause());
		}
	}
}
