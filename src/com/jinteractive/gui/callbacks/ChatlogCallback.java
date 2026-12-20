package com.jinteractive.gui.callbacks;

import org.json.JSONArray;
import org.json.JSONObject;

public interface ChatlogCallback {
    /**
     * Called when a new message is added to the chatlog
     * @param message The new message that was added
     * @param updatedChatlog The complete updated chatlog
     */
    void onNewMessage(JSONObject message, JSONArray updatedChatlog);
    
    /**
     * Called when a message is deleted from the chatlog
     * @param deletedIndex The index of the deleted message
     * @param deletedMessage The message that was deleted
     * @param updatedChatlog The updated chatlog after deletion
     */
    void onMessageDelete(int deletedIndex, JSONObject deletedMessage, JSONArray updatedChatlog);
    
    /**
     * Called when all messages are cleared from the chatlog
     */
    void onChatClear();
    
    /**
     * Called when messages are selected/deselected
     * @param selectedIndices Array of selected message indices
     */
    void onMessageSelect(int[] selectedIndices);
    
    /**
     * Called when the chatlog value changes for any reason
     * @param oldChatlog The previous chatlog
     * @param newChatlog The new chatlog
     */
    void onChatlogChange(JSONArray oldChatlog, JSONArray newChatlog);

    /**
     * Called when the active chat session (tab) changes, including new and closed tabs
     * @param sessionId The id of the now-active session
     * @param chatlog The chatlog of the now-active session
     */
    default void onSessionChange(String sessionId, JSONArray chatlog) {
    }

    /**
     * Called when the user presses the stop button while a response is in progress
     * @param sessionId The session whose response should stop
     */
    default void onStopRequested(String sessionId) {
    }
}
