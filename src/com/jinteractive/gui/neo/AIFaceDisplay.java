package com.jinteractive.gui.neo;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Stroke;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.ValuableDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Colors;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class AIFaceDisplay extends Display implements ValuableDisplay {
    private static final long serialVersionUID = 1L;
    
    // Emotion definition class
    public static class Emotion {
        public final String name;
        public final float eyeScale;        // 1.0 = normal, > 1.0 = larger eyes
        public final float pupilScale;      // 1.0 = normal, < 1.0 = smaller pupils
        public final float eyebrowAngle;    // in degrees, positive = raised, negative = furrowed
        public final float eyebrowHeight;   // offset from normal position
        public final float mouthWidthMult;  // multiplier for mouth width
        public final float mouthHeightMult; // multiplier for mouth height
        public final float blinkRate;       // multiplier for blink frequency
        
        public Emotion(String name, float eyeScale, float pupilScale, float eyebrowAngle, 
                      float eyebrowHeight, float mouthWidthMult, float mouthHeightMult, float blinkRate) {
            this.name = name;
            this.eyeScale = eyeScale;
            this.pupilScale = pupilScale;
            this.eyebrowAngle = eyebrowAngle;
            this.eyebrowHeight = eyebrowHeight;
            this.mouthWidthMult = mouthWidthMult;
            this.mouthHeightMult = mouthHeightMult;
            this.blinkRate = blinkRate;
        }
    }
    
    // Base face dimensions (will be scaled)
    private static final int BASE_FACE_SIZE = 300;
    private static final int BASE_EYE_SIZE = 60;
    private static final int BASE_PUPIL_SIZE = 30;
    private static final int BASE_EYE_SEPARATION = 60;
    private static final int BASE_PADDING = 20;
    
    // Target dimensions
    private int targetWidth;
    private int targetHeight;
    private float scaleX, scaleY, scale;
    
    // Colors (customizable)
    private Color eyeColor;
    private Color pupilColor;
    private Color mouthColor;
    private Color eyebrowColor;
    
    // Emotion system
    private Map<String, Emotion> emotions = new HashMap<>();
    private Emotion currentEmotion;
    private Emotion targetEmotion;
    private float emotionTransition = 1.0f; // 0.0 = current, 1.0 = target
    private static final float EMOTION_TRANSITION_SPEED = 2.0f;
    private Pattern emotionTagPattern = Pattern.compile("^#(\\w+)\\s+(.*)$");
    
    // Animation state
    private String currentText = "";
    private String currentTextClean = ""; // Text without emotion tags
    private List<String> sentences = new ArrayList<>();
    private int currentSentenceIndex = 0;
    private String currentSentence = "";
    private String displayText = "";
    
    // Eye movement and blinking
    private Vector2D lastLeftPupil = new Vector2D();
    private Vector2D lastRightPupil = new Vector2D();
    private Vector2D lookTarget = new Vector2D();
    private float lookTimer = 0f;
    private double blink = 0;
    
    // Talking animation
    private float typeTimer = 0;
    private boolean openMouth = false;
    private float mouthWidth = 100;
    private float mouthHeight = 6;
    private float pauseTime = 0;
    private char lastChar = ' ';
    private float playbackSpeed = 1.0f;
    
    private static final BasicStroke STROKE = new BasicStroke(3f);

    public AIFaceDisplay(GraphicsPanel graphicsPanel, String label, Font font, 
                        int targetWidth, int targetHeight,
                        Color eyeColor, Color pupilColor, Color mouthColor, 
                        Color eyebrowColor, Color captionColor,
                        float playbackSpeed, int maxCaptionLines, int captionLineHeight) {
        super(graphicsPanel, graphicsPanel.getCamera(1), new Box(0, 0, 1, 1));
        
        this.targetWidth = targetWidth;
        this.targetHeight = targetHeight;
        this.eyeColor = eyeColor != null ? eyeColor : Colors.white;
        this.pupilColor = pupilColor != null ? pupilColor : Colors.white;
        this.mouthColor = mouthColor != null ? mouthColor : Colors.white;
        this.eyebrowColor = eyebrowColor != null ? eyebrowColor : Colors.white;
        this.playbackSpeed = playbackSpeed;
        
        // Initialize default emotions
        initializeEmotions();
        
        // Calculate scaling
        calculateScaling();
        
        // Set bounds
        bounds.size.x = targetWidth;
        bounds.size.y = targetHeight;
        
        focusable = true;
    }
    
    private void initializeEmotions() {
        // Default neutral emotion
        Emotion neutral = new Emotion("neutral", 1.0f, 1.0f, 0f, 0f, 1.0f, 1.0f, 1.0f);
        emotions.put("neutral", neutral);
        currentEmotion = neutral;
        targetEmotion = neutral;
        
        // Define various emotions
        emotions.put("happy", new Emotion("happy", 0.9f, 1.0f, 15f, -5f, 1.3f, 0.5f, 0.5f));
        emotions.put("sad", new Emotion("sad", 0.8f, 1.0f, -10f, 10f, 0.6f, 0.3f, 2.0f));
        emotions.put("angry", new Emotion("angry", 0.7f, 0.6f, -25f, -10f, 0.4f, 1.5f, 0.3f));
        emotions.put("surprised", new Emotion("surprised", 1.4f, 1.2f, 30f, -15f, 0.3f, 2.0f, 0.1f));
        emotions.put("confused", new Emotion("confused", 1.0f, 1.0f, -5f, 5f, 0.5f, 0.5f, 1.5f));
        emotions.put("excited", new Emotion("excited", 1.2f, 1.1f, 20f, -8f, 1.5f, 1.2f, 0.2f));
        emotions.put("tired", new Emotion("tired", 0.6f, 0.8f, -5f, 15f, 0.8f, 0.4f, 3.0f));
        emotions.put("focused", new Emotion("focused", 0.9f, 0.7f, -8f, -3f, 0.7f, 0.6f, 0.8f));
        emotions.put("laughing", new Emotion("laughing", 0.3f, 1.0f, 25f, -10f, 2.0f, 1.8f, 0.1f));
        emotions.put("worried", new Emotion("worried", 1.1f, 1.0f, -15f, 8f, 0.5f, 0.4f, 2.5f));
    }
    
    /**
     * Add or update an emotion definition
     */
    public void addEmotion(String name, float eyeScale, float pupilScale, float eyebrowAngle, 
                          float eyebrowHeight, float mouthWidthMult, float mouthHeightMult, float blinkRate) {
        emotions.put(name.toLowerCase(), new Emotion(name, eyeScale, pupilScale, eyebrowAngle, 
                                                   eyebrowHeight, mouthWidthMult, mouthHeightMult, blinkRate));
    }
    
    /**
     * Get current emotion interpolated between current and target
     */
    private Emotion getInterpolatedEmotion() {
        if (emotionTransition >= 1.0f) {
            return targetEmotion;
        }
        
        float t = emotionTransition;
        return new Emotion(
            targetEmotion.name,
            lerp(currentEmotion.eyeScale, targetEmotion.eyeScale, t),
            lerp(currentEmotion.pupilScale, targetEmotion.pupilScale, t),
            lerp(currentEmotion.eyebrowAngle, targetEmotion.eyebrowAngle, t),
            lerp(currentEmotion.eyebrowHeight, targetEmotion.eyebrowHeight, t),
            lerp(currentEmotion.mouthWidthMult, targetEmotion.mouthWidthMult, t),
            lerp(currentEmotion.mouthHeightMult, targetEmotion.mouthHeightMult, t),
            lerp(currentEmotion.blinkRate, targetEmotion.blinkRate, t)
        );
    }
    
    private float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }
    
    private void setTargetEmotion(String emotionName) {
        Emotion emotion = emotions.get(emotionName.toLowerCase());
        if (emotion != null && emotion != targetEmotion) {
            currentEmotion = getInterpolatedEmotion();
            targetEmotion = emotion;
            emotionTransition = 0.0f;
        }
    }
    
    private String parseEmotionTag(String sentence) {
        Matcher matcher = emotionTagPattern.matcher(sentence.trim());
        if (matcher.matches()) {
            String emotionName = matcher.group(1);
            String cleanSentence = matcher.group(2);
            
            // Set emotion if it exists
            if (emotions.containsKey(emotionName.toLowerCase())) {
                setTargetEmotion(emotionName);
            }
            
            return cleanSentence;
        }
        return sentence;
    }
    
    private void calculateScaling() {
        // Calculate how much we need to scale to fit the target dimensions
        int baseTotalWidth = BASE_FACE_SIZE + BASE_PADDING * 2;
        int baseTotalHeight = BASE_FACE_SIZE + BASE_PADDING * 2;
        
        scaleX = (float) targetWidth / baseTotalWidth;
        scaleY = (float) targetHeight / baseTotalHeight;
        scale = Math.min(scaleX, scaleY); // Use uniform scaling to maintain aspect ratio
    }
    
    private int scale(double value) {
        return (int) (value * scale);
    }

    @Override
    public void draw(Graphics2D g2d) {
        // Enable antialiasing for smooth graphics
        g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        
        Font saveFont = g2d.getFont();
        Stroke oldStroke = g2d.getStroke();
        
        // Get current emotion state
        Emotion emotion = getInterpolatedEmotion();
        
        // Get mouse position relative to face center
        Vector2D mouse = getCamera().getWorldMouse().sub(bounds.position).sub(bounds.size.mult(0.5f));
        
        // Calculate face center (scaled)
        Vector2D center = bounds.size.mult(0.5f).add(new Vector2D(0, scale(15)));
        Vector2D offset = mouse.sub(center).mult(0.1f);
        
        // Limit mouse influence
        if (mouse.distance(new Vector2D()) > scale(250)) {
            offset.set(0, 0);
        }
        
        // Draw face background (optional - can be transparent)
        // g2d.setColor(FACE_COLOR);
        // g2d.fillRoundRect(PADDING, PADDING, FACE_SIZE, FACE_SIZE, 20, 20);
        
        // Draw eyes
        drawEyes(g2d, center, offset, emotion);
        
        // Draw mouth
        drawMouth(g2d, center, offset, emotion);
        
        // Draw eyebrows
        drawEyebrows(g2d, center, emotion);
        
        g2d.setStroke(oldStroke);
        g2d.setFont(saveFont);
    }
    
    private void drawEyes(Graphics2D g2d, Vector2D center, Vector2D offset, Emotion emotion) {
        g2d.setColor(eyeColor);
        g2d.setStroke(new BasicStroke(scale(3)));
        
        int eyeSize = (int)(scale(BASE_EYE_SIZE) * emotion.eyeScale);
        int eyeSeparation = scale(BASE_EYE_SEPARATION);
        int pupilSize = (int)(scale(BASE_PUPIL_SIZE) * emotion.pupilScale);
        Vector2D mouse = getCamera().getWorldMouse();
        
        // Draw eye whites
        if (blink < 0.95f) {
            g2d.drawOval((int)(center.x + eyeSeparation - eyeSize/2),
                (int)(center.y - scale(80)), eyeSize, eyeSize);
            g2d.drawOval((int)(center.x - eyeSeparation - eyeSize/2),
                (int)(center.y - scale(80)), eyeSize, eyeSize);
        } else {
            // Blinking - draw closed eyes
            g2d.fillRect((int)(center.x + eyeSeparation - eyeSize/2),
                (int)(center.y - scale(60)), eyeSize, scale(10));
            g2d.fillRect((int)(center.x - eyeSeparation - eyeSize/2),
                (int)(center.y - scale(60)), eyeSize, scale(10));
        }
        
        // Draw pupils
        if (blink < 0.95f) {
            g2d.setColor(pupilColor);
            
            // Right pupil
            float rightPupilX = center.x + eyeSeparation - pupilSize/2;
            float rightPupilY = center.y - scale(60);
            Vector2D rightPupilOffset = new Vector2D(rightPupilX, rightPupilY).sub(center).sub(mouse).mult(-1f);
            
            if (mouse.distance(new Vector2D()) < scale(150)) {
                lastRightPupil = lastRightPupil.add(rightPupilOffset.sub(lastRightPupil).mult(0.05f));
            } else if (lookTarget.x != 0 && lookTarget.y != 0) {
                lastRightPupil = lastRightPupil.add(lookTarget.sub(lastRightPupil).mult(-0.01f));
            } else {
                lastRightPupil = lastRightPupil.add(lastRightPupil.mult(-0.1f));
            }
            
            // Clamp pupil movement
            lastRightPupil.x = Math.min(lastRightPupil.x, eyeSize/2 - pupilSize/1.5f);
            lastRightPupil.x = Math.max(lastRightPupil.x, -eyeSize/2 + pupilSize/1.5f);
            lastRightPupil.y = Math.min(lastRightPupil.y, eyeSize/2 - pupilSize/1.5f);
            lastRightPupil.y = Math.max(lastRightPupil.y, -eyeSize/2 + pupilSize/1.5f);
            
            g2d.fillOval((int)(center.x + eyeSeparation - pupilSize/2 + lastRightPupil.x),
                (int)(center.y - scale(65) + lastRightPupil.y), pupilSize, pupilSize);
            
            // Left pupil
            Vector2D leftPupilOffset = new Vector2D(center.x - eyeSeparation - pupilSize/2, 
                center.y - scale(65)).sub(center).sub(mouse).mult(-1f);
            
            if (mouse.distance(new Vector2D()) < scale(150)) {
                lastLeftPupil = lastLeftPupil.add(leftPupilOffset.sub(lastLeftPupil).mult(0.05f));
            } else if (lookTarget.x != 0 && lookTarget.y != 0) {
                lastLeftPupil = lastLeftPupil.add(lookTarget.sub(lastLeftPupil).mult(-0.01f));
            } else {
                lastLeftPupil = lastLeftPupil.add(lastLeftPupil.mult(-0.1f));
            }
            
            // Clamp pupil movement
            lastLeftPupil.x = Math.min(lastLeftPupil.x, eyeSize/2 - pupilSize/1.5f);
            lastLeftPupil.x = Math.max(lastLeftPupil.x, -eyeSize/2 + pupilSize/1.5f);
            lastLeftPupil.y = Math.min(lastLeftPupil.y, eyeSize/2 - pupilSize/1.5f);
            lastLeftPupil.y = Math.max(lastLeftPupil.y, -eyeSize/2 + pupilSize/1.5f);
            
            g2d.fillOval((int)(center.x - eyeSeparation - pupilSize/2 + lastLeftPupil.x),
                (int)(center.y - scale(65) + lastLeftPupil.y), pupilSize, pupilSize);
        }
    }
    
    private void drawMouth(Graphics2D g2d, Vector2D center, Vector2D offset, Emotion emotion) {
        g2d.setColor(mouthColor);
        
        Vector2D mouthOffset = offset.mult(0f);
        int eyeSize = scale(BASE_EYE_SIZE);
        int pupilSize = scale(BASE_PUPIL_SIZE);
        mouthOffset.x = Math.min(mouthOffset.x, eyeSize/2 - pupilSize/2);
        mouthOffset.x = Math.max(mouthOffset.x, -eyeSize/2 + pupilSize/2);
        mouthOffset.y = Math.min(mouthOffset.y, eyeSize/2 - pupilSize/2);
        mouthOffset.y = Math.max(mouthOffset.y, -eyeSize/2 + pupilSize/2);
        
        float baseWidth = scale(100) * emotion.mouthWidthMult;
        float baseHeight = scale(6) * emotion.mouthHeightMult;
        
        if (openMouth) {
            mouthWidth += ((baseWidth * 0.5f) - mouthWidth) * 0.4f;
            mouthHeight += ((baseHeight * 4f) - mouthHeight) * 0.4f;
        } else {
            mouthWidth += ((baseWidth) - mouthWidth) * 0.4f;
            mouthHeight += ((baseHeight) - mouthHeight) * 0.4f;
        }
        
        g2d.fillRect((int)(center.x + mouthOffset.x - mouthWidth/2),
            (int)(center.y + mouthOffset.y + eyeSize/4 - mouthHeight/2), 
            (int)mouthWidth, (int)mouthHeight);
    }
    
    private void drawEyebrows(Graphics2D g2d, Vector2D center, Emotion emotion) {
        g2d.setColor(eyebrowColor);
        
        int eyebrowHeight = scale(10);
        int eyeBrowDistance = scale(BASE_EYE_SEPARATION);
        int eyeSize = scale(BASE_EYE_SIZE);
        
        float heightOffset = scale(emotion.eyebrowHeight);
        float angleRad = (float)Math.toRadians(emotion.eyebrowAngle);
        
        // Draw rotated rectangles for eyebrows
        drawRotatedRect(g2d, new Vector2D(eyeBrowDistance, -scale(90) - eyebrowHeight + heightOffset).add(center), 
            new Vector2D(eyeSize, scale(15)), angleRad);
        drawRotatedRect(g2d, new Vector2D(-eyeBrowDistance, -scale(90) - eyebrowHeight + heightOffset).add(center), 
            new Vector2D(eyeSize, scale(15)), -angleRad);
    }
    
    private void drawRotatedRect(Graphics2D g2d, Vector2D position, Vector2D size, float rotation) {
        g2d.translate(position.x, position.y);
        g2d.rotate(rotation);
        g2d.fillRect((int)(-size.x/2), (int)(-size.y/2), (int)size.x, (int)size.y);
        g2d.rotate(-rotation);
        g2d.translate(-position.x, -position.y);
    }
    
    private List<String> splitIntoSentences(String text) {
        List<String> sentences = new ArrayList<>();
        String[] parts = text.split("(?<=[.!?])\\s+");
        for (String part : parts) {
            if (!part.trim().isEmpty()) {
                sentences.add(part.trim());
            }
        }
        return sentences;
    }

    @Override
    public void think(Float delta) {
        // Apply playback speed
        delta *= playbackSpeed;
        
        // Update emotion transition
        if (emotionTransition < 1.0f) {
            emotionTransition += delta * EMOTION_TRANSITION_SPEED;
            if (emotionTransition >= 1.0f) {
                emotionTransition = 1.0f;
                currentEmotion = targetEmotion;
            }
        }
        
        // Get current emotion for blink rate
        Emotion emotion = getInterpolatedEmotion();
        
        // Update eye movement and blinking
        lookTimer += delta;
        blink += delta * Math.random() * 0.58f * emotion.blinkRate;
        
        // Randomize lookTarget every 2+ seconds
        if (lookTimer > 2f && Math.random() < 1f) {
            lookTimer = 0f;
            lookTarget = new Vector2D(Math.random() * scale(300) - scale(150), Math.random() * scale(300) - scale(150));
            // Sometimes set lookTarget to 0
            if (Math.random() > 0.35f) {
                lookTarget.set(0, 0);
            }
        }
        
        if (blink > 1f) {
            blink = 0;
        }
        
        // Update talking animation
        if (!sentences.isEmpty() && currentSentenceIndex < sentences.size()) {
            typeTimer += delta;
            
            if (displayText.length() < currentSentence.length()) {
                if (typeTimer > 0.005f) {
                    typeTimer = 0;
                    
                    if (pauseTime > 0) {
                        pauseTime -= delta;
                        openMouth = false;
                    } else {
                        char c = currentSentence.charAt(displayText.length());
                        displayText += c;
                        
                        if (c == '.' || c == '!' || c == '?') {
                            pauseTime = 0.095f;
                        } else if (c == ',') {
                            pauseTime = 0.07f;
                        } else if (c == ' ') {
                            pauseTime = 0.02f;
                        }
                        
                        // Mouth animation based on character
                        String alpha = "a...e.i..o..u..y........bcdfg.hj...klmnp..qrs..tvw..xz........012..3456..789";
                        if (lastChar != c && alpha.contains((c + "").toLowerCase())) {
                            float value = (float)(alpha.indexOf((c + "").toLowerCase()) / (float)alpha.length()) / 2f + 0.25f;
                            // Could use this for voice modulation
                        }
                        
                        if (displayText.length() % 2 == 0 && pauseTime <= 0 && lastChar != c) {
                            openMouth = !openMouth;
                        }
                        lastChar = c;
                    }
                }
            } else {
                openMouth = false;
                pauseTime = 0;
                
                // Move to next sentence after a pause
                if (typeTimer > 1.0f) {
                    currentSentenceIndex++;
                    if (currentSentenceIndex < sentences.size()) {
                        startNextSentence();
                    }
                }
            }
            
            // Look at text while talking
            if (displayText.length() < currentSentence.length()) {
                lookTarget = new Vector2D();
                lookTimer = 0;
            }
        }
    }
    
    private void startNextSentence() {
        String rawSentence = sentences.get(currentSentenceIndex);
        currentSentence = parseEmotionTag(rawSentence);
        displayText = "";
        lastChar = ' ';
        pauseTime = 0;
        typeTimer = 0;
        openMouth = false;
    }

    @Override
    public void onMouseDown(Vector2D mouse, ButtonType button) {
        // No interaction needed
    }

    @Override
    public void onMouseUp(Vector2D mouse, ButtonType button) {
        // No interaction needed
    }

    @Override
    public void onFocus() {
        // No focus behavior needed
    }

    @Override
    public void onScroll(Vector2D mouse, int amount) {
        // No scroll behavior needed
    }

    @Override
    public Object getValue() {
        return currentTextClean;
    }

    @Override
    public void setValue(Object value) {
        if (value instanceof String) {
            String newText = (String) value;
            if (!newText.equals(currentText)) {
                currentText = newText.trim();
                
                // Parse emotion tags and create clean text
                List<String> rawSentences = splitIntoSentences(currentText);
                List<String> cleanSentences = new ArrayList<>();
                StringBuilder cleanTextBuilder = new StringBuilder();
                
                for (String sentence : rawSentences) {
                    String cleanSentence = parseEmotionTag(sentence);
                    cleanSentences.add(cleanSentence);
                    if (cleanTextBuilder.length() > 0) {
                        cleanTextBuilder.append(" ");
                    }
                    cleanTextBuilder.append(cleanSentence);
                }
                
                currentTextClean = cleanTextBuilder.toString();
                sentences = cleanSentences;
                currentSentenceIndex = 0;
                currentSentence = "";
                displayText = "";
                lastChar = ' ';
                pauseTime = 0;
                typeTimer = 0;
                openMouth = false;
                
                if (!sentences.isEmpty()) {
                    startNextSentence();
                }
            }
        }
    }
}