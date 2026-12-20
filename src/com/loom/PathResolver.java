package com.loom;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.jinteractive.main.Env;

public class PathResolver {
    /**
     * Resolves environment variables in a path string.
     * Handles ${VAR_NAME} and $VAR_NAME formats.
     * 
     * @param pathWithEnvVars Path string that may contain environment variables
     * @return Resolved path string with environment variables replaced with their values
     */
    public static String resolveEnvVars(String pathWithEnvVars) {
        if (pathWithEnvVars == null || pathWithEnvVars.isEmpty()) {
            return pathWithEnvVars;
        }

        // Pattern for ${VAR_NAME} format
        Pattern pattern1 = Pattern.compile("\\$\\{([^}]+)}");
        // Pattern for $VAR_NAME format
        Pattern pattern2 = Pattern.compile("\\$([a-zA-Z_][a-zA-Z0-9_]*)");

        String result = pathWithEnvVars;

        // Resolve ${VAR_NAME} format
        Matcher matcher1 = pattern1.matcher(result);
        while (matcher1.find()) {
            String envVar = matcher1.group(1);
            String envValue = Env.get(envVar);
            if (envValue != null) {
                result = result.replace("${" + envVar + "}", envValue);
            }
        }

        // Resolve $VAR_NAME format
        Matcher matcher2 = pattern2.matcher(result);
        while (matcher2.find()) {
            String envVar = matcher2.group(1);
            String envValue = Env.get(envVar);
            if (envValue != null) {
                result = result.replace("$" + envVar, envValue);
            }
        }

        return result;
    }
}