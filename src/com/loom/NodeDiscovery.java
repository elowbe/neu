package com.loom;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.json.JSONObject;

import com.loom.graph.Node;

public class NodeDiscovery {
    
    public static String[] findNodeClasses() {
        try {
            List<Class<?>> classes = ClassFinder.getClasses("com.loom");
            ArrayList<String> nodeClasses = new ArrayList<>();
            
            for (Class<?> clazz : classes) {
                if (Node.class.isAssignableFrom(clazz) && !clazz.equals(Node.class)) {
                    nodeClasses.add(clazz.getName());
                }
            }
            
            return nodeClasses.toArray(new String[0]);
        } catch (Exception e) {
            e.printStackTrace();
            return new String[0];
        }
    }
    
    public static JSONObject loadNodeFiles(String directoryPath) {
        JSONObject nodeFiles = new JSONObject();
        Path dir = Paths.get(directoryPath);
        
        try (Stream<Path> walk = Files.walk(dir)) {
            List<Path> javaFiles = walk
                .filter(Files::isRegularFile)
                .filter(p -> p.toString().endsWith(".java"))
                .collect(Collectors.toList());
                
            for (Path file : javaFiles) {
                String content = Files.readString(file);
                String className = file.getFileName().toString().replace(".java", "");
                nodeFiles.put(className, content);
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
        
        return nodeFiles;
    }
}

class ClassFinder {
    public static List<Class<?>> getClasses(String packageName) throws Exception {
        List<Class<?>> classes = new ArrayList<>();
        String path = packageName.replace('.', '/');
        
        ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
        if (classLoader == null) {
            classLoader = ClassFinder.class.getClassLoader();
        }
        
        File[] files = new File(classLoader.getResource(path).getFile()).listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.isDirectory()) {
                    classes.addAll(getClasses(packageName + "." + file.getName()));
                } else if (file.getName().endsWith(".class")) {
                    String className = packageName + "." + file.getName().substring(0, file.getName().length() - 6);
                    classes.add(Class.forName(className));
                }
            }
        }
        
        return classes;
    }
}