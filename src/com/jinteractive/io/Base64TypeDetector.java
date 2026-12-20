package com.jinteractive.io;

import java.util.Base64;

public class Base64TypeDetector {
    public static String detectBase64Type(String base64String) {
        // Remove data URI scheme if present
        String cleanedBase64String = base64String.replaceAll("^data:[^;]+;base64,", "");

        // Decode the base64 string into bytes
        byte[] decodedBytes = Base64.getDecoder().decode(cleanedBase64String);

        // Check the magic number of the decoded bytes to determine the file type
        if (isGif(decodedBytes)) {
            return "gif";
        } else if (isPng(decodedBytes)) {
            return "png";
        } else if (isJpg(decodedBytes)) {
            return "jpg";
        } else if (isWav(decodedBytes)) {
            return "wav";
        } else {
            return "unknown";
        }
    }

    private static boolean isGif(byte[] bytes) {
        return bytes.length >= 3 && bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F';
    }

    private static boolean isPng(byte[] bytes) {
        return bytes.length >= 8 && bytes[0] == (byte) 0x89 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G'
                && bytes[4] == (byte) 0x0D && bytes[5] == (byte) 0x0A && bytes[6] == (byte) 0x1A && bytes[7] == (byte) 0x0A;
    }

    private static boolean isJpg(byte[] bytes) {
        return bytes.length >= 2 && bytes[0] == (byte) 0xFF && bytes[1] == (byte) 0xD8;
    }

    private static boolean isWav(byte[] bytes) {
        return bytes.length >= 12 && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                && bytes[8] == 'W' && bytes[9] == 'A' && bytes[10] == 'V' && bytes[11] == 'E';
    }
}