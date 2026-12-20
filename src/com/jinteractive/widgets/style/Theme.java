package com.jinteractive.widgets.style;

import java.awt.Color;
import java.util.HashMap;

public abstract class Theme {
	public HashMap<String, Object> properties = new HashMap<String, Object>();
	public abstract void set();
	public Theme() {
		properties.put("fill", Color.white);
		properties.put("alt_fill", Color.black);

		properties.put("border", Color.black);
		properties.put("alt_border", Color.black);

		properties.put("color", Color.black);
		properties.put("alt_color", Color.white);

		properties.put("shadow", new Color(0, 0, 0, 255));
		properties.put("alt_shadow", new Color(0, 0, 0, 255));

		properties.put("border_width", 1);
		set();
	}
}
