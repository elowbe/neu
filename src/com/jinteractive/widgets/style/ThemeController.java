package com.jinteractive.widgets.style;

import java.util.HashMap;

public class ThemeController {
	private static HashMap<String, Theme> themes = new HashMap<String, Theme>();

	public static Theme getTheme(String key) {
		return themes.get(key);
	}
	
	public static void addTheme(String key, Theme theme) {
		if(!themes.containsKey(key)) {
			themes.put(key, theme);
		}
	}

	public static void clear() {
		themes.clear();
	}
}
