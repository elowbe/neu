package com.jinteractive.gui.neo;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.ValuableDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

/**
 * Simple point selector on an image. Supports positive/negative points.
 * Interactions:
 * - Left click to add point
 * - Drag to move nearest point
 * - Double click toggles polarity
 * - Right click removes nearest point
 * Value is a JSONObject: {"positive":[{"x":...,"y":...},...],"negative":[...]} with image-space coordinates.
 */
public class PointSelectorDisplay extends Display implements ValuableDisplay {
    private BufferedImage image;
    private int displayWidth;
    private int displayHeight;

    // image fit bookkeeping
    private int scaledWidth;
    private int scaledHeight;
    private int offsetX;
    private int offsetY;

    private static class P {
        double x, y; // in image coordinates
        boolean positive;
        P(double x, double y, boolean positive){ this.x=x; this.y=y; this.positive=positive; }
    }

    private final List<P> points = new ArrayList<>();
    private P dragged = null;
    private long lastClickTimeMs = 0L;
    private static final int DOUBLE_CLICK_MS = 300;

    public PointSelectorDisplay(GraphicsPanel panel, BufferedImage image, int width, int height) {
        super(panel, panel.getCamera(1), new Box());
        this.image = image;
        this.displayWidth = Math.max(1, width);
        this.displayHeight = Math.max(1, height);
        bounds.size.x = this.displayWidth;
        bounds.size.y = this.displayHeight;
        calculateImageLayout();
        clipBounds = true;
        movable = false;
        focusable = true;
    }

    public void setImage(BufferedImage img){
        this.image = img;
        calculateImageLayout();
    }

    private void calculateImageLayout(){
        if (image == null){
            scaledWidth = 0; scaledHeight = 0; offsetX = 0; offsetY = 0; return;
        }
        double sx = (double) displayWidth / image.getWidth();
        double sy = (double) displayHeight / image.getHeight();
        double s = Math.min(sx, sy);
        scaledWidth = (int)Math.round(image.getWidth() * s);
        scaledHeight = (int)Math.round(image.getHeight() * s);
        offsetX = (displayWidth - scaledWidth) / 2;
        offsetY = (displayHeight - scaledHeight) / 2;
    }

    // Coordinate helpers: world->local->image
    private Vector2D getLocalMouse(){
        return getCamera().getWorldMouse().sub(bounds.position);
    }

    private boolean mouseOnImage(Vector2D local){
        return local.x >= offsetX && local.y >= offsetY && local.x <= offsetX + scaledWidth && local.y <= offsetY + scaledHeight;
    }

    private Vector2D toImageCoords(Vector2D local){
        if (image == null) return new Vector2D(0,0);
        double u = (local.x - offsetX) / (double)scaledWidth;
        double v = (local.y - offsetY) / (double)scaledHeight;
        return new Vector2D(u * image.getWidth(), v * image.getHeight());
    }

    private Vector2D toLocalFromImage(double x, double y){
        double u = x / (double)(image == null ? 1 : image.getWidth());
        double v = y / (double)(image == null ? 1 : image.getHeight());
        return new Vector2D(offsetX + u * scaledWidth, offsetY + v * scaledHeight);
    }

    private P findNearest(Vector2D local, double maxPixels){
        if (points.isEmpty()) return null;
        P best = null; double bestD2 = maxPixels*maxPixels;
        for (P p : points){
            Vector2D lp = toLocalFromImage(p.x, p.y);
            double dx = lp.x - local.x; double dy = lp.y - local.y; double d2 = dx*dx + dy*dy;
            if (d2 <= bestD2){ bestD2 = d2; best = p; }
        }
        return best;
    }

    @Override
    public void draw(Graphics2D g2d) {
        Graphics2D g = (Graphics2D) g2d.create();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);

        // background
		g.setColor(NeoTheme.BACKGROUND);
		g.fillRect(0, 0, displayWidth, displayHeight);
		g.setColor(NeoTheme.BORDER);
		g.drawRoundRect(0, 0, displayWidth - 1, displayHeight - 1, 12, 12);

        if (image != null){
            g.drawImage(image, offsetX, offsetY, scaledWidth, scaledHeight, null);
        }

        // draw points
        g.setStroke(new BasicStroke(2f));
        for (int i=0;i<points.size();i++){
            P p = points.get(i);
            Vector2D lp = toLocalFromImage(p.x, p.y);
            int r = 8;
            g.setColor(p.positive ? new Color(0, 220, 0, 200) : new Color(220, 0, 0, 200));
            g.drawOval((int)lp.x - r, (int)lp.y - r, r*2, r*2);
            g.fillOval((int)lp.x - 3, (int)lp.y - 3, 6, 6);
        }
        g.dispose();
    }

    @Override
    public void think(Float delta) {
    }

    @Override
    public void onFocus() {
    }

    @Override
    public void onMouseDown(Vector2D mouse, ButtonType button) {
        Vector2D local = getLocalMouse();
        if (button == ButtonType.LEFT){
            long now = System.currentTimeMillis();
            boolean isDouble = (now - lastClickTimeMs) <= DOUBLE_CLICK_MS;
            lastClickTimeMs = now;

            if (mouseOnImage(local)){
                if (isDouble){
                    P near = findNearest(local, 12);
                    if (near != null){
                        near.positive = !near.positive;
                    }
                } else {
                    P near = findNearest(local, 10);
                    if (near != null){
                        dragged = near; // start drag existing point
                    } else {
                        Vector2D im = toImageCoords(local);
                        points.add(new P(im.x, im.y, true));
                    }
                }
            }
        } else if (button == ButtonType.RIGHT){
            P near = findNearest(local, 12);
            if (near != null){
                points.remove(near);
            }
        }
    }

    @Override
    public void onMouseUp(Vector2D mouse, ButtonType button) {
        if (button == ButtonType.LEFT){
            dragged = null;
        }
    }

    @Override
    public void onScroll(Vector2D mouse, int amount) {
    }

    @Override
    public void tick(float delta){
        super.tick(delta);
        if (dragged != null){
            Vector2D local = getLocalMouse();
            Vector2D im = toImageCoords(local);
            // clamp inside image
            double x = Math.max(0, Math.min(image != null ? image.getWidth() : 0, im.x));
            double y = Math.max(0, Math.min(image != null ? image.getHeight() : 0, im.y));
            dragged.x = x; dragged.y = y;
        }
    }

    @Override
    public Object getValue() {
        JSONObject obj = new JSONObject();
        JSONArray pos = new JSONArray();
        JSONArray neg = new JSONArray();
        for (P p : points){
            JSONObject jp = new JSONObject();
            jp.put("x", p.x);
            jp.put("y", p.y);
            if (p.positive) pos.put(jp); else neg.put(jp);
        }
        obj.put("positive", pos);
        obj.put("negative", neg);
        return obj;
    }

    @Override
    public void setValue(Object value) {
        try {
            points.clear();
            if (value instanceof JSONObject){
                JSONObject obj = (JSONObject)value;
                JSONArray pos = obj.optJSONArray("positive");
                JSONArray neg = obj.optJSONArray("negative");
                if (pos != null){
                    for (int i=0;i<pos.length();i++){
                        JSONObject jp = pos.getJSONObject(i);
                        points.add(new P(jp.optDouble("x",0), jp.optDouble("y",0), true));
                    }
                }
                if (neg != null){
                    for (int i=0;i<neg.length();i++){
                        JSONObject jp = neg.getJSONObject(i);
                        points.add(new P(jp.optDouble("x",0), jp.optDouble("y",0), false));
                    }
                }
            } else if(value instanceof BufferedImage) {
            	// set the image to it
            }
        } catch (Exception e){
        }
    }
}

