package com.jinteractive.gui;

import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.geom.Rectangle2D;
import java.io.Serializable;
import com.jinteractive.math.Vector2D;

public class Box implements Serializable {
    public Vector2D position;
    public Vector2D size;
    private Vector2D center = new Vector2D();
    
    private static final long serialVersionUID = 1L;
    
    public Box() {
        this(new Vector2D(), new Vector2D());
    }
    
    public Box(Vector2D position, Vector2D size) {
        this.position = position;
        this.size = size;
    }
    
    public Box(float x, float y, float width, float height) {
        this(new Vector2D(x,y), new Vector2D(width, height));
    }
    
    public void debugDraw(Graphics2D g2d) {
        g2d.drawRect((int) (position.getX()), (int) (position.getY()), (int) (size.getX()), (int) (size.getY()));
    }
    
    public boolean contains(Point.Float point) {
        boolean contains = true;
        contains = contains && point.getX() >= position.getX() && point.getX() < position.getX() + size.getX();
        contains = contains && point.getY() >= position.getY() && point.getY() < position.getY() + size.getY();
        return contains;
    }
    
    // Added method to check if the box contains a Vector2D point
    public boolean contains(Vector2D point) {
        return point.x >= position.x && point.x < position.x + size.x &&
               point.y >= position.y && point.y < position.y + size.y;
    }
    
    // Added method to check if the box contains coordinates
    public boolean contains(float x, float y) {
        return x >= position.x && x < position.x + size.x &&
               y >= position.y && y < position.y + size.y;
    }
    
    public Rectangle2D.Double getRectangle() {
        return new Rectangle2D.Double(position.getX(), position.getY(), size.getX(), size.getY());
    }

    /**
     * Writes this box into {@code out} and returns it, or allocates a new rectangle
     * when {@code out} is null. Lets callers that refresh a rectangle every frame
     * reuse one instead of allocating.
     */
    public Rectangle2D.Double getRectangle(Rectangle2D.Double out) {
        if (out == null) {
            return getRectangle();
        }
        out.setRect(position.getX(), position.getY(), size.getX(), size.getY());
        return out;
    }
    
    public float area() {
        return size.x * size.y;
    }
    
    public Box max(Box compare) {
        return compare.area() > area() ? compare : this;
    }
    
    public Box min(Box compare) {
        return compare.area() < area() ? compare : this;
    }
    
    public boolean equals(Box compare) {
        return compare.area() == area();
    }
    
    // Improved equals method that checks position and size
    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (obj == null || getClass() != obj.getClass()) return false;
        
        Box other = (Box) obj;
        return position.equals(other.position) && size.equals(other.size);
    }
    
    // Added hashCode method to match equals
    @Override
    public int hashCode() {
        int result = 17;
        result = 31 * result + position.hashCode();
        result = 31 * result + size.hashCode();
        return result;
    }
    
    public Vector2D getCenter() {
        return center.set(position.x + size.x / 2, position.y + size.y / 2);
    }
    
    public int getX() {
        return (int)(position.x);
    }
    
    public int getY() {
        return (int)(position.y);
    }
    
    public int getWidth() {
        return (int)(size.x);
    }
    
    public int getHeight() {
        return (int)(size.y);
    }
    
    public Box clone() {
        return new Box(position.x, position.y, size.x, size.y);
    }
    
    // Added method to check intersection with another box
    public boolean intersects(Box other) {
        return position.x < other.position.x + other.size.x &&
               position.x + size.x > other.position.x &&
               position.y < other.position.y + other.size.y &&
               position.y + size.y > other.position.y;
    }
    
    // Added method to get intersection with another box
    public Box getIntersection(Box other) {
        float x1 = Math.max(this.position.x, other.position.x);
        float y1 = Math.max(this.position.y, other.position.y);
        float x2 = Math.min(this.position.x + this.size.x, other.position.x + other.size.x);
        float y2 = Math.min(this.position.y + this.size.y, other.position.y + other.size.y);
        
        if (x2 >= x1 && y2 >= y1) {
            return new Box(x1, y1, x2 - x1, y2 - y1);
        } else {
            return new Box(0, 0, 0, 0); // No intersection
        }
    }
    
    // Added method to expand the box by a margin
    public Box expand(float margin) {
        position.x -= margin;
        position.y -= margin;
        size.x += margin * 2;
        size.y += margin * 2;
        return this;
    }
    
    // Added method to set the box position and size
    public void set(float x, float y, float width, float height) {
        position.set(x, y);
        size.set(width, height);
    }
    
    // Added method to set the box from another box
    public void set(Box other) {
        position.set(other.position);
        size.set(other.size);
    }
    
    // Added method to check if box is empty (zero size)
    public boolean isEmpty() {
        return size.x <= 0 || size.y <= 0;
    }
    
    // Added toString method for debugging
    @Override
    public String toString() {
        return "Box[pos=(" + position.x + "," + position.y + 
               "), size=(" + size.x + "," + size.y + ")]";
    }
}