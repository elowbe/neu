package com.loom;
import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.stream.Collectors;

public class FileLoader {

    private FileLoader() {
        // Private constructor to prevent instantiation
    }

    /**
     * Loads the contents of an internal file (from the classpath) as a String.
     *
     * @param filePath the path to the file within the classpath
     * @return the contents of the file as a String
     * @throws IOException if an I/O error occurs
     */
    public static String loadInternalFile(String filePath)  {
        try (InputStream inputStream = FileLoader.class.getClassLoader().getResourceAsStream(filePath);
             BufferedReader reader = new BufferedReader(new InputStreamReader(inputStream, StandardCharsets.UTF_8))) {
            return reader.lines().collect(Collectors.joining(System.lineSeparator()));
        }catch(Exception e) {
        	return "";
        }
    }

    /**
     * Loads the contents of an external file as a String.
     *
     * @param filePath the absolute path to the external file
     * @return the contents of the file as a String
     * @throws IOException if an I/O error occurs
     */
    public static String loadExternalFile(String filePath) {
        try {
			return new String(Files.readAllBytes(Paths.get(filePath)), StandardCharsets.UTF_8);
		} catch (IOException e) {
			// TODO Auto-generated catch block
			e.printStackTrace();
		}
        return  "";
    }

    /**
     * Loads the contents of an external file as a String using BufferedReader.
     * This method is more memory-efficient for large files.
     *
     * @param filePath the absolute path to the external file
     * @return the contents of the file as a String
     * @throws IOException if an I/O error occurs
     */
    public static String loadLargeExternalFile(String filePath) throws IOException {
        StringBuilder content = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new FileReader(filePath, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                content.append(line).append(System.lineSeparator());
            }
        }
        return content.toString();
    }
}