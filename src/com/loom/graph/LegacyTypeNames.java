package com.loom.graph;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Resolves class names stored inside saved graphs.
 * <p>
 * Graphs persist attribute and property types as fully-qualified class names, so
 * moving a class breaks every project file that referenced it. This maps the
 * historical names onto their current homes and should be used instead of a bare
 * {@code Class.forName} anywhere a type name is read back from a saved graph.
 * <p>
 * Entries here are permanent: a project saved before a move can be opened at any
 * time, so an alias may never be removed once it has shipped.
 */
public final class LegacyTypeNames {

	/** Old package prefix -> current package prefix. */
	private static final Map<String, String> PACKAGE_ALIASES = new LinkedHashMap<String, String>();
	/** Old fully-qualified name -> current fully-qualified name. */
	private static final Map<String, String> CLASS_ALIASES = new LinkedHashMap<String, String>();

	static {
		// The Neo widget set and its callbacks moved into JInteractive so other
		// projects could use them without depending on the Loom runtime.
		PACKAGE_ALIASES.put("com.loom.graph.node.ui.displays.", "com.jinteractive.gui.neo.");
		PACKAGE_ALIASES.put("com.loom.graph.node.ui.callbacks.", "com.jinteractive.gui.callbacks.");

		// Media support classes moved alongside the widgets that use them.
		CLASS_ALIASES.put("com.loom.Video", "com.jinteractive.media.Video");
		CLASS_ALIASES.put("com.loom.FFmpegUtil", "com.jinteractive.media.FFmpegUtil");
	}

	private LegacyTypeNames() {
	}

	/**
	 * Current name for a possibly-historical class name. Returns {@code name}
	 * unchanged when no alias applies. Handles array descriptors such as
	 * {@code [Lcom.loom.Video;} as well as plain names.
	 */
	public static String rename(String name) {
		if (name == null || name.isEmpty()) {
			return name;
		}
		// Array descriptors keep the element name in the middle, so work out the
		// offset of the actual class name and splice the result back together.
		int start = 0;
		while (start < name.length() && name.charAt(start) == '[') {
			start++;
		}
		if (start > 0) {
			if (start >= name.length() || name.charAt(start) != 'L' || !name.endsWith(";")) {
				return name; // primitive array, nothing to rename
			}
			String prefix = name.substring(0, start + 1);
			String element = name.substring(start + 1, name.length() - 1);
			String renamed = rename(element);
			return renamed.equals(element) ? name : prefix + renamed + ";";
		}

		String exact = CLASS_ALIASES.get(name);
		if (exact != null) {
			return exact;
		}
		for (Map.Entry<String, String> entry : PACKAGE_ALIASES.entrySet()) {
			if (name.startsWith(entry.getKey())) {
				return entry.getValue() + name.substring(entry.getKey().length());
			}
		}
		return name;
	}

	/**
	 * Loads the class for a name read out of a saved graph, applying any alias for
	 * classes that have moved since the graph was written.
	 *
	 * @throws ClassNotFoundException if neither the aliased nor the original name
	 *                                resolves
	 */
	public static Class<?> forName(String name) throws ClassNotFoundException {
		String renamed = rename(name);
		try {
			return Class.forName(renamed, false, LegacyTypeNames.class.getClassLoader());
		} catch (ClassNotFoundException e) {
			if (renamed.equals(name)) {
				throw e;
			}
			// Fall back to the stored name in case the alias is the stale one.
			return Class.forName(name, false, LegacyTypeNames.class.getClassLoader());
		}
	}
}
