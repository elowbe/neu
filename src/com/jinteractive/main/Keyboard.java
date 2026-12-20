package com.jinteractive.main;

import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.util.ArrayList;

public class Keyboard implements KeyListener {
	private static ArrayList<Character> keyBuffer = new ArrayList<Character>();

	public static char getMostRecentKey() {
		return keyBuffer.size() > 0 ? keyBuffer.get(keyBuffer.size() - 1) : null;
	}

	public void keyTyped(KeyEvent e) {
		@SuppressWarnings("unused")
		char c = e.getKeyChar();
		
	}

	public void keyPressed(KeyEvent e) {
		int key = e.getKeyCode();
		switch(key) {
		case KeyEvent.VK_SHIFT:
			break;
		
		}
	}

	public void keyReleased(KeyEvent e) {
		int key = e.getKeyCode();
		switch(key) {
		case KeyEvent.VK_SHIFT:
			break;
		case KeyEvent.VK_ESCAPE:
			break;
		}
	}

}
