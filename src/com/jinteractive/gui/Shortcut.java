package com.jinteractive.gui;

import java.awt.Color;

public abstract class Shortcut {
	Color color;
	private String title;

	public Shortcut(String title, Color color) {
		this.color = color;
		this.setTitle(title);
	}

	public abstract void act();

	public boolean equals(Object obj) {
		if (obj instanceof Shortcut == false)
			return false;
		Shortcut compare = (Shortcut) obj;
		return compare.getTitle().equals(getTitle()) && compare.color.equals(color);
	}

	@Override
	public String toString() {
		return getTitle();
	}

	public String getTitle() {
		return title;
	}

	public void setTitle(String title) {
		this.title = title;
	}
}