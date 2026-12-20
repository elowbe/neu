package com.jinteractive.main;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.stream.Collectors;

public class FileUtil {
	public static String readFileAsString(String fileName) throws Exception {
		String data = "";
		data = new String(Files.readAllBytes(Paths.get(fileName)));
		return data;
	}

	public static String readInternalFile(String path) {
		try (InputStream in = Thread.currentThread().getContextClassLoader().getResourceAsStream(path);
				BufferedReader reader = new BufferedReader(new InputStreamReader(in))) {
			// Use resource
			String s = reader.lines().collect(Collectors.joining("\n"));
			// System.out.println(s);
			return s;

		} catch (Exception e) {
			// System.out.println("could fnd: " + path);
			try {
				return readFileAsString(path);
			} catch (Exception e1) {
				try (InputStream in = Thread.currentThread().getContextClassLoader().getResourceAsStream("src/" + path);
						BufferedReader reader = new BufferedReader(new InputStreamReader(in))) {
					// Use resource
					return reader.lines().collect(Collectors.joining("\n"));

				} catch (Exception e2) {
					e.printStackTrace();
					e1.printStackTrace();
					e2.printStackTrace();
				}
			}

		}
		return null;
	}

	public static boolean writeToFile(File file, String text) {
		try {
			if (!file.exists()) {
				file.createNewFile();
			}
			FileWriter myWriter = new FileWriter(file.getAbsoluteFile());
			myWriter.write(text);
			myWriter.close();
			// System.out.println("Successfully wrote to " + file.getName());
			return true;
		} catch (IOException e) {
			// System.out.println("An error occurred writing to " + file.getName());
			// e.printStackTrace();
			return false;
		}
	}

	public static String stringFromByteString(String bytestring) {
		String formatted = bytestring.replace("[", "").replace("]", "").replace(" ", "");
		String[] split = formatted.split(",");
		byte[] bytes = new byte[split.length];
		for (int i = 0; i < split.length; i++) {
			String byteString = split[i];
			try {
				Byte b = Byte.valueOf(byteString);
				bytes[i] = b;
			} catch (NumberFormatException e) {

			}
		}
		if(bytes.length == 1 && bytes[0] == 0) {
			// special case to fix uneditable inputs
			return "";
		}
		return new String(bytes);
	}

	public static File findFileAbove(File directory, String fileName) {
		// limit this to minimize the risk of a fals positive
		String[] files = directory.list();
		for (String file : files) {
			if (file.equals(fileName)) {
				return new File(directory, file);
			}
		}
		if (directory != null && directory.getParentFile() != null && directory.getParentFile().exists()) {
			return findFileAbove(directory.getParentFile(), fileName);
		}
		return null;
	}

	public static File findFileBelow(File directory, String fileName) {
		// limit this to minimize the risk of a fals positive
		String[] files = directory.list();
		for (String file : files) {
			File child = new File(file);

			if (file.equals(fileName)) {
				return new File(directory, file);
			} else if (child.isDirectory()) {
				File f = findFileBelow(child, fileName);
				if (f != null) {
					return f;
				}
			}

		}

		return null;
	}
}
