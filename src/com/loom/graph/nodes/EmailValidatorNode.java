package com.loom.graph.nodes;

import com.loom.graph.*;
import java.util.regex.Pattern;
import java.util.regex.Matcher;

public class EmailValidatorNode extends Node {
    {
        nodeDescription = "Checks whether text matches the node's simple email-address regular expression and returns a Boolean; this is syntax checking only.";
    }

    private static final String EMAIL_REGEX = "^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+$";
    private static final Pattern EMAIL_PATTERN = Pattern.compile(EMAIL_REGEX);

    public EmailValidatorNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "email", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "isValid", IOState.OUTPUT, true));
    }

    @Override
    public void execute() {
        String email = (String) getAttribute("email").getValue();
        boolean isValid = validateEmail(email);
        getAttribute("isValid").setValue(isValid);
    }

    private boolean validateEmail(String email) {
        if (email == null) {
            return false;
        }
        Matcher matcher = EMAIL_PATTERN.matcher(email);
        return matcher.matches();
    }
}