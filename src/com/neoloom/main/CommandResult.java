package com.neoloom.main;

/**
 * Result object for MagicHand command execution
 */
public class CommandResult {
    private final String message;
    private final Object data;
    private final boolean success;
    
    public CommandResult(String message, Object data, boolean success) {
        this.message = message;
        this.data = data;
        this.success = success;
    }
    
    public CommandResult(String message, boolean success) {
        this(message, null, success);
    }
    
    public String getMessage() { return message; }
    public Object getData() { return data; }
    public boolean isSuccess() { return success; }
    
    @Override
    public String toString() {
        return message;
    }
}