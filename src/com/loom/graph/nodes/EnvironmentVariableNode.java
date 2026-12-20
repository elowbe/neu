package com.loom.graph.nodes;

import java.util.Map;

import com.jinteractive.main.Env;
import com.loom.graph.Attribute;
import com.loom.graph.BaseMacroNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class EnvironmentVariableNode extends BaseMacroNode {
    {
        nodeDescription = "Reads a named environment/configuration variable through Env and reports whether it exists. With a blank variableName, returns all Env variables as newline-separated key=value text.";
    }

    public EnvironmentVariableNode(Graph graph) {
        super(graph);
        
        // Input attribute for the environment variable name
        addAttribute(new Attribute(this, String.class, "variableName", IOState.INPUT, true));
        
        // Output attributes
        addAttribute(new Attribute(this, String.class, "value", IOState.OUTPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "exists", IOState.OUTPUT, true));
        addAttribute(new Attribute(this, String.class, "allVariables", IOState.OUTPUT, true));
    }

    @Override
    public void execute() {
        try {
            String variableName = (String) getAttribute("variableName").getValue();
            
            if (variableName != null && !variableName.trim().isEmpty()) {
                // Get specific environment variable
                String value = Env.get(variableName);
                boolean exists = value != null;
                
                getAttribute("value").setValue(value != null ? value : "");
                getAttribute("exists").setValue(exists);
                
                setResult(true, "Environment variable '" + variableName + "' " + 
                    (exists ? "found" : "not found"));
            } else {
                // Get all environment variables
                Map<String, String> envVars = Env.all();
                StringBuilder allVars = new StringBuilder();
                
                for (Map.Entry<String, String> entry : envVars.entrySet()) {
                    allVars.append(entry.getKey()).append("=").append(entry.getValue()).append("\n");
                }
                
                getAttribute("value").setValue("");
                getAttribute("exists").setValue(false);
                getAttribute("allVariables").setValue(allVars.toString());
                
                setResult(true, "Retrieved " + envVars.size() + " environment variables");
            }
        } catch (Exception e) {
            setResult(false, "Failed to get environment variables: " + e.getMessage());
        }
    }
} 