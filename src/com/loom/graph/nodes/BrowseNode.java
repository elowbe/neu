package com.loom.graph.nodes;

import java.awt.Desktop;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;

import com.loom.graph.Attribute;
import com.loom.graph.BaseMacroNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class BrowseNode extends BaseMacroNode {
    {
        nodeDescription = "Opens a URL in the default browser, a directory in the file manager, or a file's containing directory. Bare domain-like text is retried as an HTTPS URL; reports success and a message.";
    }

    public BrowseNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "filePath", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        String filePath = getAttribute("filePath").getValue().toString().replace("\"", "");
        if (filePath != null && !filePath.isEmpty()) {
            try {
                URI uri = null;
                // Detect if input has a URI scheme (e.g., http, https, file)
                if (filePath.matches("^[a-zA-Z][a-zA-Z0-9+.-]*:.*")) {
                    uri = new URI(filePath);
                }

                if (uri != null) {
                    Desktop.getDesktop().browse(uri);
                    setResult(true, "Opened URL: " + filePath);
                    return;
                }

                File file = new File(filePath);
                if (file.exists()) {
                    if (file.isDirectory()) {
                        Desktop.getDesktop().open(file);
                        setResult(true, "Opened folder: " + file.getAbsolutePath());
                    } else {
                        File parent = file.getParentFile();
                        if (parent != null && parent.exists()) {
                            Desktop.getDesktop().open(parent);
                            setResult(true, "Opened folder: " + parent.getAbsolutePath());
                        } else {
                            Desktop.getDesktop().open(file);
                            setResult(true, "Opened file: " + file.getAbsolutePath());
                        }
                    }
                } else {
                    // Fallback: if it looks like a domain, try https://
                    if (filePath.contains(".") && !filePath.contains(" ")) {
                        URI httpsUri = new URI("https://" + filePath);
                        Desktop.getDesktop().browse(httpsUri);
                        setResult(true, "Opened URL: https://" + filePath);
                    } else {
                        setResult(false, "Path or URL not found: " + filePath);
                    }
                }
            } catch (URISyntaxException | IOException e) {
                e.printStackTrace();
                setResult(false, "Failed to open: " + filePath + " - " + e.getMessage());
            }
        } else {
            setResult(false, "No file path provided");
        }
    }
}