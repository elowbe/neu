package com.loom.graph.nodes;

import java.awt.Desktop;
import java.net.URI;

import com.loom.graph.Attribute;
import com.loom.graph.BaseMacroNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class CreateEmailNode extends BaseMacroNode {
    {
        nodeDescription = "Opens the default email client with a mailto draft containing recipient, subject, and body; does not send the email.";
    }

    public CreateEmailNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "to", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "subject", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "body", IOState.INPUT, false));
    }

    @Override	
    public void execute() {
        String to = (String) getAttribute("to").getValue();
        String subject = (String) getAttribute("subject").getValue();
        String body = (String) getAttribute("body").getValue();

        if (to != null && !to.isEmpty()) {
            try {
                String uriStr = "mailto:" + to;
                if (subject != null && !subject.isEmpty()) {
                    uriStr += "?subject=" + subject.replace(" ", "%20");
                }
                if (body != null && !body.isEmpty()) {
                    uriStr += (uriStr.contains("?") ? "&" : "?") + "body=" + body.replace(" ", "%20");
                }
                Desktop.getDesktop().mail(new URI(uriStr));
                setResult(true, "Email client opened successfully");
            } catch (Exception e) {
                setResult(false, "Error opening email client: " + e.getMessage());
            }
        } else {
            setResult(false, "No recipient email address provided");
        }
    }
}