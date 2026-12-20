package com.jinteractive.gui;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;

import com.jinteractive.main.Colors;

public abstract class LanguageDefinition implements Serializable {
	private HashMap<String, Integer> keywords = new HashMap<String, Integer>();
	public static HashMap<String, LanguageDefinition> languages = new HashMap<>();
	public static ArrayList<String> languageNames = new ArrayList<String>();

	public LanguageDefinition(HashMap<String, Integer> keywords) {
		this.keywords = keywords;
	}

	public abstract void update(TextDisplay display, String text, int[][] colorTable);

	public HashMap<String, Integer> getKeywords() {
		return keywords;
	}

	public static LanguageDefinition getLanguage(String name) {
		return languages.get(name);
	}

	private static void createDefaultLanguage() {
		HashMap<String, Integer> defaultDef = new HashMap<String, Integer>();

		LanguageDefinition defaultLang = new LanguageDefinition(defaultDef) {
			public void update(TextDisplay display, String text, int[][] colorTable) {
				display.clearColorTable();
			}
		};
		languages.put("plain text", defaultLang);
		languageNames.add("plain text");
	}

	private static void createSeamLanguage() {
		HashMap<String, Integer> seamDef = new HashMap<String, Integer>();
		seamDef.put("for", 0xb55088);
		seamDef.put("if", 0xb55088);
		seamDef.put("else", 0xb55088);
		seamDef.put("while", 0xb55088);
		seamDef.put("int", 0x0095e9);
		seamDef.put("string", 0x0095e9);

		seamDef.put("float", 0x0095e9);
		seamDef.put("boolean", 0x0095e9);
		seamDef.put("struct", 0x0095e9);

		seamDef.put("function", 0xb55088);

		seamDef.put("thread", 0xb55088);

		seamDef.put("return", 0xf6757a);
		seamDef.put("print", 0xf6757a);
		seamDef.put("new", 0xf6757a);
		seamDef.put("{", 0xe4a672);
		seamDef.put("}", 0xe4a672);

		LanguageDefinition seamLang = new LanguageDefinition(seamDef) {
			public void update(TextDisplay display, String text, int[][] colorTable) {
				display.colorTermGroup(text, colorTable, seamDef);
				display.colorBetween(text, colorTable, "\"", "\"", "\\", 0xead4aa);
				display.colorBetween(text, colorTable, "#", ";", "\\", 0xead4aa);
			}
		};
		languages.put("seam", seamLang);
		languageNames.add("seam");
	}

	static boolean coloring;

	private static void createCLLanguage() {
		HashMap<String, Integer> clDef = new HashMap<String, Integer>();
		clDef.put("for", 0xb55088);
		clDef.put("if", 0xb55088);
		clDef.put("else", 0xb55088);
		clDef.put("while", 0xb55088);

		clDef.put("enum", 0x0095e9);
		clDef.put("half", 0x0095e9);
		clDef.put("bool", 0x0095e9);
		clDef.put("double", 0x0095e9);
		clDef.put("short", 0x0095e9);
		clDef.put("byte", 0x0095e9);
		clDef.put("struct", 0x0095e9);
		clDef.put("uint", 0x0095e9);
		clDef.put("image2d_t", 0x0095e9);
		clDef.put("image3d_t", 0x0095e9);
		clDef.put("int", 0x0095e9);
		clDef.put("float", 0x0095e9);
		clDef.put("char", 0x0095e9);
		clDef.put("long", 0x0095e9);
		clDef.put("uint", 0x0095e9);
		clDef.put("ulong", 0x0095e9);
		clDef.put("ushort", 0x0095e9);
		clDef.put("uchar", 0x0095e9);
		clDef.put("int2", 0x0095e9);
		clDef.put("float2", 0x0095e9);
		clDef.put("char2", 0x0095e9);
		clDef.put("long2", 0x0095e9);
		clDef.put("uint2", 0x0095e9);
		clDef.put("ulong2", 0x0095e9);
		clDef.put("ushort2", 0x0095e9);
		clDef.put("uchar2", 0x0095e9);
		clDef.put("int3", 0x0095e9);
		clDef.put("float3", 0x0095e9);
		clDef.put("char3", 0x0095e9);
		clDef.put("long3", 0x0095e9);
		clDef.put("uint3", 0x0095e9);
		clDef.put("ulong3", 0x0095e9);
		clDef.put("ushort3", 0x0095e9);
		clDef.put("uchar3", 0x0095e9);
		clDef.put("int4", 0x0095e9);
		clDef.put("float4", 0x0095e9);
		clDef.put("char4", 0x0095e9);
		clDef.put("long4", 0x0095e9);
		clDef.put("uint4", 0x0095e9);
		clDef.put("ulong4", 0x0095e9);
		clDef.put("ushort4", 0x0095e9);
		clDef.put("uchar4", 0x0095e9);
		clDef.put("__read_only", 0x0095e9);
		clDef.put("__write_only", 0x0095e9);

		clDef.put("protected", 0xb55088);
		clDef.put("typedef", 0xb55088);
		clDef.put("__global", 0xb55088);
		clDef.put("__kernel", 0xb55088);
		clDef.put("__local", 0xb55088);
		clDef.put("static", 0xb55088);
		clDef.put("unsigned", 0xb55088);
		clDef.put("final", 0xb55088);
		clDef.put("public", 0xb55088);
		clDef.put("private", 0xb55088);
		clDef.put("void", 0xb55088);
		clDef.put("extends", 0xb55088);
		clDef.put("public", 0xb55088);
		clDef.put("abstract", 0xb55088);
		clDef.put("import", 0xb55088);
		clDef.put("instanceof", 0xb55088);
		clDef.put("class", 0xb55088);
		clDef.put("package", 0xb55088);
		clDef.put("true", 0xb55088);
		clDef.put("false", 0xb55088);
		clDef.put("return", 0xf6757a);
		clDef.put("try", 0xb55088);
		clDef.put("interface", 0xb55088);
		clDef.put("this", 0xf6757a);
		clDef.put("super", 0xf6757a);
		clDef.put("new", 0xf6757a);
		clDef.put("null", 0xf6757a);
		clDef.put("continue", 0xb55088);
		clDef.put("break", 0xb55088);
		clDef.put("{", 0xe4a672);
		clDef.put("}", 0xe4a672);
		clDef.put("(", 0xe4a672);
		clDef.put(")", 0xe4a672);
		clDef.put(">", 0xe4a672);
		clDef.put("<", 0xe4a672);
		clDef.put("[", 0xe4a672);
		clDef.put("]", 0xe4a672);
		clDef.put(";", 0xe4a672);
		clDef.put(".", 0xe4a672);
		clDef.put(",", 0xe4a672);

		clDef.put("@Override", 0xe4a672);
		LanguageDefinition javaLang = new LanguageDefinition(clDef) {
			public void update(TextDisplay display, String text, int[][] colorTable) {
				coloring = true;
				display.colorTermGroup(text, colorTable, clDef);
				display.colorBetween(text, colorTable, "\"", "\"", "\\", 0xead4aa);
				display.colorBetween(text, colorTable, "/*", "*/", "\\", 0x8b9bb4);
				display.colorBetween(text, colorTable, "//", "\n", "~", 0x8b9bb4);
			}
		};
		languages.put("opencl", javaLang);
		languageNames.add("opencl");
	}

	private static void createJavaLanguage() {
		HashMap<String, Integer> javaDef = new HashMap<String, Integer>();
		javaDef.put("for", 0xb55088);
		javaDef.put("if", 0xb55088);
		javaDef.put("else", 0xb55088);
		javaDef.put("while", 0xb55088);

		javaDef.put("int", 0x0095e9);
		javaDef.put("enum", 0x0095e9);
		javaDef.put("float", 0x0095e9);
		javaDef.put("boolean", 0x0095e9);
		javaDef.put("double", 0x0095e9);
		javaDef.put("long", 0x0095e9);
		javaDef.put("short", 0x0095e9);
		javaDef.put("byte", 0x0095e9);
		javaDef.put("char", 0x0095e9);

		javaDef.put("protected", 0xb55088);
		javaDef.put("static", 0xb55088);
		javaDef.put("final", 0xb55088);
		javaDef.put("public", 0xb55088);
		javaDef.put("private", 0xb55088);
		javaDef.put("void", 0xb55088);
		javaDef.put("extends", 0xb55088);
		javaDef.put("public", 0xb55088);
		javaDef.put("abstract", 0xb55088);
		javaDef.put("import", 0xb55088);
		javaDef.put("instanceof", 0xb55088);
		javaDef.put("class", 0xb55088);
		javaDef.put("package", 0xb55088);
		javaDef.put("true", 0xb55088);
		javaDef.put("false", 0xb55088);
		javaDef.put("return", 0xf6757a);
		javaDef.put("try", 0xb55088);
		javaDef.put("interface", 0xb55088);
		javaDef.put("this", 0xf6757a);
		javaDef.put("super", 0xf6757a);
		javaDef.put("new", 0xf6757a);
		javaDef.put("null", 0xf6757a);
		javaDef.put("continue", 0xb55088);
		javaDef.put("break", 0xb55088);
		javaDef.put("{", 0xe4a672);
		javaDef.put("}", 0xe4a672);
		javaDef.put("(", 0xe4a672);
		javaDef.put(")", 0xe4a672);
		javaDef.put(">", 0xe4a672);
		javaDef.put("<", 0xe4a672);
		javaDef.put("||", 0xe4a672);
		javaDef.put("&&", 0xe4a672);
		javaDef.put("[", 0xe4a672);
		javaDef.put("]", 0xe4a672);
		javaDef.put(";", 0xe4a672);
		javaDef.put(".", 0xe4a672);
		javaDef.put(",", 0xe4a672);

		javaDef.put("@Override", 0xe4a672);
		LanguageDefinition javaLang = new LanguageDefinition(javaDef) {
			public void update(TextDisplay display, String text, int[][] colorTable) {
				coloring = true;
				display.colorTermGroup(text, colorTable, javaDef);

				display.colorBetween(text, colorTable, "/*", "*/", "\\", 0x8b9bb4);

				display.colorBetween(text, colorTable, "//", "\n", "~", 0x8b9bb4);
				display.colorBetween(text, colorTable, "\"", "\"", "\\", 0xead4aa);

			}
		};
		languages.put("java", javaLang);
		languageNames.add("java");
	}

	private static void createRustLanguage() {
		HashMap<String, Integer> rustDef = new HashMap<String, Integer>();
		rustDef.put("for", 0xb55088);
		rustDef.put("if", 0xb55088);
		rustDef.put("else", 0xb55088);
		rustDef.put("while", 0xb55088);

		rustDef.put("i8", 0x0095e9);
		rustDef.put("i16", 0x0095e9);
		rustDef.put("i32", 0x0095e9);
		rustDef.put("i64", 0x0095e9);
		rustDef.put("i128", 0x0095e9);
		rustDef.put("isize", 0x0095e9);
		rustDef.put("u8", 0x0095e9);
		rustDef.put("u16", 0x0095e9);
		rustDef.put("u32", 0x0095e9);
		rustDef.put("u64", 0x0095e9);
		rustDef.put("u128", 0x0095e9);
		rustDef.put("usize", 0x0095e9);
		rustDef.put("f32", 0x0095e9);
		rustDef.put("f64", 0x0095e9);
		rustDef.put("enum", 0x0095e9);
		rustDef.put("bool", 0x0095e9);
		rustDef.put("char", 0x0095e9);
		rustDef.put("struct", 0x0095e9);

		rustDef.put("as", 0xb55088);
		rustDef.put("const", 0xb55088);
		rustDef.put("crate", 0xb55088);
		rustDef.put("extern", 0xb55088);
		rustDef.put("fn", 0xb55088);
		rustDef.put("impl", 0xb55088);
		rustDef.put("in", 0xb55088);
		rustDef.put("let", 0xb55088);
		rustDef.put("loop", 0xb55088);
		rustDef.put("match", 0xb55088);
		rustDef.put("mod", 0xb55088);
		rustDef.put("move", 0xb55088);
		rustDef.put("mut", 0x0095e9);
		rustDef.put("pub", 0xb55088);
		rustDef.put("ref", 0xb55088);
		rustDef.put("self", 0xb55088);
		rustDef.put("Self", 0xb55088);
		rustDef.put("static", 0xb55088);

		rustDef.put("trait", 0xb55088);
		rustDef.put("type", 0xb55088);
		rustDef.put("unsafe", 0xb55088);
		rustDef.put("use", 0xb55088);
		rustDef.put("where", 0xb55088);

		rustDef.put("true", 0xb55088);
		rustDef.put("false", 0xb55088);
		rustDef.put("return", 0xf6757a);
		rustDef.put("try", 0xb55088);
		rustDef.put("interface", 0xb55088);
		rustDef.put("this", 0xf6757a);
		rustDef.put("super", 0xf6757a);
		rustDef.put("async", 0xf6757a);
		rustDef.put("await", 0xf6757a);
		rustDef.put("dyn", 0xf6757a);

		rustDef.put("new", 0xfee761);
		rustDef.put("null", 0xf6757a);
		rustDef.put("continue", 0xb55088);
		rustDef.put("break", 0xb55088);
		rustDef.put("{", 0xe4a672);
		rustDef.put("}", 0xe4a672);
		rustDef.put("(", 0xe4a672);
		rustDef.put(")", 0xe4a672);
		rustDef.put(">", 0xe4a672);
		rustDef.put("<", 0xe4a672);
		rustDef.put("|", 0xfee761);
		rustDef.put("&", 0xfee761);
		rustDef.put("[", 0xe4a672);
		rustDef.put("]", 0xe4a672);
		rustDef.put(";", 0xe4a672);
		rustDef.put(".", 0xe4a672);
		rustDef.put(",", 0xe4a672);
		for (char digit = 0; digit < 10; digit++) {
			rustDef.put(digit+"", 0xe4a672);
		}
		int numColor = 0x3e8948;
		rustDef.put("0",  numColor);

		
		rustDef.put("warning", 0xf77622);
		rustDef.put("error", 0xff0044);
		rustDef.put("note", 0xb55088);	
		rustDef.put("warning:", 0xf77622);
		rustDef.put("error:", 0xff0044);
		rustDef.put("note:", 0xb55088);
		LanguageDefinition rustLang = new LanguageDefinition(rustDef) {
			public void update(TextDisplay display, String text, int[][] colorTable) {
				coloring = true;
				int numColor = 0xf6757a;
				rustDef.put("0",  numColor);
				display.colorBetween(text, colorTable, "#", "\n", "~", 0xf77622);
				display.colorBetween(text, colorTable, "$", "\n", "~", 0x0095e9);
			
				display.colorTermGroup(text, colorTable, rustDef);
				display.colorBetween(text, colorTable, "/*", "*/", "\\", 0x8b9bb4);
				display.colorBetween(text, colorTable, "-->", "\n", "~", 0x8b9bb4);

				// display.colorBetween(text, colorTable, ">", "|", "~", 0xff0044);
				display.colorBetween(text, colorTable, "//", "\n", "~", 0x8b9bb4);
				display.colorBetween(text, colorTable, "\"", "\"", "\\", 0xead4aa);
				// display.colorBetween(text, colorTable, "'", "'", "\\", 0xead4aa);
				display.colorBetween(text, colorTable, "r#", "#", "\\", 0xead4aa);
				display.colorBetween(text, colorTable, "b'", "'", "\\", 0xead4aa);
				display.colorBetween(text, colorTable, "br#", "#", "\\", 0xead4aa);

			}
		};
		languages.put("rust", rustLang);
		languageNames.add("rust");
	}
	private static void createPythonLanguage() {
		HashMap<String, Integer> pythonDef = new HashMap<String, Integer>();
		
		// Mapping Python keywords and symbols to colors
		pythonDef.put("False", Colors.toInt(Colors.purple));
		pythonDef.put("def", Colors.toInt(Colors.blue));
		pythonDef.put("if", Colors.toInt(Colors.blue));
		pythonDef.put("raise", Colors.toInt(Colors.blue));
		pythonDef.put("None", Colors.toInt(Colors.purple));
		pythonDef.put("del", Colors.toInt(Colors.blue));
		pythonDef.put("import", Colors.toInt(Colors.blue));
		pythonDef.put("return", Colors.toInt(Colors.blue));
		pythonDef.put("True", Colors.toInt(Colors.purple));
		pythonDef.put("elif", Colors.toInt(Colors.blue));
		pythonDef.put("in", Colors.toInt(Colors.blue));
		pythonDef.put("try", Colors.toInt(Colors.blue));
		pythonDef.put("and", Colors.toInt(Colors.blue));
		pythonDef.put("else", Colors.toInt(Colors.blue));
		pythonDef.put("is", Colors.toInt(Colors.blue));
		pythonDef.put("while", Colors.toInt(Colors.blue));
		pythonDef.put("as", Colors.toInt(Colors.blue));
		pythonDef.put("except", Colors.toInt(Colors.blue));
		pythonDef.put("lambda", Colors.toInt(Colors.blue));
		pythonDef.put("with", Colors.toInt(Colors.blue));
		pythonDef.put("assert", Colors.toInt(Colors.blue));
		pythonDef.put("finally", Colors.toInt(Colors.blue));
		pythonDef.put("nonlocal", Colors.toInt(Colors.blue));
		pythonDef.put("yield", Colors.toInt(Colors.blue));
		pythonDef.put("break", Colors.toInt(Colors.blue));
		pythonDef.put("for", Colors.toInt(Colors.blue));
		pythonDef.put("not", Colors.toInt(Colors.blue));
		pythonDef.put("class", Colors.toInt(Colors.blue));
		pythonDef.put("from", Colors.toInt(Colors.blue));
		pythonDef.put("or", Colors.toInt(Colors.blue));
		pythonDef.put("continue", Colors.toInt(Colors.blue));
		pythonDef.put("global", Colors.toInt(Colors.blue));
		pythonDef.put("pass", Colors.toInt(Colors.blue));
		// Special characters
		pythonDef.put("{", Colors.toInt(Colors.red));
		pythonDef.put("}", Colors.toInt(Colors.red));
		pythonDef.put("(", Colors.toInt(Colors.orange));
		pythonDef.put(")", Colors.toInt(Colors.orange));

		pythonDef.put(">", 0xe4a672);
		pythonDef.put("<", 0xe4a672);
		pythonDef.put("|", 0xfee761);
		pythonDef.put("&", 0xfee761);
		pythonDef.put("[", 0xe4a672);
		pythonDef.put("]", 0xe4a672);
		pythonDef.put(";", 0xe4a672);
		pythonDef.put(".", 0xe4a672);
		pythonDef.put(",", 0xe4a672);
		for (char digit = 0; digit < 10; digit++) {
			pythonDef.put(digit+"", 0xe4a672);
		}
		int numColor = 0x3e8948;
	

		LanguageDefinition pythonLang = new LanguageDefinition(pythonDef) {
			public void update(TextDisplay display, String text, int[][] colorTable) {
				coloring = true;
				int numColor = 0xf6757a;
				pythonDef.put("0",  numColor);
				display.colorBetween(text, colorTable, "#", "\n", "~", 0xf77622);
				display.colorBetween(text, colorTable, "$", "\n", "~", 0x0095e9);
				display.colorBetween(text, colorTable, "\"", "\"", "\\", Colors.toInt(Colors.green));
				display.colorBetween(text, colorTable, "\'", "\'", "\\", Colors.toInt(Colors.green));
				display.colorTermGroup(text, colorTable, pythonDef);

			}
		};
		languages.put("python", pythonLang);
		languageNames.add("python");
	}
	private static void createJinLanguage() {
		HashMap<String, Integer> jinDef = new HashMap<String, Integer>();
		jinDef.put("ROW", 0xfee761);
		jinDef.put("COL", 0xfee761);
		jinDef.put("COLUMN", 0xfee761);
		jinDef.put("PAGE", 0xfee761);
		jinDef.put("SECTION", 0xfee761);
		jinDef.put("MENUBAR", 0xfee761);
		jinDef.put("SCROLL", 0xfee761);

		// 0x8b9bb4
		jinDef.put("BUTTON", 0x0095e9);
		jinDef.put("TAB", 0x0095e9);
		jinDef.put("TABBUTTON", 0x0095e9);
		jinDef.put("SLIDER", 0x0095e9);
		jinDef.put("VSLIDER", 0x0095e9);
		jinDef.put("TOGGLE", 0x0095e9);
		jinDef.put("INPUT", 0x0095e9);
		jinDef.put("TEXTINPUT", 0x0095e9);
		jinDef.put("TEXTAREA", 0x0095e9);
		jinDef.put("CODE", 0x0095e9);
		jinDef.put("FLOATINPUT", 0x0095e9);
		jinDef.put("INTINPUT", 0x0095e9);
		jinDef.put("NUMBER", 0x0095e9);
		jinDef.put("LABEL", 0x0095e9);
		jinDef.put("TEXTLABEL", 0x0095e9);
		jinDef.put("CHECKBOX", 0x0095e9);
		jinDef.put("VR", 0x0095e9);
		jinDef.put("HR", 0x0095e9);
		jinDef.put("CANVAS", 0x0095e9);
		jinDef.put("HEADER", 0x0095e9);
		jinDef.put("HEAD", 0x0095e9);
		jinDef.put("PARAGRAPH", 0x0095e9);
		jinDef.put("P", 0x0095e9);
		jinDef.put("SELECT", 0x0095e9);
		jinDef.put("SECRET", 0x0095e9);
		jinDef.put("DIR", 0x0095e9);
		jinDef.put("FOLDER", 0x0095e9);
		jinDef.put("PATH", 0x0095e9);
		jinDef.put("SPACE", 0x0095e9);
		jinDef.put("MENUBUTTON", 0x0095e9);
		jinDef.put("SELECTBUTTON", 0x0095e9);
		jinDef.put("MENU", 0x0095e9);
		jinDef.put("RETURN", 0x3e8948);
		jinDef.put("ENTER", 0x3e8948);

		jinDef.put("START", 0x8b9bb4);
		jinDef.put("END", 0x8b9bb4);

		jinDef.put("for", 0xb55088);
		jinDef.put("if", 0xb55088);
		jinDef.put("else", 0xb55088);
		jinDef.put("while", 0xb55088);

		jinDef.put("#include", 0x95e900);
		jinDef.put("int", 0x0095e9);
		jinDef.put("enum", 0x0095e9);
		jinDef.put("float", 0x0095e9);
		jinDef.put("boolean", 0x0095e9);
		jinDef.put("double", 0x0095e9);
		jinDef.put("long", 0x0095e9);
		jinDef.put("short", 0x0095e9);
		jinDef.put("byte", 0x0095e9);
		jinDef.put("char", 0x0095e9);

		jinDef.put("protected", 0xb55088);
		jinDef.put("static", 0xb55088);
		jinDef.put("final", 0xb55088);
		jinDef.put("public", 0xb55088);
		jinDef.put("private", 0xb55088);
		jinDef.put("void", 0xb55088);
		jinDef.put("extends", 0xb55088);
		jinDef.put("public", 0xb55088);
		jinDef.put("abstract", 0xb55088);
		jinDef.put("import", 0xb55088);
		jinDef.put("instanceof", 0xb55088);
		jinDef.put("class", 0xb55088);
		jinDef.put("package", 0xb55088);
		jinDef.put("true", 0xb55088);
		jinDef.put("false", 0xb55088);
		jinDef.put("return", 0xf6757a);
		jinDef.put("switch", 0xb55088);
		jinDef.put("try", 0xb55088);
		jinDef.put("interface", 0xb55088);
		jinDef.put("this", 0xf6757a);
		jinDef.put("super", 0xf6757a);
		jinDef.put("new", 0xf6757a);
		jinDef.put("null", 0xf6757a);
		jinDef.put("continue", 0xb55088);
		jinDef.put("break", 0xb55088);
		jinDef.put("case", 0xb55088);
		jinDef.put("default", 0xb55088);
		jinDef.put("default:", 0xb55088);

		jinDef.put("{", 0xe4a672);
		jinDef.put("}", 0xe4a672);
		jinDef.put("(", 0xe4a672);
		jinDef.put(")", 0xe4a672);
		jinDef.put(">", 0xe4a672);
		jinDef.put("<", 0xe4a672);
		jinDef.put("||", 0xe4a672);
		jinDef.put("&&", 0xe4a672);
		jinDef.put("[", 0xe4a672);
		jinDef.put("]", 0xe4a672);
		jinDef.put(";", 0xe4a672);
		jinDef.put(".", 0xe4a672);
		jinDef.put(",", 0xe4a672);
		jinDef.put(":", 0xe4a672);
		jinDef.put("@Override", 0xe4a672);
		LanguageDefinition jinLang = new LanguageDefinition(jinDef) {
			public void update(TextDisplay display, String text, int[][] colorTable) {
				coloring = true;
				display.colorTermGroup(text, colorTable, jinDef);

				display.colorBetween(text, colorTable, "/*", "*/", "\\", 0x8b9bb4);

				display.colorBetween(text, colorTable, "//", "\n", "~", 0x8b9bb4);
				display.colorBetween(text, colorTable, "\"", "\"", "\\", 0xead4aa);
				
			}
		};
		languages.put("jin", jinLang);
		languageNames.add("jin");
	}

	private static void createHtmlLanguage() {
		HashMap<String, Integer> htmlDef = new HashMap<String, Integer>();
		int attributeColor = 0x8b9bb4;
		int tagColor = 0x0095E9;// 0x124E89;
		int endingColor = 0x5A6988;

		htmlDef.put("id", attributeColor);
		htmlDef.put("class", attributeColor);
		htmlDef.put("style", attributeColor);
		htmlDef.put("href", attributeColor);
		htmlDef.put("onclick", attributeColor);
		htmlDef.put("class", attributeColor);
		htmlDef.put("type", attributeColor);
		htmlDef.put("DOCTYPE", tagColor);

		LanguageDefinition htmlLang = new LanguageDefinition(htmlDef) {
			public void update(TextDisplay display, String text, int[][] colorTable) {
				display.colorBetween(text, colorTable, "<!--", "-->", null, endingColor);
				display.colorBetween(text, colorTable, "<", ">", null, 0x124e89, true);
				display.colorBetween(text, colorTable, "<", ">", null, tagColor, false);
				display.colorTermGroup(text, colorTable, htmlDef);
				display.colorBetween(text, colorTable, "\"", "\"", "\\", 0xead4aa);
				display.colorBetween(text, colorTable, ">", "<", null, 0xffffff, false);

			}
		};
		languages.put("html", htmlLang);
		languageNames.add("html");
	}

	public static void init() {
		languageNames.clear();
		createDefaultLanguage();
		createJinLanguage();
		createPythonLanguage();
		createJavaLanguage();
		createHtmlLanguage();
		createCLLanguage();
		createRustLanguage();
	}
}