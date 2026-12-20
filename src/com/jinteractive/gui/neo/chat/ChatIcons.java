package com.jinteractive.gui.neo.chat;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;

/** Stroke icons drawn on a 16x16 grid and scaled to the requested size. */
public final class ChatIcons {
	public static final int SEND = 0;
	public static final int STOP = 1;
	public static final int PLUS = 2;
	public static final int CLOSE = 3;
	public static final int COPY = 4;
	public static final int CHECK = 5;
	public static final int RETRY = 6;
	public static final int EDIT = 7;
	public static final int TRASH = 8;
	public static final int CHEVRON_DOWN = 9;
	public static final int CHEVRON_RIGHT = 10;
	public static final int CHEVRON_LEFT = 11;
	public static final int ARROW_DOWN = 12;
	public static final int PAPERCLIP = 13;
	public static final int FILE = 14;
	public static final int FOLDER = 15;
	public static final int PLAY = 16;
	public static final int MORE = 17;
	public static final int EXTERNAL = 18;
	public static final int IMAGE = 19;
	public static final int SPARK = 20;
	public static final int TOOL = 21;
	public static final int THINK = 22;
	public static final int AUDIO = 23;
	public static final int VIDEO = 24;
	public static final int UPLOAD = 25;
	public static final int CHAT = 26;
	public static final int PAUSE = 27;

	private ChatIcons() {
	}

	public static void draw(Graphics2D g, int icon, float x, float y, float size, Color color) {
		Graphics2D g2 = (Graphics2D) g.create();
		try {
			g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
			g2.translate(x, y);
			float scale = size / 16f;
			g2.scale(scale, scale);
			g2.setColor(color);
			g2.setStroke(new BasicStroke(Math.max(1.35f, 1.6f / Math.max(0.75f, scale)), BasicStroke.CAP_ROUND,
					BasicStroke.JOIN_ROUND));
			paint(g2, icon);
		} finally {
			g2.dispose();
		}
	}

	private static void paint(Graphics2D g, int icon) {
		Path2D.Float p = new Path2D.Float();
		switch (icon) {
		case SEND:
			p.moveTo(8, 13);
			p.lineTo(8, 3.2f);
			p.moveTo(3.8f, 7.2f);
			p.lineTo(8, 3);
			p.lineTo(12.2f, 7.2f);
			g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
			g.draw(p);
			break;
		case STOP:
			g.fill(new RoundRectangle2D.Float(4, 4, 8, 8, 2.5f, 2.5f));
			break;
		case PLUS:
			p.moveTo(8, 3);
			p.lineTo(8, 13);
			p.moveTo(3, 8);
			p.lineTo(13, 8);
			g.draw(p);
			break;
		case CLOSE:
			p.moveTo(4, 4);
			p.lineTo(12, 12);
			p.moveTo(12, 4);
			p.lineTo(4, 12);
			g.draw(p);
			break;
		case COPY:
			g.draw(new RoundRectangle2D.Float(5.5f, 5.5f, 8, 8, 2.5f, 2.5f));
			p.moveTo(10.5f, 3.2f);
			p.quadTo(10.3f, 2.5f, 9.5f, 2.5f);
			p.lineTo(4, 2.5f);
			p.quadTo(2.5f, 2.5f, 2.5f, 4);
			p.lineTo(2.5f, 9.5f);
			p.quadTo(2.5f, 10.4f, 3.2f, 10.5f);
			g.draw(p);
			break;
		case CHECK:
			p.moveTo(3.2f, 8.4f);
			p.lineTo(6.4f, 11.4f);
			p.lineTo(12.8f, 4.6f);
			g.draw(p);
			break;
		case RETRY:
			g.draw(new java.awt.geom.Arc2D.Float(3, 3, 10, 10, 90, -290, java.awt.geom.Arc2D.OPEN));
			p.moveTo(8, 1.2f);
			p.lineTo(10.2f, 3);
			p.lineTo(8, 4.8f);
			g.draw(p);
			break;
		case EDIT:
			p.moveTo(3, 13);
			p.lineTo(3.6f, 10.2f);
			p.lineTo(10.8f, 3);
			p.lineTo(13, 5.2f);
			p.lineTo(5.8f, 12.4f);
			p.closePath();
			p.moveTo(9.2f, 4.6f);
			p.lineTo(11.4f, 6.8f);
			g.draw(p);
			break;
		case TRASH:
			p.moveTo(2.8f, 4.5f);
			p.lineTo(13.2f, 4.5f);
			p.moveTo(6.3f, 4.5f);
			p.lineTo(6.3f, 2.8f);
			p.lineTo(9.7f, 2.8f);
			p.lineTo(9.7f, 4.5f);
			p.moveTo(4.2f, 4.5f);
			p.lineTo(4.9f, 13.2f);
			p.lineTo(11.1f, 13.2f);
			p.lineTo(11.8f, 4.5f);
			g.draw(p);
			break;
		case CHEVRON_DOWN:
			p.moveTo(4, 6);
			p.lineTo(8, 10);
			p.lineTo(12, 6);
			g.draw(p);
			break;
		case CHEVRON_RIGHT:
			p.moveTo(6, 4);
			p.lineTo(10, 8);
			p.lineTo(6, 12);
			g.draw(p);
			break;
		case CHEVRON_LEFT:
			p.moveTo(10, 4);
			p.lineTo(6, 8);
			p.lineTo(10, 12);
			g.draw(p);
			break;
		case ARROW_DOWN:
			p.moveTo(8, 3);
			p.lineTo(8, 12.8f);
			p.moveTo(3.8f, 8.8f);
			p.lineTo(8, 13);
			p.lineTo(12.2f, 8.8f);
			g.draw(p);
			break;
		case PAPERCLIP:
			p.moveTo(11.5f, 7.5f);
			p.lineTo(7.2f, 11.8f);
			p.curveTo(6, 13, 4, 13, 3.2f, 12);
			p.curveTo(2.4f, 11.2f, 2.4f, 9.6f, 3.6f, 8.4f);
			p.lineTo(8.8f, 3.2f);
			p.curveTo(9.6f, 2.4f, 10.9f, 2.4f, 11.7f, 3.2f);
			p.curveTo(12.5f, 4, 12.5f, 5.2f, 11.7f, 6);
			p.lineTo(6.8f, 10.9f);
			p.curveTo(6.4f, 11.3f, 5.6f, 11.3f, 5.2f, 10.9f);
			p.curveTo(4.8f, 10.5f, 4.8f, 9.8f, 5.2f, 9.4f);
			p.lineTo(9.4f, 5.2f);
			g.draw(p);
			break;
		case FILE:
			p.moveTo(9.2f, 1.8f);
			p.lineTo(4.2f, 1.8f);
			p.quadTo(3, 1.8f, 3, 3);
			p.lineTo(3, 13);
			p.quadTo(3, 14.2f, 4.2f, 14.2f);
			p.lineTo(11.8f, 14.2f);
			p.quadTo(13, 14.2f, 13, 13);
			p.lineTo(13, 5.6f);
			p.closePath();
			p.moveTo(9.2f, 1.8f);
			p.lineTo(9.2f, 5.6f);
			p.lineTo(13, 5.6f);
			g.draw(p);
			break;
		case FOLDER:
			p.moveTo(2, 4);
			p.quadTo(2, 3, 3, 3);
			p.lineTo(6.2f, 3);
			p.lineTo(7.6f, 4.6f);
			p.lineTo(13, 4.6f);
			p.quadTo(14, 4.6f, 14, 5.6f);
			p.lineTo(14, 12);
			p.quadTo(14, 13, 13, 13);
			p.lineTo(3, 13);
			p.quadTo(2, 13, 2, 12);
			p.closePath();
			g.draw(p);
			break;
		case PLAY:
			p.moveTo(5, 3.2f);
			p.lineTo(12.6f, 8);
			p.lineTo(5, 12.8f);
			p.closePath();
			g.fill(p);
			break;
		case PAUSE:
			g.fill(new RoundRectangle2D.Float(4, 3, 2.8f, 10, 1.2f, 1.2f));
			g.fill(new RoundRectangle2D.Float(9.2f, 3, 2.8f, 10, 1.2f, 1.2f));
			break;
		case MORE:
			g.fill(new Ellipse2D.Float(2.4f, 6.8f, 2.4f, 2.4f));
			g.fill(new Ellipse2D.Float(6.8f, 6.8f, 2.4f, 2.4f));
			g.fill(new Ellipse2D.Float(11.2f, 6.8f, 2.4f, 2.4f));
			break;
		case EXTERNAL:
			p.moveTo(9, 2.6f);
			p.lineTo(13.4f, 2.6f);
			p.lineTo(13.4f, 7);
			p.moveTo(13.2f, 2.8f);
			p.lineTo(7.4f, 8.6f);
			p.moveTo(11.6f, 9.6f);
			p.lineTo(11.6f, 12.2f);
			p.quadTo(11.6f, 13.4f, 10.4f, 13.4f);
			p.lineTo(3.8f, 13.4f);
			p.quadTo(2.6f, 13.4f, 2.6f, 12.2f);
			p.lineTo(2.6f, 5.6f);
			p.quadTo(2.6f, 4.4f, 3.8f, 4.4f);
			p.lineTo(6.4f, 4.4f);
			g.draw(p);
			break;
		case IMAGE:
			g.draw(new RoundRectangle2D.Float(2, 2.5f, 12, 11, 3, 3));
			g.fill(new Ellipse2D.Float(4.6f, 5, 2.4f, 2.4f));
			p.moveTo(2.6f, 12);
			p.lineTo(6.4f, 8.6f);
			p.lineTo(9, 10.8f);
			p.lineTo(10.8f, 9.2f);
			p.lineTo(13.4f, 11.6f);
			g.draw(p);
			break;
		case SPARK:
			p.moveTo(8, 1);
			p.curveTo(8.6f, 5.4f, 10.6f, 7.4f, 15, 8);
			p.curveTo(10.6f, 8.6f, 8.6f, 10.6f, 8, 15);
			p.curveTo(7.4f, 10.6f, 5.4f, 8.6f, 1, 8);
			p.curveTo(5.4f, 7.4f, 7.4f, 5.4f, 8, 1);
			p.closePath();
			g.fill(p);
			break;
		case TOOL:
			p.moveTo(10.4f, 2.4f);
			p.curveTo(8.6f, 2, 6.8f, 3.6f, 7.4f, 5.8f);
			p.lineTo(2.6f, 10.6f);
			p.curveTo(1.9f, 11.3f, 1.9f, 12.6f, 2.6f, 13.3f);
			p.curveTo(3.3f, 14, 4.6f, 14, 5.3f, 13.3f);
			p.lineTo(10.1f, 8.5f);
			p.curveTo(12.3f, 9.1f, 13.9f, 7.3f, 13.5f, 5.5f);
			p.lineTo(11.6f, 7.4f);
			p.lineTo(9.6f, 6.4f);
			p.lineTo(8.6f, 4.4f);
			p.closePath();
			g.draw(p);
			break;
		case THINK:
			p.moveTo(6, 12.2f);
			p.lineTo(10, 12.2f);
			p.moveTo(6.6f, 14.2f);
			p.lineTo(9.4f, 14.2f);
			p.moveTo(6, 10.4f);
			p.curveTo(6, 9, 3.4f, 8, 3.4f, 5.6f);
			p.curveTo(3.4f, 3.1f, 5.5f, 1.4f, 8, 1.4f);
			p.curveTo(10.5f, 1.4f, 12.6f, 3.1f, 12.6f, 5.6f);
			p.curveTo(12.6f, 8, 10, 9, 10, 10.4f);
			p.closePath();
			g.draw(p);
			break;
		case AUDIO:
			p.moveTo(2.5f, 6.2f);
			p.lineTo(5, 6.2f);
			p.lineTo(8.4f, 3);
			p.lineTo(8.4f, 13);
			p.lineTo(5, 9.8f);
			p.lineTo(2.5f, 9.8f);
			p.closePath();
			p.moveTo(10.8f, 5.4f);
			p.quadTo(12.2f, 8, 10.8f, 10.6f);
			p.moveTo(12.6f, 3.6f);
			p.quadTo(15, 8, 12.6f, 12.4f);
			g.draw(p);
			break;
		case VIDEO:
			g.draw(new RoundRectangle2D.Float(1.8f, 3.6f, 9, 8.8f, 3, 3));
			p.moveTo(10.8f, 7);
			p.lineTo(14.2f, 4.8f);
			p.lineTo(14.2f, 11.2f);
			p.lineTo(10.8f, 9);
			g.draw(p);
			break;
		case UPLOAD:
			p.moveTo(8, 10.5f);
			p.lineTo(8, 2.5f);
			p.moveTo(4.6f, 5.8f);
			p.lineTo(8, 2.4f);
			p.lineTo(11.4f, 5.8f);
			p.moveTo(2.6f, 10);
			p.lineTo(2.6f, 12.4f);
			p.quadTo(2.6f, 13.6f, 3.8f, 13.6f);
			p.lineTo(12.2f, 13.6f);
			p.quadTo(13.4f, 13.6f, 13.4f, 12.4f);
			p.lineTo(13.4f, 10);
			g.draw(p);
			break;
		case CHAT:
			p.moveTo(2.4f, 4.4f);
			p.quadTo(2.4f, 2.4f, 4.4f, 2.4f);
			p.lineTo(11.6f, 2.4f);
			p.quadTo(13.6f, 2.4f, 13.6f, 4.4f);
			p.lineTo(13.6f, 9.2f);
			p.quadTo(13.6f, 11.2f, 11.6f, 11.2f);
			p.lineTo(7, 11.2f);
			p.lineTo(4.2f, 13.6f);
			p.lineTo(4.2f, 11.2f);
			p.quadTo(2.4f, 11.2f, 2.4f, 9.2f);
			p.closePath();
			g.draw(p);
			break;
		default:
			break;
		}
	}

	/** Small rotating arc used for loading states. */
	public static void spinner(Graphics2D g, float cx, float cy, float radius, float time, Color color) {
		Graphics2D g2 = (Graphics2D) g.create();
		try {
			g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g2.setColor(color);
			g2.setStroke(new BasicStroke(Math.max(1.5f, radius / 4f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
			AffineTransform transform = AffineTransform.getRotateInstance(time * 6.0, cx, cy);
			g2.transform(transform);
			g2.draw(new java.awt.geom.Arc2D.Float(cx - radius, cy - radius, radius * 2, radius * 2, 0, 270,
					java.awt.geom.Arc2D.OPEN));
		} finally {
			g2.dispose();
		}
	}
}
