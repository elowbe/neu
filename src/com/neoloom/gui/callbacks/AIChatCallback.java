package com.neoloom.gui.callbacks;

import com.neoloom.gui.AIChatDisplay;
import com.neoloom.mcp.ClaudeConfigProfile;

public interface AIChatCallback {
        /**
         * Called when user sends a message
         * @param message The user's message text
         */
        void onMessageSent(String message);

        /**
         * Called when user sends a message with snips of the window attached.
         * Defaults to {@link #onMessageSent(String)}, dropping the images.
         * @param message The user's message text, possibly empty when only images are sent
         * @param images  PNG files of the attached snips, possibly empty
         */
        default void onMessageSent(String message, java.util.List<java.io.File> images) {
                onMessageSent(message);
        }
        
        /**
         * Called when user is typing (for typing indicators)
         * @param text Current input text
         */
        void onTyping(String text);
        
        /**
         * Called when chat is cleared
         */
        void onChatCleared();

        /**
         * Called before a new chat is undone, to bind the agent session back to the
         * restored conversation's Claude config.
         * @param claudeConfigDir the restored conversation's config dir, null if it never ran
         * @throws IllegalStateException if the session cannot take that config
         */
        default void onChatRestored(String claudeConfigDir) {
        }

        /** Called after the panel changes the conversation outside a run, so it can be saved. */
        default void onChatSaved() {
        }
        
        /**
         * Called when a message is selected/copied
         * @param message The selected message
         */
        void onMessageInteraction(AIChatDisplay.ChatMessage message);

		void onLinkClicked(String url);

		void onModelChanged(String selectedModel);
		
		/**
		 * Called when user clicks the stop button
		 */
		void onMessageStopped();
    
		/**
		 * Called when the user picks a thinking level in the panel. The level
		 * applies to every model in {@code group} (see {@link AIChatDisplay#effortGroup}).
		 */
		default void onReasoningEffortChanged(String group, String effort) {
		}

		/** The user finished dragging the panel's left edge to {@code width}. */
		default void onPanelWidthChanged(int width) {
		}

		/**
		 * Called when the user picks a different Claude Code config for the next
		 * session. Never called while a session is locked to its config.
		 */
		default void onClaudeConfigChanged(ClaudeConfigProfile profile) {
		}

		/**
		 * Called when the user clicks an {@code @project} badge in the chat.
		 * @param file the referenced .neu file
		 */
		default void onFileReferenceClicked(java.io.File file) {
		}

		/**
		 * Called when the user clicks an attached snip, in the composer or in a
		 * sent message. Opens it in the system viewer by default.
		 * @param image the snip's image file
		 */
		default void onImageClicked(java.io.File image) {
			if (image == null || !image.isFile() || !java.awt.Desktop.isDesktopSupported()) {
				return;
			}
			Thread opener = new Thread(() -> {
				try {
					java.awt.Desktop.getDesktop().open(image);
				} catch (Exception e) {
					// No viewer for PNGs; nothing to do.
				}
			}, "Open-Snip");
			opener.setDaemon(true);
			opener.start();
		}
}
