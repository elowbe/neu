package com.loom;
import org.json.JSONArray;
import org.json.JSONObject;

public class JSONPrettyPrinter {
    private static final int DEFAULT_INDENT = 4;
    private static final int DEFAULT_VALUE_CAP = 100;
    
    /**
     * Pretty prints a JSONObject with capped string values
     * @param json The JSONObject to pretty print
     * @param maxValueLength Maximum length for string values before truncation
     * @return A formatted string representation of the JSON
     */
    public static String prettyPrint(JSONObject json, int maxValueLength) {
        return prettyPrintHelper(json, maxValueLength, 0);
    }
    
    /**
     * Overloaded method using default value cap
     */
    public static String prettyPrint(JSONObject json) {
        return prettyPrint(json, DEFAULT_VALUE_CAP);
    }
    
    private static String prettyPrintHelper(Object obj, int maxValueLength, int depth) {
        if (obj == null) {
            return "null";
        }
        
        StringBuilder sb = new StringBuilder();
        String indent = " ".repeat(depth * DEFAULT_INDENT);
        String innerIndent = " ".repeat((depth + 1) * DEFAULT_INDENT);
        
        if (obj instanceof JSONObject) {
            JSONObject json = (JSONObject) obj;
            sb.append("{\n");
            
            boolean first = true;
            for (String key : json.keySet()) {
                if (!first) {
                    sb.append(",\n");
                }
                first = false;
                
                sb.append(innerIndent)
                  .append("\"")
                  .append(key)
                  .append("\": ")
                  .append(formatValue(json.get(key), maxValueLength, depth + 1));
            }
            
            sb.append("\n").append(indent).append("}");
        } else if (obj instanceof JSONArray) {
            JSONArray array = (JSONArray) obj;
            sb.append("[\n");
            
            for (int i = 0; i < array.length(); i++) {
                if (i > 0) {
                    sb.append(",\n");
                }
                sb.append(innerIndent)
                  .append(formatValue(array.get(i), maxValueLength, depth + 1));
            }
            
            sb.append("\n").append(indent).append("]");
        } else {
            sb.append(formatPrimitive(obj, maxValueLength));
        }
        
        return sb.toString();
    }
    
    private static String formatValue(Object value, int maxValueLength, int depth) {
        if (value instanceof JSONObject || value instanceof JSONArray) {
            return prettyPrintHelper(value, maxValueLength, depth);
        }
        return formatPrimitive(value, maxValueLength);
    }
    
    private static String formatPrimitive(Object value, int maxValueLength) {
        if (value == null) {
            return "null";
        } else if (value instanceof String) {
            String str = (String) value;
            if (str.length() > maxValueLength) {
                str = str.substring(0, maxValueLength) + "...";
            }
            return "\"" + escapeString(str) + "\"";
        } else if (value instanceof Boolean || value instanceof Number) {
            return value.toString();
        } else {
            return "\"" + escapeString(value.toString()) + "\"";
        }
    }
    
    private static String escapeString(String str) {
        return str.replace("\\", "\\\\")
                 .replace("\"", "\\\"")
                 .replace("\b", "\\b")
                 .replace("\f", "\\f")
                 .replace("\n", "\\n")
                 .replace("\r", "\\r")
                 .replace("\t", "\\t");
    }
}