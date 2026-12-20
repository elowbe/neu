package com.jinteractive.gui;

public class SpriteObj {
	private int x, y, width, height;
	private String spriteSheetPath;
	
	public SpriteObj(String spriteSheetPath, int x, int y, int width, int height) {
		this.spriteSheetPath = spriteSheetPath;
		this.x = x; 
		this.y = y;
		this.width = width;
		this.height = height;
		
	}
	public int getX() {
		return x;
	}
	public int getY() {
		return y;
	}
	public int getWidth() {
		return width;
	}
	public int getHeight() {
		return height;
	}
	public String getSpriteSheetPath() {
		return spriteSheetPath;
	}

	
	@Override
	public boolean equals(Object obj) {
		if (obj instanceof SpriteObj == false)
			return false;
		SpriteObj other = (SpriteObj) obj;
		return other.getX() == x && other.getY() == y && other.getWidth() == width && other.getHeight() == height && other.getSpriteSheetPath().equals(spriteSheetPath);
	}
	@Override
	public String toString() {
		return (x +","+y+","+width+","+height+","+spriteSheetPath);
	}
	@Override
	public int hashCode() {
		return toString().hashCode();
	}
	
}