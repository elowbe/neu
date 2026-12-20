package com.loom;

import com.drew.imaging.mp4.Mp4MetadataReader;
import com.drew.metadata.Directory;
import com.drew.metadata.Metadata;
import com.drew.metadata.Tag;

import java.io.File;
import java.io.IOException;

public class MP4MetadataUtil {
    
    /**
     * Gets all available metadata from an MP4 file as a formatted string
     * @param filePath Path to the MP4 file
     * @return String containing all metadata
     * @throws IOException if file cannot be read
     */
    public static String getMetadata(String filePath) throws IOException {
        File mp4File = new File(filePath);
        StringBuilder sb = new StringBuilder();
        
        try {
            sb.append("Metadata for file: ").append(filePath).append("\n");
            sb.append("----------------------------------------\n");
            
            Metadata metadata = Mp4MetadataReader.readMetadata(mp4File);
            
            for (Directory directory : metadata.getDirectories()) {
                sb.append("\nDirectory: ").append(directory.getName()).append("\n");
                sb.append("----------------------------------------\n");
                
                // Add all tags in this directory
                for (Tag tag : directory.getTags()) {
                    sb.append(String.format("%-40s: %s%n", tag.getTagName(), tag.getDescription()));
                }
                
                // Add any errors
                for (String error : directory.getErrors()) {
                    sb.append("ERROR: ").append(error).append("\n");
                }
            }
            
            return sb.toString();
            
        } catch (Exception e) {
            throw new IOException("Failed to read metadata from file: " + filePath, e);
        }
    }
    
    /**
     * Simple usage example
     */
    public static void main(String[] args) {
        if (args.length == 0) {
            System.out.println("Please provide the path to an MP4 file as an argument");
            return;
        }
        
        try {
            String metadata = getMetadata(args[0]);
            System.out.println(metadata);
        } catch (IOException e) {
            System.err.println("Error reading metadata: " + e.getMessage());
            e.printStackTrace();
        }
    }
}