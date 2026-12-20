package com.jinteractive.gui;

import java.util.ArrayList;

public interface ContainerDisplay{
    // Child management
    ArrayList<Display> getChildren();
    ContainerDisplay add(Display newChild);
    void clearChildren();
    void resize();
    
    // Layout calculations
    boolean somethingVisible();
    
    // Static factory method
    static ContainerDisplay wrap(Display target) {
        return null; // Implementing classes will override this
    }
}