package com.jinteractive.gui.neo;

import java.awt.EventQueue;
import java.awt.Toolkit;
import java.io.File;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import javax.swing.JFileChooser;
import javax.swing.JOptionPane;

/** A graph host supplies its own dialogs. Standalone utilities keep their JDK fallback. */
public final class HostDialogs {
	private HostDialogs() {}

	public interface Host {
		void message(String title, String message);
		void input(String title, String message, String initial, boolean secret, Consumer<String> done);
		void choose(String title, String message, String[] options, Consumer<Integer> done);
		void folder(String title, File start, Consumer<File> done);
	}

	private static volatile Host host;

	public static boolean hasHost() {
		return host != null;
	}

	public static void install(Host dialogs) {
		host = dialogs;
	}

	public static void message(String title, String message) {
		Host dialogs = host;
		if (dialogs != null)
			dialogs.message(title, message);
		else
			JOptionPane.showMessageDialog(null, message, title, JOptionPane.ERROR_MESSAGE);
	}

	public static void input(String title, String message, String initial, Consumer<String> done) {
		Host dialogs = host;
		if (dialogs != null)
			dialogs.input(title, message, initial, false, done);
		else
			done.accept((String) JOptionPane.showInputDialog(null, message, title,
					JOptionPane.PLAIN_MESSAGE, null, null, initial));
	}

	/** {@code done} gets the chosen option's index, or -1 when the dialog is dismissed. */
	public static void choose(String title, String message, String[] options, Consumer<Integer> done) {
		Host dialogs = host;
		if (dialogs != null)
			dialogs.choose(title, message, options, choice -> done.accept(choice == null ? -1 : choice));
		else
			done.accept(JOptionPane.showOptionDialog(null, message, title, JOptionPane.DEFAULT_OPTION,
					JOptionPane.QUESTION_MESSAGE, null, options, options[0]));
	}

	public static void confirm(String title, String message, Consumer<Boolean> done) {
		Host dialogs = host;
		if (dialogs != null)
			dialogs.choose(title, message, new String[] { "Yes", "No" }, choice -> done.accept(choice == 0));
		else
			done.accept(JOptionPane.showConfirmDialog(null, message, title, JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION);
	}

	/** Some graph operations require the answer before they can produce their output. */
	public static <T> T await(Consumer<Consumer<T>> show) {
		CompletableFuture<T> result = new CompletableFuture<>();
		if (EventQueue.isDispatchThread()) {
			var loop = Toolkit.getDefaultToolkit().getSystemEventQueue().createSecondaryLoop();
			show.accept(value -> {
				result.complete(value);
				EventQueue.invokeLater(loop::exit);
			});
			if (!result.isDone() && !loop.enter())
				throw new IllegalStateException("Could not start dialog event loop");
		} else {
			EventQueue.invokeLater(() -> {
				try {
					show.accept(result::complete);
				} catch (RuntimeException error) {
					result.completeExceptionally(error);
				}
			});
		}
		try {
			return result.get();
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			throw new java.util.concurrent.CancellationException("Dialog interrupted");
		} catch (java.util.concurrent.ExecutionException error) {
			throw new IllegalStateException(error.getCause());
		}
	}

	public static int choose(String title, String message, String... options) {
		Host dialogs = host;
		if (dialogs != null)
			return await(done -> dialogs.choose(title, message, options, done));
		return JOptionPane.showOptionDialog(null, message, title, JOptionPane.DEFAULT_OPTION,
				JOptionPane.QUESTION_MESSAGE, null, options, options[0]);
	}

	public static String secret(String title, String message) {
		Host dialogs = host;
		if (dialogs != null)
			return await(done -> dialogs.input(title, message, "", true, done));
		var field = new javax.swing.JPasswordField();
		return JOptionPane.showConfirmDialog(null, new Object[] { message, field }, title,
				JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION ? new String(field.getPassword()) : null;
	}

	public static File folder(String title, File start) {
		Host dialogs = host;
		if (dialogs != null)
			return await(done -> dialogs.folder(title, start, done));
		JFileChooser chooser = new JFileChooser(start);
		chooser.setDialogTitle(title);
		chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
		return chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION ? chooser.getSelectedFile() : null;
	}
}
