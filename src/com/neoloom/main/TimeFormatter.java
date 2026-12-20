package com.neoloom.main;
public class TimeFormatter {

    /**
     * Formats milliseconds into a human-readable duration string.
     * For durations less than 1 second: returns "Xms" where X is milliseconds
     * For durations less than 1 minute: returns "Xs" where X is seconds
     * For durations 1 minute or greater: returns "Ym Zs" where Y is minutes and Z is remaining seconds
     *
     * @param milliseconds The duration in milliseconds to format
     * @return A formatted string representation of the duration
     */
    public static String formatDuration(long milliseconds) {
        // If less than a second, return milliseconds
        if (milliseconds < 1000) {
            return milliseconds + "ms";
        }
        
        // Convert to seconds
        long totalSeconds = milliseconds / 1000;
        
        // If less than a minute, just return seconds
        if (totalSeconds < 60) {
            return totalSeconds + "s";
        }
        
        // Calculate minutes and remaining seconds
        long minutes = totalSeconds / 60;
        long seconds = totalSeconds % 60;
        
        return minutes + "m " + seconds + "s";
    }
    
    // Example usage
    public static void main(String[] args) {
        System.out.println(formatDuration(34000));     // Prints: 34s
        System.out.println(formatDuration(94000));     // Prints: 1m 34s
        System.out.println(formatDuration(180000));    // Prints: 3m 0s
    }
}