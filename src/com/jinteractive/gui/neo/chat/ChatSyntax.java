package com.jinteractive.gui.neo.chat;

import java.awt.Color;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Language-agnostic syntax highlighter for chat code blocks. It recognises comments,
 * strings, numbers, keywords, types and calls well enough for the common languages models
 * emit, and carries block-comment state across lines.
 */
public final class ChatSyntax {
	public static final class Palette {
		public Color text = new Color(0xE6E6E6);
		public Color keyword = new Color(0xFF6FA3);
		public Color string = new Color(0xA6DB7D);
		public Color number = new Color(0xF5A97F);
		public Color comment = new Color(0x737B86);
		public Color type = new Color(0x7FD6F0);
		public Color function = new Color(0x8FB3FF);
		public Color punctuation = new Color(0xB4B4B4);
		public Color tag = new Color(0xFF6FA3);
		public Color attribute = new Color(0xF5C97F);
	}

	public static final class Token {
		public final String text;
		public final Color color;

		Token(String text, Color color) {
			this.text = text;
			this.color = color;
		}
	}

	private static final Set<String> KEYWORDS = new HashSet<>(Arrays.asList(
			// C family / Java / C# / JS / TS / Go / Rust / Swift / Kotlin
			"abstract", "async", "await", "break", "case", "catch", "class", "const", "continue", "default", "defer",
			"delete", "do", "else", "enum", "export", "extends", "final", "finally", "for", "fn", "func", "function",
			"go", "if", "impl", "implements", "import", "in", "instanceof", "interface", "let", "match", "mod", "mut",
			"new", "nil", "null", "package", "private", "protected", "pub", "public", "record", "return", "sealed",
			"static", "struct", "super", "switch", "synchronized", "this", "throw", "throws", "trait", "try", "type",
			"typeof", "use", "val", "var", "void", "volatile", "when", "where", "while", "yield", "true", "false",
			"undefined", "readonly", "override", "virtual", "namespace", "using", "operator", "template", "typename",
			"inline", "extern", "unsafe", "loop", "self", "Self", "crate", "dyn", "ref", "move", "chan", "select",
			"range", "map", "of", "as", "from", "is", "not", "and", "or",
			// Python / Ruby / shell / Lua
			"def", "elif", "except", "lambda", "pass", "raise", "with", "global", "nonlocal", "None", "True", "False",
			"assert", "del", "print", "end", "then", "fi", "esac", "done", "echo", "local", "function", "elsif",
			"unless", "until", "begin", "rescue", "ensure", "module", "require", "export", "source",
			// SQL
			"select", "from", "where", "insert", "into", "values", "update", "set", "delete", "create", "table",
			"drop", "alter", "join", "left", "right", "inner", "outer", "on", "group", "by", "order", "having",
			"limit", "offset", "union", "distinct", "primary", "key", "foreign", "references", "index", "view",
			"and", "or", "not", "null", "like", "between", "exists", "case", "when", "then", "else", "end", "count",
			"sum", "avg", "min", "max", "asc", "desc"));

	private static final Set<String> TYPES = new HashSet<>(Arrays.asList("int", "long", "short", "byte", "char",
			"float", "double", "boolean", "bool", "string", "str", "String", "Object", "u8", "u16", "u32", "u64",
			"usize", "i8", "i16", "i32", "i64", "isize", "f32", "f64", "number", "any", "unknown", "never", "dict",
			"list", "tuple", "set", "uint", "int32", "int64", "float32", "float64", "rune", "error", "Vec", "Option",
			"Result", "Box", "List", "Map", "Set", "Integer", "Long", "Double", "Float", "Boolean", "varchar", "text",
			"integer", "bigint", "serial", "timestamp", "date"));

	private enum CommentStyle {
		SLASH, HASH, DASH, NONE
	}

	private ChatSyntax() {
	}

	/**
	 * Tokenises {@code code} into one token list per source line.
	 */
	public static List<List<Token>> highlight(String code, String language, Palette palette) {
		String lang = language == null ? "" : language.toLowerCase(Locale.ROOT).trim();
		String[] lines = code.split("\n", -1);
		List<List<Token>> result = new ArrayList<>(lines.length);
		if (isPlain(lang)) {
			for (String line : lines) {
				List<Token> tokens = new ArrayList<>();
				tokens.add(new Token(line, palette.text));
				result.add(tokens);
			}
			return result;
		}
		boolean markup = lang.equals("html") || lang.equals("xml") || lang.equals("svg") || lang.equals("vue");
		CommentStyle comments = commentStyle(lang);
		boolean sqlCaseInsensitive = lang.equals("sql") || lang.equals("mysql") || lang.equals("postgresql");
		boolean inBlockComment = false;
		for (String line : lines) {
			List<Token> tokens = new ArrayList<>();
			if (markup) {
				inBlockComment = highlightMarkupLine(line, palette, tokens, inBlockComment);
			} else {
				inBlockComment = highlightLine(line, comments, sqlCaseInsensitive, palette, tokens, inBlockComment);
			}
			result.add(tokens);
		}
		return result;
	}

	private static boolean isPlain(String lang) {
		return lang.equals("text") || lang.equals("txt") || lang.equals("plain") || lang.equals("plaintext")
				|| lang.equals("markdown") || lang.equals("md") || lang.equals("log") || lang.equals("output");
	}

	private static CommentStyle commentStyle(String lang) {
		switch (lang) {
		case "python":
		case "py":
		case "bash":
		case "sh":
		case "shell":
		case "zsh":
		case "console":
		case "ruby":
		case "rb":
		case "yaml":
		case "yml":
		case "toml":
		case "perl":
		case "r":
		case "dockerfile":
		case "makefile":
		case "powershell":
		case "ps1":
		case "ini":
		case "conf":
			return CommentStyle.HASH;
		case "sql":
		case "mysql":
		case "postgresql":
		case "lua":
		case "haskell":
		case "hs":
			return CommentStyle.DASH;
		case "json":
			return CommentStyle.NONE;
		default:
			return CommentStyle.SLASH;
		}
	}

	private static boolean highlightLine(String line, CommentStyle comments, boolean caseInsensitive,
			Palette palette, List<Token> out, boolean inBlockComment) {
		int i = 0;
		int length = line.length();
		StringBuilder plain = new StringBuilder();
		while (i < length) {
			if (inBlockComment) {
				int end = line.indexOf("*/", i);
				int stop = end < 0 ? length : end + 2;
				flushPlain(plain, palette, out);
				out.add(new Token(line.substring(i, stop), palette.comment));
				i = stop;
				inBlockComment = end < 0;
				continue;
			}
			char c = line.charAt(i);
			if (comments == CommentStyle.SLASH && c == '/' && i + 1 < length) {
				char next = line.charAt(i + 1);
				if (next == '/') {
					flushPlain(plain, palette, out);
					out.add(new Token(line.substring(i), palette.comment));
					return false;
				}
				if (next == '*') {
					inBlockComment = true;
					flushPlain(plain, palette, out);
					int end = line.indexOf("*/", i + 2);
					int stop = end < 0 ? length : end + 2;
					out.add(new Token(line.substring(i, stop), palette.comment));
					inBlockComment = end < 0;
					i = stop;
					continue;
				}
			}
			if (comments == CommentStyle.HASH && c == '#' && (i == 0 || Character.isWhitespace(line.charAt(i - 1)))) {
				flushPlain(plain, palette, out);
				out.add(new Token(line.substring(i), palette.comment));
				return false;
			}
			if (comments == CommentStyle.DASH && c == '-' && i + 1 < length && line.charAt(i + 1) == '-') {
				flushPlain(plain, palette, out);
				out.add(new Token(line.substring(i), palette.comment));
				return false;
			}
			if (c == '"' || c == '\'' || c == '`') {
				int end = i + 1;
				while (end < length) {
					char ch = line.charAt(end);
					if (ch == '\\') {
						end += 2;
						continue;
					}
					if (ch == c) {
						end++;
						break;
					}
					end++;
				}
				end = Math.min(end, length);
				flushPlain(plain, palette, out);
				out.add(new Token(line.substring(i, end), palette.string));
				i = end;
				continue;
			}
			if (Character.isDigit(c) && (i == 0 || !Character.isLetterOrDigit(line.charAt(i - 1)) && line.charAt(i - 1) != '_')) {
				int end = i + 1;
				while (end < length && (Character.isLetterOrDigit(line.charAt(end)) || line.charAt(end) == '.'
						|| line.charAt(end) == '_')) {
					end++;
				}
				flushPlain(plain, palette, out);
				out.add(new Token(line.substring(i, end), palette.number));
				i = end;
				continue;
			}
			if (Character.isLetter(c) || c == '_' || c == '$' || c == '@') {
				int end = i + 1;
				while (end < length && (Character.isLetterOrDigit(line.charAt(end)) || line.charAt(end) == '_'
						|| line.charAt(end) == '$')) {
					end++;
				}
				String word = line.substring(i, end);
				String lookup = caseInsensitive ? word.toLowerCase(Locale.ROOT) : word;
				Color color = null;
				if (c == '@') {
					color = palette.attribute;
				} else if (KEYWORDS.contains(lookup)) {
					color = palette.keyword;
				} else if (TYPES.contains(word)) {
					color = palette.type;
				} else {
					int after = end;
					while (after < length && line.charAt(after) == ' ') {
						after++;
					}
					if (after < length && line.charAt(after) == '(') {
						color = palette.function;
					} else if (Character.isUpperCase(c) && word.length() > 1 && !isAllUpper(word)) {
						color = palette.type;
					}
				}
				if (color == null) {
					plain.append(word);
				} else {
					flushPlain(plain, palette, out);
					out.add(new Token(word, color));
				}
				i = end;
				continue;
			}
			if ("{}[]();,.:=<>+-*/%!&|^~?".indexOf(c) >= 0) {
				flushPlain(plain, palette, out);
				int end = i + 1;
				while (end < length && "{}[]();,.:=<>+-*/%!&|^~?".indexOf(line.charAt(end)) >= 0
						&& !(line.charAt(end) == '/' && end + 1 < length && (line.charAt(end + 1) == '/' || line.charAt(end + 1) == '*'))) {
					end++;
				}
				out.add(new Token(line.substring(i, end), palette.punctuation));
				i = end;
				continue;
			}
			plain.append(c);
			i++;
		}
		flushPlain(plain, palette, out);
		return inBlockComment;
	}

	private static boolean highlightMarkupLine(String line, Palette palette, List<Token> out, boolean inComment) {
		int i = 0;
		int length = line.length();
		StringBuilder plain = new StringBuilder();
		while (i < length) {
			if (inComment) {
				int end = line.indexOf("-->", i);
				int stop = end < 0 ? length : end + 3;
				flushPlain(plain, palette, out);
				out.add(new Token(line.substring(i, stop), palette.comment));
				inComment = end < 0;
				i = stop;
				continue;
			}
			if (line.startsWith("<!--", i)) {
				inComment = true;
				continue;
			}
			char c = line.charAt(i);
			if (c == '<') {
				flushPlain(plain, palette, out);
				int end = i + 1;
				if (end < length && (line.charAt(end) == '/' || line.charAt(end) == '!' || line.charAt(end) == '?')) {
					end++;
				}
				while (end < length && (Character.isLetterOrDigit(line.charAt(end)) || line.charAt(end) == '-'
						|| line.charAt(end) == ':')) {
					end++;
				}
				out.add(new Token(line.substring(i, end), palette.tag));
				i = end;
				while (i < length && line.charAt(i) != '>') {
					char ch = line.charAt(i);
					if (ch == '"' || ch == '\'') {
						int close = line.indexOf(ch, i + 1);
						int stop = close < 0 ? length : close + 1;
						out.add(new Token(line.substring(i, stop), palette.string));
						i = stop;
					} else if (Character.isLetter(ch)) {
						int stop = i + 1;
						while (stop < length && (Character.isLetterOrDigit(line.charAt(stop)) || line.charAt(stop) == '-'
								|| line.charAt(stop) == ':')) {
							stop++;
						}
						out.add(new Token(line.substring(i, stop), palette.attribute));
						i = stop;
					} else {
						out.add(new Token(String.valueOf(ch), palette.punctuation));
						i++;
					}
				}
				if (i < length) {
					out.add(new Token(">", palette.tag));
					i++;
				}
				continue;
			}
			plain.append(c);
			i++;
		}
		flushPlain(plain, palette, out);
		return inComment;
	}

	private static boolean isAllUpper(String word) {
		for (int i = 0; i < word.length(); i++) {
			if (Character.isLowerCase(word.charAt(i))) {
				return false;
			}
		}
		return true;
	}

	private static void flushPlain(StringBuilder plain, Palette palette, List<Token> out) {
		if (plain.length() > 0) {
			out.add(new Token(plain.toString(), palette.text));
			plain.setLength(0);
		}
	}
}
