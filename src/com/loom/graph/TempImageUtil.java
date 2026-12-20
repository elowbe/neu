package com.loom.graph;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import javax.imageio.ImageIO;

import com.jinteractive.main.FileTrees;

/** Tracks temporary images and directories owned by a graph run. */
public class TempImageUtil {
	private static final Set<File> pending = ConcurrentHashMap.newKeySet();
	private final List<File> files = new ArrayList<>();
	private final List<File> directories = new ArrayList<>();

	static {
		Runtime.getRuntime().addShutdownHook(new Thread(() -> pending.forEach(FileTrees::cleanTemporary),
				"neu-temp-cleanup"));
	}

	public synchronized File createTempImageFile(BufferedImage image) throws IOException {
		File file = Files.createTempFile("neu-image-", ".png").toFile();
		pending.add(file);
		files.add(file);
		ImageIO.write(image, "png", file);
		return file;
	}

	public synchronized File createTempDirectory(String prefix) throws IOException {
		File directory = Files.createTempDirectory(prefix).toFile();
		pending.add(directory);
		directories.add(directory);
		return directory;
	}

	public synchronized void clearTempFiles() {
		files.forEach(TempImageUtil::remove);
		files.clear();
		directories.forEach(TempImageUtil::remove);
		directories.clear();
	}

	public synchronized List<File> getTempFiles() {
		return new ArrayList<>(files);
	}

	public synchronized List<File> getTempDirectories() {
		return new ArrayList<>(directories);
	}

	public synchronized long getTotalTempFileSize() {
		return files.stream().mapToLong(File::length).sum();
	}

	public synchronized void deleteTempFile(File file) {
		if (files.remove(file)) remove(file);
	}

	public synchronized void deleteTempDirectory(File directory) {
		if (directories.remove(directory)) remove(directory);
	}

	private static void remove(File path) {
		if (pending.remove(path)) FileTrees.cleanTemporary(path);
	}
}
