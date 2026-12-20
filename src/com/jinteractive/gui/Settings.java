package com.jinteractive.gui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontFormatException;
import java.awt.GraphicsEnvironment;
import java.io.File;
import java.io.IOException;
import java.util.HashMap;

import com.jinteractive.main.Camera;
import com.jinteractive.main.ResourceLoader;
import com.jinteractive.main.Window;

public class Settings {
	public static boolean CHEERPJ_ENABLED = false;
	public static float cellWidth = 4;
	public static float cellHeight = 8;
	public static float lineSpacing = 1, letterSpacing = 0.5f;
	public static boolean OPENGL_ENABLED = false;
	public static int fontWeight = Font.PLAIN;
	private static String OS = System.getProperty("os.name").toLowerCase();
	public static int baseSize = 8;
	private static float guiScale = 3; // 1x - 4x
	// settings
	public static boolean display_fps = false;
	public static boolean display_grid = false;
	public static float targetFPS = 60;
	public static String fontPath = "/clacon.ttf";
	public static String fontName = "Classic Console";
	public static float grid_thickness = 3;
	public static int grid_cell_size = Camera.GRIDSIZE, default_grid_cell_size = Camera.GRIDSIZE;
	public static Window window;
	public static Color background = new Color(0, 0, 0);
	public static String defaultDirectory = "";
	public static BasicStroke resetStroke = new BasicStroke(1);
	private static Font font;
	public static HashMap<String, Object> config = new HashMap<String, Object>();
	public static boolean trackpadMode;
	public static void init() {
		//setFont(fontPath, fontName);
	}
	
	public static void setFont(String fontName) {
		Settings.fontName = fontName;
		font = new Font(fontName, fontWeight, (int) (baseSize*Math.ceil(guiScale) - 1));
	}
	public static void setFontToFreeMono() {
		Settings.fontName = "FreeMono";
		fontPath = "/freemono.ttf";
		Settings.baseSize = 12;
		Settings.guiScale =2;
		Settings.cellHeight = 8;
		Settings.fontWeight = Font.BOLD;
		Settings.cellWidth = 8;
		Settings.letterSpacing = 0f;
		Settings.lineSpacing = 1.5f;
		setFont(fontPath, fontName);
	}
	public static void setFontToExo() {
		Settings.fontName = "Exo Regular";
		fontPath = "exo.ttf";
		Settings.baseSize = 12;
		Settings.guiScale =2;
		Settings.cellHeight = 8;
		Settings.fontWeight = Font.BOLD;
		Settings.cellWidth = 8;
		Settings.letterSpacing = 0f;
		Settings.lineSpacing = 1.5f;
		setFont(fontPath, fontName);
	}
	public static void setFontToSpaceMono() {
		Settings.fontName = "Space Mono Regular";
		fontPath = "/spacemono.ttf";
		Settings.baseSize = 12;
		Settings.guiScale =2;
		Settings.cellHeight = 8;
		Settings.fontWeight = Font.PLAIN;
		Settings.cellWidth = 8;
		Settings.letterSpacing = 0f;
		Settings.lineSpacing = 1.5f;
		setFont(fontPath, fontName);
	}
	public static void setFontToSawarabi() {
		Settings.fontName = "Sawarabi Gothic";
		fontPath = "SawarabiGothic-Regular.ttf";
		Settings.baseSize = 12;
		Settings.guiScale =2;
		Settings.cellHeight = 8;
		Settings.fontWeight = Font.BOLD;
		Settings.cellWidth = 8;
		Settings.letterSpacing = .5f;
		Settings.lineSpacing = 1.5f;
		setFont(fontPath, fontName);
	}
	public static void setFontToCourierNew() {
		Settings.fontName = "Courier New";
		fontPath = "/courier_new.ttf";
		Settings.baseSize = 12;
		Settings.guiScale =2;
		Settings.cellHeight = 8;
		Settings.fontWeight = Font.BOLD;
		Settings.cellWidth = 8;
		Settings.letterSpacing = 0f;
		Settings.lineSpacing = 1.5f;
		setFont(fontPath, fontName);
	}
	
	public static void setFontToGeist() {
		Settings.fontName = "Geist Mono Medium";
		fontPath = "/GeistMono-Medium.ttf";
		Settings.baseSize = 12;
		Settings.guiScale =2;
		Settings.cellHeight = 12;
		Settings.fontWeight = Font.PLAIN;
		Settings.cellWidth = 8;
		Settings.letterSpacing = 0f;
		Settings.lineSpacing = 1.5f;
		setFont(fontPath, fontName);
	}
	
	public static void setFontToClacon() {
		fontPath = "clacon.ttf";
		fontName = "Classic Console";
		cellWidth = 6;
		cellHeight =12;
		lineSpacing = 0;
		Settings.fontWeight = Font.PLAIN;
		letterSpacing = 00f;
		guiScale = 2;
		baseSize = 16;
		setFont(fontPath, fontName);
	}
	
	
	public static void resetToDefaults() {
		display_fps = false;
		background = new Color(0, 0, 0);
		display_grid = false;
		targetFPS = 60;
		fontPath = "clacon.ttf";
		grid_thickness = 3;
		grid_cell_size = default_grid_cell_size;
		window.showOnScreen(0);
		window.setFullscreen(true);
	}

	public static float getLineSpacing() {
		return lineSpacing * getGuiScale() * 2;
	}

	public static float getLetterSpacing() {
		return letterSpacing * getGuiScale();
	}
	public static Font getFont() {
		return font;
	}

	public static void setFont(String path, String fontName) {
		try {
			Font font = ResourceLoader.loadInternalFont(path);
			GraphicsEnvironment ge = GraphicsEnvironment.getLocalGraphicsEnvironment();
			ge.registerFont(font);
		} catch (Exception  e) {
			e.printStackTrace();
		}
		
		setFont(fontName);
	}

	public static boolean isWindows() {
		return (OS.indexOf("win") >= 0);
	}

	public static boolean isMac() {
		return (OS.indexOf("mac") >= 0);
	}

	public static boolean isUnix() {
		return (OS.indexOf("nix") >= 0 || OS.indexOf("nux") >= 0 || OS.indexOf("aix") > 0);
	}

	public static boolean isSolaris() {
		return (OS.indexOf("sunos") >= 0);
	}

	public static float getGuiScale() {
		return guiScale;
	}
	public static void setGuiScale(float scale) {
		guiScale = scale;
		setFont(fontPath, fontName);
	}
}
