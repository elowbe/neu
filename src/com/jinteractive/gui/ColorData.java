package com.jinteractive.gui;

public class ColorData {
	private int color;
	private int index;

	public ColorData(int color, int index) {
		this.color = color;
		this.index = index;
	}

	public int getColor() {
		return color;
	}

	public int getIndex() {
		return index;
	}

	@Override
	public String toString() {
		return "ColorData{color=" + color + ", index=" + index + '}';
	}
}