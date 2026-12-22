package com.loom;

import java.awt.BorderLayout;
import java.awt.Image;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.util.Base64;

import javax.imageio.ImageIO;
import javax.swing.ImageIcon;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;

import com.jinteractive.gui.ValuableDisplay;

public class ImageDisplayFrame extends JFrame implements KeyListener, ValuableDisplay {

	public static boolean EXIT_ON_CLOSE = false;
	private BufferedImage image;
	private JLabel imageLabel;

	private final int maxWidth = 800; // Maximum width we allow for the image
	private final int maxHeight = 600; // Maximum height we allow for the image
	String prompt;
	public static ImageCapture callback;

	/** Dispatch before constructing a JFrame, even when the host is running headlessly. */
	public static void showImage(BufferedImage image) {
		ImageCapture host = callback;
		if (host != null) host.capture(image);
		else new ImageDisplayFrame(image);
	}

	public ImageDisplayFrame(String prompt, BufferedImage image) {
		this.image = image;
		this.prompt = prompt;
		initialize();
	}

	public ImageDisplayFrame(String prompt, String base64Image) throws IOException {
		this.image = decodeBase64ToImage(base64Image);
		this.prompt = prompt;
		initialize();
	}

	public ImageDisplayFrame(BufferedImage image) {
		this.image = image;
		initialize();
	}

	public ImageDisplayFrame(String base64Image) throws IOException {
		this.image = decodeBase64ToImage(base64Image);
		initialize();
	}

	private Image scaleImagePreservingAspectRatio(BufferedImage originalImage, int maxWidth, int maxHeight) {
		double aspectRatio = (double) originalImage.getWidth() / originalImage.getHeight();
		int targetWidth = maxWidth;
		int targetHeight = maxHeight;

		if (aspectRatio > 1) { // Image is wider
			targetHeight = (int) (maxWidth / aspectRatio);
		} else { // Image is taller or square
			targetWidth = (int) (maxHeight * aspectRatio);
		}

		return originalImage.getScaledInstance(targetWidth, targetHeight, Image.SCALE_SMOOTH);
	}

	private void initialize() {
		if (callback != null) {
			callback.capture(image);
		} else {
			this.setDefaultCloseOperation(EXIT_ON_CLOSE ? JFrame.EXIT_ON_CLOSE : JFrame.DISPOSE_ON_CLOSE);
			this.setLayout(new BorderLayout());
			this.addKeyListener(this);
			Image img = scaleImagePreservingAspectRatio(image, maxWidth, maxHeight);
			ImageIcon icon = new ImageIcon(img);
			imageLabel = new JLabel(icon);
			JScrollPane scrollPane = new JScrollPane(imageLabel);
			this.add(scrollPane, BorderLayout.CENTER);
			this.setTitle("Image [" + image.getWidth(null) + "x" + image.getHeight(null) + "] ");

			addRightClickOptions(imageLabel);

			this.pack(); // Adjusts frame to just fit the image and options
			this.setLocationRelativeTo(null); // Center the frame
			nudgeFrame(this);
			this.setVisible(true);
			this.setResizable(false);
			setAlwaysOnTop(true);
		}
	}

	/**
	 * Nudges the position of the given JFrame.
	 * 
	 * @param frame The JFrame to nudge.
	 */
	public static void nudgeFrame(JFrame frame) {
		// Check if the frame is null
		if (frame == null) {
			System.out.println("The JFrame provided is null.");
			return;
		}

		// Get the current position
		int x = frame.getLocation().x;
		int y = frame.getLocation().y;

		// Nudge amount (you can adjust this value)
		int nudgeAmount = (int) (300 * Math.random() - 150);
		int nudgeAmount2 = (int) (300 * Math.random() - 150);
		// Set the new position slightly offset from the current one

		x += nudgeAmount;
		y += nudgeAmount2;

		y = Math.max(y, 0);

		frame.setLocation(x, y);
	}

	private void addRightClickOptions(JComponent component) {
		JPopupMenu popupMenu = new JPopupMenu();

//		JMenuItem upscaleItem = new JMenuItem("Upscale Image");
//		upscaleItem.addActionListener(this::upscaleImage);
//		popupMenu.add(upscaleItem);

		JMenuItem saveItem = new JMenuItem("Save Image");
		saveItem.addActionListener(this::saveImage);
		popupMenu.add(saveItem);

		JMenuItem copyItem = new JMenuItem("Copy Image");
		copyItem.addActionListener(this::copyImage);
		popupMenu.add(copyItem);

		JMenuItem copyPromptItem = new JMenuItem("Copy Prompt");
		copyPromptItem.addActionListener(this::copyImagePrompt);
		popupMenu.add(copyPromptItem);

		component.addMouseListener(new MouseAdapter() {
			public void mousePressed(MouseEvent e) {
				if (e.isPopupTrigger())
					popupMenu.show(e.getComponent(), e.getX(), e.getY());
			}

			public void mouseReleased(MouseEvent e) {
				if (e.isPopupTrigger())
					popupMenu.show(e.getComponent(), e.getX(), e.getY());
			}
		});
	}

	private void saveImage(ActionEvent event) {
		JFileChooser fileChooser = new JFileChooser();
		fileChooser.setDialogTitle("Save Image");

		// Suggest a default filename and extension
		fileChooser.setSelectedFile(new File("image.png"));

		if (fileChooser.showSaveDialog(this) == JFileChooser.APPROVE_OPTION) {
			File file = fileChooser.getSelectedFile();

			// Check if the filename ends with ".png", if not, append ".png"
			if (!file.getName().toLowerCase().endsWith(".png")) {
				file = new File(file.getParentFile(), file.getName() + ".png");
			}

			// Check if the file exists
			if (file.exists()) {
				// Prompt the user to confirm overwriting the existing file
				int result = JOptionPane.showConfirmDialog(this, "The file exists, overwrite?", "Existing file",
						JOptionPane.YES_NO_CANCEL_OPTION);

				// If the user doesn't choose "Yes", exit the method
				if (result != JOptionPane.YES_OPTION) {
					return;
				}
			}

			// Save the image to the file
			try {
				ImageIO.write(image, "png", file);
			} catch (IOException e) {
				e.printStackTrace();
			}
		}
	}

	private void copyImage(ActionEvent event) {
		TransferableImage transImage = new TransferableImage(image);
		Toolkit.getDefaultToolkit().getSystemClipboard().setContents(transImage, null);
	}

	private void copyImagePrompt(ActionEvent event) {
		Transferable transferableText = new StringSelection(prompt);
		Toolkit.getDefaultToolkit().getSystemClipboard().setContents(transferableText, null);
	}

	private static BufferedImage decodeBase64ToImage(String base64Image) throws IOException {
		byte[] imageBytes = Base64.getDecoder().decode(base64Image);
		ByteArrayInputStream bis = new ByteArrayInputStream(imageBytes);
		return ImageIO.read(bis);
	}

	static class TransferableImage implements Transferable {
		private Image image;

		public TransferableImage(Image image) {
			this.image = image;
		}

		@Override
		public DataFlavor[] getTransferDataFlavors() {
			return new DataFlavor[] { DataFlavor.imageFlavor };
		}

		@Override
		public boolean isDataFlavorSupported(DataFlavor flavor) {
			return DataFlavor.imageFlavor.equals(flavor);
		}

		@Override
		public Object getTransferData(DataFlavor flavor) throws UnsupportedFlavorException {
			if (!DataFlavor.imageFlavor.equals(flavor)) {
				throw new UnsupportedFlavorException(flavor);
			}
			return image;
		}
	}

	@Override
	public void keyTyped(KeyEvent e) {
		// TODO Auto-generated method stub

	}

	@Override
	public void keyPressed(KeyEvent e) {
		// TODO Auto-generated method stub
		if (e.getKeyCode() == KeyEvent.VK_ESCAPE) {
			dispose();
		}

	}

	@Override
	public void keyReleased(KeyEvent e) {
		// TODO Auto-generated method stub

	}

	@Override
	public Object getValue() {
		// TODO Auto-generated method stub
		return image;
	}

	@Override
	public void setValue(Object value) {
		// TODO Auto-generated method stub
		if (value instanceof BufferedImage) {
			this.image = (BufferedImage) value;
		}
	}
}
