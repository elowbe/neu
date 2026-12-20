package com.loom.graph.nodes;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import java.util.*;

public class IsNode extends Node {
    {
        nodeDescription = "Checks whether an object is an instance of the class named by className, resolving common aliases, package prefixes, and class hierarchy names; returns the match and resolved class name.";
    }

    // Common package prefixes to search
    private static final String[] COMMON_PACKAGES = {
        "java.lang.",
        "java.util.",
        "java.io.",
        "java.awt.",
        "java.awt.image.",
        "javax.swing.",
        "com.loom.",
        "com.loom.graph.",
        "" // For direct class names
    };

    // Common class name mappings
    private static final Map<String, String> CLASS_ALIASES = new HashMap<String, String>() {{
        put("string", "java.lang.String");
        put("integer", "java.lang.Integer");
        put("int", "java.lang.Integer");
        put("boolean", "java.lang.Boolean");
        put("list", "java.util.List");
        put("arraylist", "java.util.ArrayList");
        put("map", "java.util.Map");
        put("hashmap", "java.util.HashMap");
        put("bufferedimage", "java.awt.image.BufferedImage");
        put("file", "java.io.File");
        put("double", "java.lang.Double");
        put("float", "java.lang.Float");
        put("long", "java.lang.Long");
    }};

    public IsNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Object.class, "object", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "className", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "isInstance", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "matchedClass", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Object object = getAttributeValueAs("object", Object.class);
        String className = getAttributeValueAs("className", String.class);
        
        if (object == null || className == null) {
            setError("Object and className cannot be null");
            return;
        }

        try {
            // Normalize the class name
            String normalizedClassName = className.toLowerCase().replace(" ", "");
            
            // Check aliases first
            String aliasedClass = CLASS_ALIASES.get(normalizedClassName);
            if (aliasedClass != null) {
                checkInstance(object, aliasedClass);
                return;
            }

            // If it contains a dot, try direct class loading first
            if (className.contains(".")) {
                try {
                    Class<?> targetClass = Class.forName(className);
                    setResult(targetClass.isInstance(object), targetClass.getName());
                    return;
                } catch (ClassNotFoundException e) {
                    // Continue with package search
                }
            }

            // Try each common package
            for (String packagePrefix : COMMON_PACKAGES) {
                try {
                    String fullClassName = packagePrefix + className;
                    Class<?> targetClass = Class.forName(fullClassName);
                    setResult(targetClass.isInstance(object), targetClass.getName());
                    return;
                } catch (ClassNotFoundException e) {
                    // Continue searching
                }
            }

            // If we get here, try to guess from object's actual class hierarchy
            Class<?> objectClass = object.getClass();
            Set<Class<?>> hierarchy = getClassHierarchy(objectClass);
            
            // Check if any class in the hierarchy matches the simple name
            for (Class<?> cls : hierarchy) {
                if (cls.getSimpleName().toLowerCase().equals(normalizedClassName) ||
                    cls.getName().toLowerCase().endsWith("." + normalizedClassName)) {
                    setResult(true, cls.getName());
                    return;
                }
            }

            setError("Could not find matching class for: " + className);

        } catch (Exception e) {
            setError("Error checking instance: " + e.getMessage());
        }
    }

    private Set<Class<?>> getClassHierarchy(Class<?> cls) {
        Set<Class<?>> hierarchy = new HashSet<>();
        while (cls != null) {
            hierarchy.add(cls);
            // Add interfaces
            for (Class<?> iface : cls.getInterfaces()) {
                hierarchy.add(iface);
            }
            cls = cls.getSuperclass();
        }
        return hierarchy;
    }

    private void checkInstance(Object object, String className) {
        try {
            Class<?> targetClass = Class.forName(className);
            setResult(targetClass.isInstance(object), targetClass.getName());
        } catch (ClassNotFoundException e) {
            setError("Class not found: " + className);
        }
    }

    private void setResult(boolean result, String matchedClassName) {
        setAttributeValue("isInstance", result);
        setAttributeValue("matchedClass", matchedClassName);
        setAttributeValue("error", null);
    }

    private void setError(String message) {
        setAttributeValue("isInstance", null);
        setAttributeValue("matchedClass", null);
        setAttributeValue("error", message);
    }
}