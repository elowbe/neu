package com.neoloom.runtime;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import org.codehaus.groovy.control.CompilerConfiguration;
import org.codehaus.groovy.control.customizers.ImportCustomizer;

import com.loom.ProjectResources;

import groovy.json.JsonSlurper;
import groovy.lang.Binding;
import groovy.lang.GroovyShell;
import groovy.lang.Script;

/**
 * Project assets for Groovy scripts in the editor and exported graph apps.
 * Load once at initialization. A new run sees edits and has independent script state.
 */
public final class Res {
	private Res() {
	}

	public static File file(String path) throws IOException {
		Path root = ProjectResources.root();
		Path target = ProjectResources.resolvePath(path);
		if (root == null || target == null || !target.startsWith(root) || target.equals(root)
				|| !path.startsWith("res/") || path.contains("\\") || path.contains("/../")) {
			throw new IOException("Expected a project file under res/: " + path);
		}
		for (Path dir = target.getParent(); dir.startsWith(root); dir = dir.getParent()) {
			if (Files.isSymbolicLink(dir)) throw new IOException("Linked project directory in " + path);
			if (dir.equals(root)) break;
		}
		if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
			throw new IOException("Missing or inaccessible project resource: " + path);
		}
		return target.toFile();
	}

	public static String text(String path) throws IOException {
		return Files.readString(file(path).toPath());
	}

	public static byte[] bytes(String path) throws IOException {
		return Files.readAllBytes(file(path).toPath());
	}

	/** JSON objects and arrays become Groovy maps and lists. */
	public static Object json(String path) throws IOException {
		String source = text(path);
		try {
			return new JsonSlurper().parseText(source);
		} catch (RuntimeException e) {
			throw new IOException("Invalid JSON in " + path + ": " + e.getMessage(), e);
		}
	}

	public static Script script(String path) throws IOException {
		return script(path, Map.of());
	}

	/** Execute trusted project code once and return its instance for method calls. */
	public static Script script(String path, Map<String, ?> variables) throws IOException {
		String source = text(path);
		CompilerConfiguration config = new CompilerConfiguration();
		config.addCompilationCustomizers(new ImportCustomizer()
				.addImports(Res.class.getName(), "groovy.transform.Field")
				.addStarImports("com.loom.gpu"));
		Binding binding = new Binding(new HashMap<>(variables));
		try {
			GroovyShell shell = new GroovyShell(Res.class.getClassLoader(), binding, config);
			Script helper = shell.parse(source, path);
			helper.run();
			return helper;
		} catch (RuntimeException e) {
			throw new IOException("Cannot load Groovy helper " + path + ": " + e.getMessage(), e);
		}
	}
}
