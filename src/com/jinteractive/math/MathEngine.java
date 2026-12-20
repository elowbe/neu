package com.jinteractive.math;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.concurrent.TimeUnit;

/** Token and number helpers used by the text editor. */
public class MathEngine {
	public static final String[] legalVarNameStarters = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ_"
			.split("");
	public static final String numberSet = "0123456789";
	private static final String keysymbols[] = ": % # $ . @ { } = ; [ ] ( ) , + ^ ! * & |: :| | //  \n  \" \' \\ / */ /* < > "
			.split(" ");

	public static boolean isNumeric(final String str) {

		// null or empty
		if (str == null || str.length() == 0) {
			return false;
		}

		for (char c : str.toCharArray()) {
			if (!Character.isDigit(c)) {
				return false;
			}
		}

		return true;

	}

	/** Accept Java integer literals and binary literals, returning zero for malformed input. */
	public static int decode(String text) {
		if (text == null) {
			return 0;
		}
		try {
			if (text.startsWith("0b") || text.startsWith("0B")) {
				return Integer.parseInt(text, 2, text.length(), 2);
			}
			return Integer.decode(text);
		} catch (NumberFormatException invalid) {
			return 0;
		}
	}

	public String removeSpaces(String expression) {
		boolean inString = false;
		String result = "";
		for (char c : expression.toCharArray()) {
			if (Character.isWhitespace(c) && !inString) {
				continue;
			}
			if (c == '"') {// "
				inString = !inString;
			}
			result += c;

		}
		return result;
	}

	public int getParameterEnd(String script, int index) {
		// get tokens until token is equals to terminate
		int openings = 0;// this value counts the number of openings we encounter in order to find the
							// last close
		int end = 0;
		for (int i = index; i < script.length(); i++) {
			String next = script.charAt(i) + "";

			end = i;
			if (next.equals("(")) {
				openings++;
			} else if (next.equals(")")) {
				openings--;

			} else if (next.equals(",") && i > 0) {
				if (openings == 0) {

					break;
				}
			}

		}
		return end;
	}

	public static int arrayIndexOf(String[] array, String term) {
		// utility method to see if term is contained in string array
		for (int i = 0; i < array.length; i++) {
			String temp = array[i];
			if (temp.equals(term)) {
				return i;
			}
		}
		return -1;
	}

	public static boolean arrayContains(String[] array, String term) {
		return arrayIndexOf(array, term) != -1;
	}

	public String loadFile(String path) {
		String contents = "";
		try {
			contents = new String(Files.readAllBytes(Paths.get(path)));

		} catch (IOException e) {
			// TODO Auto-generated catch block
			e.printStackTrace();
		}
		return contents;
	}

	public static void milli(int millis) {
		try {
			TimeUnit.MILLISECONDS.sleep(millis);
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
		}
	}

	public static int ordinalIndexOf(String str, String substr, int n) {
		int pos = str.indexOf(substr);
		while (--n > 0 && pos != -1)
			pos = str.indexOf(substr, pos + 1);
		return pos;
	}

	public String getUntilTerminate(String script, int index, String terminate) {
		return getUntilTerminate(script, index, new String[] { terminate });
	}

	public String getUntilTerminate(String script, int index, String[] terminate) {
		// get tokens until token is equals to terminate
		String expression = "";
		String next = getNextToken(script, index);

		while (index < script.length()) {
			expression += next;
			index += next.length();
			if (!MathEngine.arrayContains(terminate, next.trim())) {
				next = getNextToken(script, index);
			} else {
				break;
			}
		}

		return expression;
	}

	public String getBlock(String script, int index, String open, String close) {
		// get tokens until token is equals to terminate

		String expression = "";
		String next = getNextToken(script, index);
		int openings = 0;// this value counts the number of openings we encounter in order to find the
							// last close
		while (index < script.length()) {
			expression += next;
			index += next.length();
			if (next.equals(open)) {
				openings++;

			} else if (next.equals(close)) {
				openings--;
				if (openings == 0) {
					break;
				}
			}
			next = getNextToken(script, index);
		}

		return expression;
	}

	public String getNextToken(String script, int index) {
		String part = script.substring(index);
		String token = "";
		for (int i = 0; i < part.length(); i++) {
			char nextChar = part.charAt(i);
			if (MathEngine.arrayContains(keysymbols, nextChar + "")) {

				if (token.length() == 0) {
					token += nextChar;
					if (!(nextChar == '\\' || nextChar == '/' || nextChar == '*'))
						break;
				} else if (nextChar == '\\' && token.endsWith("\\")) {
					// double back slashes
					token += nextChar;

					break;
				} else if (nextChar == '/' && token.endsWith("/")) {
					// double forward slashes
					token += nextChar;

					break;
				} else if (nextChar == '*' && token.endsWith("/")) {
					// block comment end
					token += nextChar;

					break;
				} else if (nextChar == '/' && token.endsWith("*")) {
					// block comment start
					token += nextChar;

					break;
				} else {
					break;
				}
			} else if (Character.isWhitespace(nextChar)) {
				token += nextChar;
				break;

			} else {
				token += nextChar;
			}

		}
		return token;

	}
}
