package com.jinteractive.gui;

import java.awt.Color;
import java.io.File;
import java.io.IOException;

import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class FileExplorerDisplay extends Column {
	public DirectoryDisplay directoryDisplay;
	public File directory;
	public Callback confirmCallback;

	public FileExplorerDisplay(GraphicsPanel panel, Camera camera, String title, Vector2D position, File directory) {
		super(panel, camera, title, position);
		this.directory = directory;
		movable = true;
		try {
			construct();
		} catch (IOException e) {
			e.printStackTrace();
		}
	}

	public ButtonDisplay confirmButton; // set callback
	public InputDisplay pathInput, selectedFileInput;
	public 	ButtonDisplay cancelButton;
	
	public void construct() throws IOException {
		add(new SpaceDisplay(graphicsPanel, getCamera(),new Box(0,0,16,16)));
		directoryDisplay = new DirectoryDisplay(graphicsPanel, getCamera(), new Vector2D(), directory, 30, 12) {
			@Override
			public void onSelect(int selectedRow, String line) {
				super.onSelect(selectedRow, line);
				try {
					pathInput.setText(this.directory.getCanonicalPath());
				} catch (IOException e) {
					// TODO Auto-generated catch block
					e.printStackTrace();
				}
				if (selectedRow > 0) {
					if(line.startsWith("-")) {
						line = line.substring(1).trim();
					}
					selectedFileInput.setText(line.trim());
				}
				selectRow(-1);
			}
			
			@Override
			public void back() {
				super.back();
				try {
					pathInput.setText(this.directory.getCanonicalPath());
				} catch (IOException e) {
					// TODO Auto-generated catch block
					e.printStackTrace();
				}
			}
			
			@Override
			public void forward() {
				super.forward();
				try {
					pathInput.setText(this.directory.getCanonicalPath());
				} catch (IOException e) {
					// TODO Auto-generated catch block
					e.printStackTrace();
				}
			}
		};
		directoryDisplay.dynamic = false;
		directoryDisplay.showCancel = false;
		directoryDisplay.setDirectory(directory);
		directoryDisplay.movable = false;
		directoryDisplay.getBorder("outline").setEnabled(true);
		Row row = new Row(graphicsPanel, getCamera());
		row.getBorder("outline").set(0, 5);
		pathInput = new InputDisplay(graphicsPanel, getCamera(), "path", new Vector2D(), 30, 1) {
			@Override
			public void newLine() {
				super.newLine();
				File file = new File(getText());
				if (file.exists()) {
					if (file.isDirectory()) {
						directoryDisplay.setDirectory(file);
					} else {
						File parentDirectory = file.getParentFile();
						if (parentDirectory.exists() && parentDirectory.isDirectory()) {
							directoryDisplay.setDirectory(parentDirectory);

						}
					}
				}

			}
			
			
		};
		pathInput.legalCharacters = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789 /\\.:-_$";
		pathInput.dynamic = true;
		pathInput.setText(directory.getCanonicalPath());
		pathInput.movable = false;

		row.add(pathInput);

		add(row);

		row = new Row(graphicsPanel, getCamera());
		row.getBorder("outline").set(0,5);
		row.add(directoryDisplay);
		add(row);

		row = new Row(graphicsPanel, getCamera());

		row.getBorder("outline").set(0, 5);
		selectedFileInput = new InputDisplay(graphicsPanel, getCamera(), "", new Vector2D(), 30, 1) {
			@Override
			public void newLine() {
				super.newLine();
				if (confirmButton.callback != null) {
					confirmButton.callback.action();
				}
			}
		};
		selectedFileInput.legalCharacters = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789 /\\.:-_$";
		selectedFileInput.dynamic = true;
		selectedFileInput.setText("");
		selectedFileInput.movable = false;

		row.add(selectedFileInput);
		add(row);

		confirmButton = new ButtonDisplay(graphicsPanel, getCamera(), "Confirm", new Color(23,92,66), new Vector2D());
		row = new Row(graphicsPanel, getCamera());
		row.getBorder("outline").set(0, 5);
		add(row);
		Display self = this;
		 cancelButton = new ButtonDisplay(graphicsPanel, getCamera(), "Cancel",  new Color(60,60,60),
				new Vector2D()) {
			@Override
			public void action() {
				super.action();
				self.visible = false;
			}
		};
		row.add(cancelButton);
		row.add(confirmButton);
		add(row);
		add(new SpaceDisplay(graphicsPanel, getCamera(), new Box(0,0,10,16)));
	}

	@Override
	public void think(Float delta) {
		super.think(delta);
		try {
			if (confirmCallback != null) {
				confirmButton.callback = confirmCallback;
			}
			if (isHovered()) {
				graphicsPanel.cameras.get(0).canPan = false;
			}
			if (pathInput != null && directoryDisplay != null && directoryDisplay.columns() != pathInput.columns()) {
				directoryDisplay.setTables(pathInput.columns(), directoryDisplay.lines());
			}
			if (pathInput != null && selectedFileInput.columns() != pathInput.columns()) {
				selectedFileInput.minimumColumns = pathInput.columns();
				selectedFileInput.setTables(pathInput.columns(), selectedFileInput.lines());
			}
			directory = directoryDisplay.directory;
		} catch (NullPointerException e) {
		}
	}

	public void refresh() {
		try {
			pathInput.setText(directory.getCanonicalPath());
		} catch (IOException e) {
			e.printStackTrace();
			pathInput.setText(directory.getAbsolutePath());
		}
		directoryDisplay.setDirectory(directory);
	}

	public File getSelectedFile() {
		String fileName = selectedFileInput.getText().trim();
		if (fileName.startsWith("-") || fileName.length() == 0) {
			// directory
			// fileName = fileName.substring(1).trim();
			return null;
		}
		File file = new File(directoryDisplay.directory, fileName);
		return file;
	}
}