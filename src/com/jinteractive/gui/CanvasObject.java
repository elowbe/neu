package com.jinteractive.gui;

import java.awt.Graphics2D;
import java.awt.event.KeyEvent;

import com.jinteractive.main.ButtonType;

public interface CanvasObject extends Canvas{
	public void tick(Float delta);
	public void draw(Graphics2D g2d);
	public void destroy();
	public void mouseDown(ButtonType button);
	public void mouseUp(ButtonType button);
	public void scroll(int amount);
	public void keyDown(KeyEvent e);
	public void keyUp(KeyEvent e);	
}
