package com.loom;
import java.math.BigDecimal;
import java.math.BigInteger;

public class NumberConverter {

    // Convert a Number object to an Integer
    public static Integer toInteger(Number number) {
        if (number == null) {
            return null;
        }
        
        if (number instanceof Integer) {
            return (Integer) number;
        } else if (number instanceof BigDecimal) {
            return ((BigDecimal) number).intValue();
        } else if (number instanceof Double) {
            return ((Double) number).intValue();
        } else if (number instanceof Float) {
            return ((Float) number).intValue();
        } else if (number instanceof Long) {
            return ((Long) number).intValue();
        } else if (number instanceof Short) {
            return ((Short) number).intValue();
        } else if (number instanceof Byte) {
            return ((Byte) number).intValue();
        } else if (number instanceof BigInteger) {
            return ((BigInteger) number).intValue();
        } else {
            throw new IllegalArgumentException("Unsupported number type: " + number.getClass().getName());
        }
    }

    // Convert a Number object to a Double
    public static Double toDouble(Number number) {
        if (number == null) {
            return null;
        }
        
        if (number instanceof Double) {
            return (Double) number;
        } else if (number instanceof BigDecimal) {
            return ((BigDecimal) number).doubleValue();
        } else if (number instanceof Integer) {
            return ((Integer) number).doubleValue();
        } else if (number instanceof Float) {
            return ((Float) number).doubleValue();
        } else if (number instanceof Long) {
            return ((Long) number).doubleValue();
        } else if (number instanceof Short) {
            return ((Short) number).doubleValue();
        } else if (number instanceof Byte) {
            return ((Byte) number).doubleValue();
        } else if (number instanceof BigInteger) {
            return ((BigInteger) number).doubleValue();
        } else {
            throw new IllegalArgumentException("Unsupported number type: " + number.getClass().getName());
        }
    }
}
