package com.neoloom.gui;

import java.awt.Font;
import java.io.File;

import com.jinteractive.gui.Row;
import com.jinteractive.gui.SpaceDisplay;
import com.jinteractive.main.GraphicsPanel;

public class FileExplorerDialog extends NeoDialogDisplay {
	NeoTextInputDisplay dirPathInput, fileNameInput;
	NeoDirectoryExplorer dirFileList;
	private File selectedFile;

	public FileExplorerDialog(GraphicsPanel panel, String title, File dir, String action) {
		super(panel, title, new String[] { "cancel", action });
		dirPathInput = new NeoTextInputDisplay(panel, "dir", 100);

		// and 1 row
		dirPathInput.setText(dir.getAbsolutePath());
		dirPathInput.callback = (text) -> {
			File file = new File(text);

			if (file.exists()) {
				if (file.isDirectory()) {
					dirFileList.currentDirectory = file;
				} else {
					dirFileList.currentDirectory = file.getParentFile();

				}
				dirFileList.updateFileList();

			}
		};
		addHeaderChild(dirPathInput);

		dirFileList = new NeoDirectoryExplorer(panel, dir.getAbsolutePath(), 15);
		dirFileList.callback = (option) -> {
			// set selected file
			File file = new File(option);

			if (file.isDirectory()) {
				dirPathInput.setText(file.getAbsolutePath());

			} else {
				fileNameInput.setText(file.getName());
				if (file.equals(selectedFile)) {
					if (callback != null) {
						callback.act(action);
					}
				}
			}
			selectedFile = file;
		};
		addContentChild(SpaceDisplay.create(this, 1, 1));
		addContentChild(Row.wrap(dirFileList));
		addContentChild(SpaceDisplay.create(this, 1, 15));

		fileNameInput = new NeoTextInputDisplay(panel, "name", 100);
		fileNameInput.callback = text -> {
			File file = getSelectedFile();
			if (file.isDirectory()) {
				setDirectory(file);
			} else {
				if (callback != null) {
					callback.act(action);
				}
			}
		};
		addFooterChild(fileNameInput);
	}

	@Override
	public void show() {
		// TODO Auto-generated method stub
		fileNameInput.takeFocus();
		dirFileList.updateFileList();
		graphicsPanel.bringToFront(this);
		super.show();

	}

	public File getSelectedFile() {
		return new File(dirFileList.currentDirectory, fileNameInput.text);
	}

	public void setDirectory(File dir) {
		dirFileList.setDirectory(dir);
	}

	public void clearFileNameInput() {
		fileNameInput.text = "";
	}

	@Override
	public void think(Float delta) {
		// TODO Auto-generated method stub
		super.think(delta);
		dirFileList.minWidth = dirPathInput.bounds.size.x;
		if (dirPathInput.isFocused() == false) {
			dirPathInput.setText(dirFileList.currentDirectory.getAbsolutePath());
		}
		contentColumn.minimumHeight = dirFileList.bounds.getHeight() + 50	;
	}

}
