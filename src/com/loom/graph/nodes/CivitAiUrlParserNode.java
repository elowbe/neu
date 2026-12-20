package com.loom.graph.nodes;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
// Extra imports
import java.util.regex.Matcher;
import java.util.regex.Pattern;
@Deprecated
public class CivitAiUrlParserNode extends Node {
    {
        nodeDescription = "Legacy parser that extracts the numeric model ID and optional modelVersionId query parameter from a Civitai model-page URL.";
    }

    public CivitAiUrlParserNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "url", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "modelId", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "versionId", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String url = (String) getAttribute("url").getValue();
        
        if (url == null || url.isEmpty()) {
            setError("URL is empty or null");
            return;
        }

        try {
            // Pattern for model ID - matches both /models/123/ and /models/123? patterns
            Pattern modelPattern = Pattern.compile("/models/(\\d+)(?:/|\\?|$)");
            Matcher modelMatcher = modelPattern.matcher(url);
            
            // Pattern for version ID - matches both modelVersionId=123 and ?modelVersionId=123
            Pattern versionPattern = Pattern.compile("modelVersionId=(\\d+)");
            Matcher versionMatcher = versionPattern.matcher(url);
            
            String modelId = null;
            String versionId = null;
            
            if (modelMatcher.find()) {
                modelId = modelMatcher.group(1);
            }
            
            if (versionMatcher.find()) {
                versionId = versionMatcher.group(1);
            }

            // Handle the different cases
            if (modelId == null) {
                setError("Could not extract model ID from URL");
            } else {
                // Success case - clear any previous error
                setError(null);
                getAttribute("modelId").setValue(modelId);
                
                // Only set versionId if it exists
                getAttribute("versionId").setValue(versionId);
            }
            
        } catch (Exception e) {
            setError("Error parsing URL: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        getAttribute("error").setValue(errorMessage);
        getAttribute("modelId").setValue(null);
        getAttribute("versionId").setValue(null);
    }
}