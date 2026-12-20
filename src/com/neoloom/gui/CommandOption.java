package com.neoloom.gui;

import java.awt.Color;
import java.awt.image.BufferedImage;

/**
 * Enhanced CommandOption with support for different action types, categories, icons, 
 * descriptions, and better visual design for a macOS Spotlight-like experience.
 */
public abstract class CommandOption {
    
    // Action categories
    public enum ActionCategory {
        NODES("Nodes", new Color(0x4FC3F7), "⚡"),
        MODULES("Modules", new Color(0x66BB6A), "📦"),
        MACROS("Macros", new Color(0xFFA726), "🔧"),
        AI_ACTIONS("AI Actions", new Color(0xAB47BC), "🤖"),
        SYSTEM("System", new Color(0xFF7043), "⚙️"),
        FILES("Files", new Color(0x42A5F5), "📄"),
        RECENT("Recent", new Color(0x78909C), "🕒"),
        TOOLS("Tools", new Color(0x26A69A), "🛠️");
        
        public final String displayName;
        public final Color color;
        public final String emoji;
        
        ActionCategory(String displayName, Color color, String emoji) {
            this.displayName = displayName;
            this.color = color;
            this.emoji = emoji;
        }
    }
    
    // Action priority for sorting
    public enum ActionPriority {
        VERY_HIGH(4),
        HIGH(3),
        NORMAL(2),
        LOW(1),
        VERY_LOW(0);
        
        public final int value;
        
        ActionPriority(int value) {
            this.value = value;
        }
    }
    
    private String title;
    private String description;
    private String keywords; // Additional search keywords
    private ActionCategory category;
    private ActionPriority priority;
    private BufferedImage icon;
    private String iconText; // Fallback text icon if no image
    private Color accentColor;
    private boolean enabled;
    private String shortcut; // Keyboard shortcut display
    private Object metadata; // Additional data for the action
    
    // Usage tracking
    private int usageCount;
    private long lastUsed;
    
    public CommandOption(String title, ActionCategory category) {
        this(title, "", category, ActionPriority.NORMAL);
    }
    
    public CommandOption(String title, String description, ActionCategory category) {
        this(title, description, category, ActionPriority.NORMAL);
    }
    
    public CommandOption(String title, String description, ActionCategory category, ActionPriority priority) {
        this.title = title;
        this.description = description != null ? description : "";
        this.category = category;
        this.priority = priority;
        this.accentColor = category.color;
        this.enabled = true;
        this.usageCount = 0;
        this.lastUsed = 0;
        this.keywords = "";
        this.iconText = category.emoji;
    }
    
    // Abstract method that subclasses must implement
    public abstract void execute();
    
    // Legacy method for backward compatibility
    public final void act() {
        recordUsage();
        execute();
    }
    
    private void recordUsage() {
        usageCount++;
        lastUsed = System.currentTimeMillis();
    }
    
    // Getters and setters
    public String getTitle() {
        return title;
    }
    
    public CommandOption setTitle(String title) {
        this.title = title;
        return this;
    }
    
    public String getDescription() {
        return description;
    }
    
    public CommandOption setDescription(String description) {
        this.description = description != null ? description : "";
        return this;
    }
    
    public String getKeywords() {
        return keywords;
    }
    
    public CommandOption setKeywords(String keywords) {
        this.keywords = keywords != null ? keywords : "";
        return this;
    }
    
    public ActionCategory getCategory() {
        return category;
    }
    
    public CommandOption setCategory(ActionCategory category) {
        this.category = category;
        if (this.accentColor == null) {
            this.accentColor = category.color;
        }
        return this;
    }
    
    public ActionPriority getPriority() {
        return priority;
    }
    
    public CommandOption setPriority(ActionPriority priority) {
        this.priority = priority;
        return this;
    }
    
    public BufferedImage getIcon() {
        return icon;
    }
    
    public CommandOption setIcon(BufferedImage icon) {
        this.icon = icon;
        return this;
    }
    
    public String getIconText() {
        return iconText;
    }
    
    public CommandOption setIconText(String iconText) {
        this.iconText = iconText;
        return this;
    }
    
    public Color getAccentColor() {
        return accentColor;
    }
    
    public CommandOption setAccentColor(Color accentColor) {
        this.accentColor = accentColor;
        return this;
    }
    
    public boolean isEnabled() {
        return enabled;
    }
    
    public CommandOption setEnabled(boolean enabled) {
        this.enabled = enabled;
        return this;
    }
    
    public String getShortcut() {
        return shortcut;
    }
    
    public CommandOption setShortcut(String shortcut) {
        this.shortcut = shortcut;
        return this;
    }
    
    public Object getMetadata() {
        return metadata;
    }
    
    public CommandOption setMetadata(Object metadata) {
        this.metadata = metadata;
        return this;
    }
    
    public int getUsageCount() {
        return usageCount;
    }
    
    public long getLastUsed() {
        return lastUsed;
    }
    
        // Search relevance calculation
    public int calculateRelevance(String searchTerm) {
        if (searchTerm == null || searchTerm.trim().isEmpty()) {
            return getBaseRelevance();
        }

        // Normalize search term and text fields: replace hyphens and underscores with spaces
        String normalizedSearch = searchTerm.toLowerCase().replace('-', ' ').replace('_', ' ').trim();
        String normalizedTitle = title.toLowerCase().replace('-', ' ').replace('_', ' ');
        String normalizedDescription = description.toLowerCase().replace('-', ' ').replace('_', ' ');
        String normalizedKeywords = keywords.toLowerCase().replace('-', ' ').replace('_', ' ');
        
        int relevance = 0;
        
        // Exact title match gets highest score
        if (normalizedTitle.equals(normalizedSearch)) {
            relevance += 1000;
        }
        // Title starts with search term
        else if (normalizedTitle.startsWith(normalizedSearch)) {
            relevance += 800;
        }
        // Title contains whole word match
        else if (normalizedTitle.contains(" " + normalizedSearch + " ") || 
                 normalizedTitle.contains(" " + normalizedSearch) ||
                 normalizedTitle.contains(normalizedSearch + " ")) {
            relevance += 600;
        }
        // Title contains search term
        else if (normalizedTitle.contains(normalizedSearch)) {
            relevance += 400;
        }
        
        // Description matches
        if (normalizedDescription.contains(normalizedSearch)) {
            relevance += 200;
        }
        
        // Keywords match
        if (normalizedKeywords.contains(normalizedSearch)) {
            relevance += 300;
        }
        
        // Category name match
        if (category.displayName.toLowerCase().contains(normalizedSearch)) {
            relevance += 150;
        }

        // No text match at all - the bonuses below must not make it look like one
        if (relevance == 0) {
            return 0;
        }

        // Add priority and usage bonuses
        relevance += priority.value * 10;
        relevance += Math.min(usageCount * 2, 50); // Cap usage bonus at 50
        
        // Recent usage bonus
        long now = System.currentTimeMillis();
        long dayInMs = 24 * 60 * 60 * 1000;
        if (lastUsed > 0 && (now - lastUsed) < dayInMs) {
            relevance += 25;
        }
        
        return relevance;
    }
    
    private int getBaseRelevance() {
        // Base relevance when no search term (for initial ordering)
        int relevance = priority.value * 20;
        relevance += Math.min(usageCount * 3, 100);
        
        // Recent usage gets higher base relevance
        long now = System.currentTimeMillis();
        long weekInMs = 7 * 24 * 60 * 60 * 1000;
        if (lastUsed > 0 && (now - lastUsed) < weekInMs) {
            relevance += 50;
        }
        
        return relevance;
    }
    
    // Check if this option matches the search term
    public boolean matches(String searchTerm) {
        return calculateRelevance(searchTerm) > 0;
    }
    
    @Override
    public boolean equals(Object obj) {
        if (!(obj instanceof CommandOption)) {
            return false;
        }
        CommandOption other = (CommandOption) obj;
        return title.equals(other.title) && 
               category.equals(other.category) &&
               description.equals(other.description);
    }
    
    @Override
    public int hashCode() {
        return title.hashCode() ^ category.hashCode() ^ description.hashCode();
    }
    
    @Override
    public String toString() {
        return String.format("%s [%s]", title, category.displayName);
    }
    
    // Helper method to create display text with highlighting
    public String getDisplayText() {
        return title;
    }
    
    public String getSubtitleText() {
        if (description != null && !description.isEmpty()) {
            return description;
        }
        return category.displayName;
    }
}