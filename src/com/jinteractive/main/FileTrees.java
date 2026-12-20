package com.jinteractive.main;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;

/** Directory operations shared by the editor and runtime. */
public final class FileTrees {
	private FileTrees() {}

	/** Reject absolute paths, parent traversal and existing links at any depth below the root. */
	public static Path resolveChild(Path root, String name) throws IOException {
		Path child = root;
		for (String segment : name.replace('\\', '/').split("/", -1)) {
			if (segment.isBlank() || segment.equals(".") || segment.equals("..") || segment.contains(":")
					|| segment.indexOf('\0') >= 0) {
				throw new IOException("Invalid relative path: " + name);
			}
			child = child.resolve(segment);
			if (Files.isSymbolicLink(child)) {
				throw new IOException("Symbolic link in path: " + name);
			}
		}
		return child;
	}

	/** Deletes the tree itself, never the destinations of links it contains. */
	public static void delete(Path root) throws IOException {
		if (Files.notExists(root, LinkOption.NOFOLLOW_LINKS)) return;
		Files.walkFileTree(root, new SimpleFileVisitor<>() {
			@Override
			public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
				Files.deleteIfExists(file);
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult postVisitDirectory(Path dir, IOException error) throws IOException {
				if (error != null) throw error;
				Files.deleteIfExists(dir);
				return FileVisitResult.CONTINUE;
			}
		});
	}

	public static void cleanTemporary(File file) {
		try {
			delete(file.toPath());
		} catch (IOException e) {
			System.err.println("Could not remove temporary path " + file + ": " + e.getMessage());
		}
	}
}
