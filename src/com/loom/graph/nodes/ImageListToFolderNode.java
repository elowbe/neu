package com.loom.graph.nodes;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
// Extra Imports needed for propper function
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import javax.imageio.ImageIO;
import java.util.UUID;

public class ImageListToFolderNode extends Node {
    {
        nodeDescription = "Writes each BufferedImage in an ArrayList to the chosen folder and format using UUID filenames, creates the folder if needed, and reports how many were saved.";
    }

    public ImageListToFolderNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, ArrayList.class, "imageList", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "folderPath", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "imageFormat", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "savedCount", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        ArrayList<BufferedImage> images = (ArrayList<BufferedImage>) getAttribute("imageList").getValue();
        String folderPath = (String) getAttribute("folderPath").getValue();
        String format = (String) getAttribute("imageFormat").getValue();
        
        if (images == null || folderPath == null || format == null) {
            getAttribute("error").setValue("Missing required input");
            getAttribute("savedCount").setValue(0);
            return;
        }

        File folder = new File(folderPath);
        if (!folder.exists()) {
            folder.mkdirs();
        }

        int savedCount = 0;
        for (BufferedImage image : images) {
            try {
                String uniqueName = UUID.randomUUID().toString();
                File outputFile = new File(folder, uniqueName + "." + format.toLowerCase());
                ImageIO.write(image, format, outputFile);
                savedCount++;
            } catch (IOException e) {
                getAttribute("error").setValue("Error saving images: " + e.getMessage());
                getAttribute("savedCount").setValue(savedCount);
                return;
            }
        }

        getAttribute("error").setValue(null);
        getAttribute("savedCount").setValue(savedCount);
    }
}