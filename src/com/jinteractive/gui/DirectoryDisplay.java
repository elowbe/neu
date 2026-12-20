package com.jinteractive.gui;

import java.io.File;
import java.io.FilenameFilter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Stack;

import com.jinteractive.gui.borders.TitledBorder;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class DirectoryDisplay extends OptionsDisplay {
	public File directory;
	private String filterTerm = "";

	public DirectoryDisplay(GraphicsPanel panel, Camera camera, Vector2D position, File directory) throws IOException {
		super(panel, camera, position, "", directory.list());

		focusable = false;
		showCancel = true;
		setDirectory(directory);
		getBorder().setEnabled(false);
		panel.addDisplay(this);
		canScroll = true;
		editable = false;

	}

	public DirectoryDisplay(GraphicsPanel panel, Camera camera, Vector2D position, File directory, int col, int lines)
			throws IOException {
		super(panel, camera, position, col, lines, directory.list());

		focusable = false;
		showCancel = true;
		setDirectory(directory);
		getBorder().setEnabled(false);
		panel.addDisplay(this);
		canScroll = true;
		editable = false;
	}

	public void open(File file) {
		if (callback != null) {
			callback.onSelect(getSelectedRow(), file.getAbsolutePath());
		}
	}

	private int firstIndexOf(String[] a, String term) {
		for (int i = 0; i < a.length; i++) {
			String item = a[i];
			if (item.equals(term)) {
				return i;
			}
		}
		return -1;
	}

	private FilenameFilter nameFilter = new FilenameFilter() {
		public boolean accept(File dir, String name) {
			if (getFilterTerm().contains(",")) {
				String[] extensions = getFilterTerm().split(",");
				for (String ext : extensions) {
					boolean good = name.toLowerCase().endsWith(ext) || (dir.isDirectory() && !name.contains("."));
					if (good) {
						return true;
					}
				}
				return false;
			} else {
				boolean good = name.toLowerCase().endsWith(getFilterTerm())
						|| (dir.isDirectory() && !name.contains("."));
				return good;
			}
		}
	};

	public void setFilterTerm(String filter) {
		filterTerm = filter;
		setDirectory(directory);
	}

	public String getFilterTerm() {
		return filterTerm;
	}

	public void setDirectory(File directory) {
		if (directory.equals(this.directory) == false) {
			scroll = 0;
		}
		this.directory = directory;

		File[] files = directory.listFiles(nameFilter);
		ArrayList<String> nameList = new ArrayList<String>();

		for (int i = 0; i < files.length; i++) {
			File f = files[i];
			if (f.isDirectory()) {
				nameList.add("- " + f.getName());
			}
		}
		for (int i = 0; i < files.length; i++) {
			File f = files[i];
			if (!f.isDirectory()) {
				nameList.add(f.getName());
			}
		}
		Object[] names = nameList.toArray();
		String[] opts = new String[names.length + 1];
		opts[0] = "...";
		for (int i = 0; i < names.length; i++) {
			opts[i + 1] = names[i].toString();
		}

		setOptions(opts);

		setTitle("/" + directory.getName());

	}

	public Object[] getSortedFiles() {
		return options;

	}

	Stack<File> history = new Stack<File>();
	Stack<File> future = new Stack<File>();

	public void onSelect(int selectedRow, String line) {
		focusable = false;
		if (line.startsWith("- ")) {
			line = line.substring(2);
		}
		if (selectedRow == 0) {
			// go up one level
			File parent;
			try {
				parent = directory.getCanonicalFile().getParentFile();
				if (parent.exists()) {
					history.push(directory);
					setDirectory(parent);
					future.clear();
				}
			} catch (IOException e) {
				// TODO Auto-generated catch block
				e.printStackTrace();
			}

		} else {
			File file = new File(directory, line.trim());

			if (file.isDirectory() && selectedRow == getSelectedRow()) {
				history.push(directory);
				setDirectory(file);
				future.clear();

			} else {
				open(file);
			}
		}
	}

	@Override
	public void think(Float delta) {
		super.think(delta);

	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		// super.onScroll(mouse, amount);

	}

	public void setTitle(String title) {
		super.setTitle(title);
		if (getBorder() != null && getBorder() instanceof TitledBorder) {
			TitledBorder titleBorder = (TitledBorder) getBorder();
			titleBorder.setTitle(title);
		}

	}

	public void refresh() {
		setDirectory(directory);
	}
	
	public void back() {
		if (history.size() > 0) {
			future.push(directory);
			File dir = history.pop();
			setDirectory(dir);
			
		}
	}

	public void forward() {
		if (future.size() > 0) {
			history.push(directory);
			File dir = future.pop();
			setDirectory(dir);
			
		}
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		super.onMouseUp(mouse, button);
		if(!isHovered()) return;
		if (button == ButtonType.BACK) {
			back();
		}
		if (button == ButtonType.FORWARD) {
			forward();
		}
	}
}