package com.loom.graph.nodes;

import java.awt.Rectangle;
import java.awt.Robot;
import java.awt.Toolkit;
import java.awt.image.BufferedImage;
import java.io.File;

import javax.imageio.ImageIO;

import com.loom.graph.Attribute;
import com.loom.graph.BaseMacroNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class TakeScreenshotNode extends BaseMacroNode {
    {
        nodeDescription = "Captures the primary screen using java.awt.Robot and writes it as a PNG at savePath, reporting success or failure.";
    }

    public TakeScreenshotNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "savePath", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        String savePath = getAttributeValueAs("savePath", String.class);
        if (savePath != null && !savePath.isEmpty()) {
            try {
                Rectangle screenRect = new Rectangle(Toolkit.getDefaultToolkit().getScreenSize());
                BufferedImage capture = new Robot().createScreenCapture(screenRect);
                ImageIO.write(capture, "png", new File(savePath));
                setResult(true, "Screenshot saved successfully: " + savePath);
            } catch (Exception e) {
                setResult(false, "Error taking screenshot: " + e.getMessage());
            }
        } else {
            setResult(false, "No save path provided for screenshot");
        }
    }
}