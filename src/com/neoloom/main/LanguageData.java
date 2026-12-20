package com.neoloom.main;

import java.awt.Color;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

import com.jinteractive.main.Colors;

public class LanguageData {
    private String name;
    private Map<String, Color> keywordColors;
    private Pattern tokenPattern;
    private String singleLineCommentStart;
    private String multiLineCommentStart;
    private String multiLineCommentEnd;

    public LanguageData(String name, String tokenPattern, String singleLineCommentStart, 
                        String multiLineCommentStart, String multiLineCommentEnd) {
        this.name = name;
        this.keywordColors = new HashMap<>();
        this.tokenPattern = Pattern.compile(tokenPattern);
        this.singleLineCommentStart = singleLineCommentStart;
        this.multiLineCommentStart = multiLineCommentStart;
        this.multiLineCommentEnd = multiLineCommentEnd;
    }

    public void addKeyword(String keyword, Color color) {
        keywordColors.put(keyword, color);
    }

    // Getters
    public String getName() { return name; }
    public Map<String, Color> getKeywordColors() { return keywordColors; }
    public Pattern getTokenPattern() { return tokenPattern; }
    public String getSingleLineCommentStart() { return singleLineCommentStart; }
    public String getMultiLineCommentStart() { return multiLineCommentStart; }
    public String getMultiLineCommentEnd() { return multiLineCommentEnd; }

    
    public static LanguageData getJavaLang() {
		LanguageData java = new LanguageData("Java",
				"\\b\\w+\\b|//.*|/\\*[\\s\\S]*?\\*/|\"(?:\\\\\"|[^\"])*\"|'(?:\\\\'|[^'])*'|[{}()\\[\\].;:]+|\\+|-|\\*|/|%|=|>|<|!|&|\\||\\^|~|\\?",
				"//", "/*", "*/");

		// Keywords
		String[] keywords = { "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class",
				"const", "continue", "default", "do", "double", "else", "enum", "extends", "final", "finally", "float",
				"for", "if", "implements", "import", "instanceof", "int", "interface", "long", "native", "new",
				"package", "private", "protected", "public", "return", "short", "static", "strictfp", "super", "switch",
				"synchronized", "this", "throw", "throws", "transient", "try", "void", "volatile", "while" };
		for (String keyword : keywords) {
			java.addKeyword(keyword, Colors.blue);
		}

		// Literals
		String[] literals = { "true", "false", "null" };
		for (String literal : literals) {
			java.addKeyword(literal, Colors.brown); // Brown
		}

		// Primitive types
		String[] primitives = { "boolean", "byte", "char", "double", "float", "int", "long", "short" };
		for (String primitive : primitives) {
			java.addKeyword(primitive, Colors.green); // Dark Green
		}

		// Common classes
		String[] commonClasses = { "String", "System", "Object", "Class", "Exception", "Throwable",
				"RuntimeException" };
		for (String className : commonClasses) {
			java.addKeyword(className, Colors.purple); // Purple
		}

		// Annotations
		java.addKeyword("@Override", new Color(255, 128, 0)); // Orange
		java.addKeyword("@Deprecated", new Color(255, 128, 0));
		java.addKeyword("@SuppressWarnings", new Color(255, 128, 0));

		return java;
	}
    public static LanguageData getMarkdownLang() {
        LanguageData markdown = new LanguageData("Markdown",
                "(?s)(`{3}[\\s\\S]*?`{3})|(`{1,2}[^`\\n]+`{1,2})|(!?\\[.*?\\]\\(.*?\\))|([*_~]{1,3}[^\\s*_~][^*_~]*[^\\s*_~][*_~]{1,3})|^#+.*$|^[-=]{3,}$|^>.*$|^\\d+\\..*$|^-\\s.*$",
                null, null, null);

        // Headers
        markdown.addKeyword("#", Colors.blue);
        markdown.addKeyword("##", Colors.blue);
        markdown.addKeyword("###", Colors.blue);
        markdown.addKeyword("####", Colors.blue);
        markdown.addKeyword("#####", Colors.blue);
        markdown.addKeyword("######", Colors.blue);

        // Emphasis
        markdown.addKeyword("*", Colors.green);
        markdown.addKeyword("_", Colors.green);
        markdown.addKeyword("**", Colors.green);
        markdown.addKeyword("__", Colors.green);

        // Code
        markdown.addKeyword("`", Colors.red);
        markdown.addKeyword("```", Colors.red);

        // Links and Images
        markdown.addKeyword("[", Colors.purple);
        markdown.addKeyword("](", Colors.purple);
        markdown.addKeyword("![", Colors.purple);

        // Blockquotes
        markdown.addKeyword(">", Colors.orange);

        // Lists
        markdown.addKeyword("-", Colors.lightblue);
        markdown.addKeyword("1.", Colors.lightblue);

        return markdown;
    }
    
    public static LanguageData getPlainTextLang() {
        LanguageData plainText = new LanguageData("Plain Text",
                // Regex pattern for comments, strings, and numbers
                "(/\\*[\\s\\S]*?\\*/)|(//.*)|(\"(?:\\\\.|[^\\\\\"])*\")|('(?:\\\\.|[^\\\\'])*')|(\\b\\d+(\\.\\d+)?([eE][+-]?\\d+)?\\b)",
                "//", "/*", "*/");

        // Single-line comments
        plainText.addKeyword("//", Colors.gray);

        // Multi-line comments
        plainText.addKeyword("/*", Colors.gray);
        plainText.addKeyword("*/", Colors.gray);

        // Strings (both single and double quotes)
        plainText.addKeyword("\"", Colors.green);
        plainText.addKeyword("'", Colors.green);

        // Numbers (implicit highlighting through regex)

        return plainText;
    }
}