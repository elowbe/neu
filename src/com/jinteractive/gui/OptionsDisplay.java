package com.jinteractive.gui;

import java.awt.Graphics2D;
import java.awt.event.KeyEvent;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.jinteractive.gui.borders.TitledBorder;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Env;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class OptionsDisplay extends InputDisplay {
	private static final long serialVersionUID = 1L;
	private String title;
	public Object[] options;
	public boolean showCancel;
	public int entries = -1;
	public boolean hideOnClick = false;
	public boolean canScroll = false;
	public OptionCallback callback;
	public boolean scrubbable;
	private Object value;

	public OptionsDisplay(GraphicsPanel panel, Camera camera, Vector2D position, String title, Object[] options) {
		super(panel, camera, title, position, Math.max(title.length(), getLongestOption(options)), options.length);
		getBorder().destroy();
		setBorder(new TitledBorder("outline", title, this, defaultColor, true, 3, 10, 10, 10, 10));
		this.setTitle(title);
		setOptions(options);
		if (options != null && options.length > 0) {
			value = options[0];
		}
	}

	public OptionsDisplay(GraphicsPanel panel, Camera camera, Vector2D position, String title, int columns, int lines,
			Object[] options) {
		super(panel, camera, title, position, Math.max(title.length(), columns), lines);
		setOptions(options);
		getBorder().destroy();
		setBorder(new TitledBorder("outline", title, this, defaultColor, true, 3, 10, 10, 10, 10));
		this.setTitle(title);
		if (options != null && options.length > 0) {
			value = options[0];
		}

	}

	public OptionsDisplay(GraphicsPanel panel, Camera camera, Vector2D position, int columns, int lines,
			Object[] options) {
		super(panel, camera, "", position, columns, lines);
		init();
		setOptions(options);
		title = "";
		if (options != null && options.length > 0) {
			value = options[0];
		}

	}

	private void init() {

		editable = false;
		selectable = false;
		focusable = true;
		hoverable = true;
		showMouseCursor = false;
	}

	public void setOptions() {
		setOptions(options);
	}

	private static final Pattern ENV_VAR_PATTERN = Pattern.compile("\\$\\{([^}]+)\\}");

	private static final Pattern VAR_PATTERN = Pattern.compile("\\$\\{([^}]+)\\}");

	private static String resolveEnvVars(String pathWithEnvVars) {
		if (pathWithEnvVars == null || !pathWithEnvVars.contains("$")) {
			return pathWithEnvVars;
		}

		Pattern pattern = Pattern.compile("\\$\\{([^}]+)}");
		Matcher matcher = pattern.matcher(pathWithEnvVars);
		StringBuffer result = new StringBuffer();

		while (matcher.find()) {
			String envVar = matcher.group(1);
			String envValue = Env.get(envVar).replace("\\", "/");
			matcher.appendReplacement(result, envValue != null ? envValue : matcher.group());
		}
		matcher.appendTail(result);
		return result.toString();
	}

	public static String replaceEnvVars(String input) {
	    if (input == null) return null;
	    
//	    Map<String, String> env = System.getenv();
//	    String results = input + "";
//	    
//	    // Replace environment variables
//	    for (Map.Entry<String, String> entry : env.entrySet()) {
//	        results = results.replace("${" + entry.getKey() + "}", entry.getValue());
//	    }
//	    
//	    // Replace system properties
////	    for (String propName : System.getProperties().stringPropertyNames()) {
////	        String propValue = System.getProperty(propName);
////	        if (propValue != null) {
////	            results = results.replace("${" + propName + "}", propValue);
////	        }
////	    }
//	    
	    
	    return  resolveEnvVars(input) ;
	}

	public static String detectStringType(String input) {
		if (isValidURL(input)) {
			return "URL";
		} else if (isValidFilePath(input)) {
			return "File";
		} else {
			return "Regular String";
		}
	}

	private static boolean isValidURL(String input) {
		try {
			URI uri = URI.create(input);
			return uri.getHost() != null && ("http".equalsIgnoreCase(uri.getScheme())
					|| "https".equalsIgnoreCase(uri.getScheme()));
		} catch (IllegalArgumentException e) {
			return false;
		}
	}

	private static boolean isValidFilePath(String input) {
		try {
		Path path = Paths.get(input);
		return Files.exists(path) && Files.isRegularFile(path);
		}catch(Exception e) {
			return false;
		}
	}

	private static final class OptionsClient {
		static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1))
				.followRedirects(HttpClient.Redirect.NORMAL).build();
	}

	public static String get(String url) throws IOException, InterruptedException {
		HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(2)).build();
		HttpResponse<String> response = OptionsClient.HTTP.send(request,
				HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		if (response.statusCode() / 100 != 2) {
			throw new IOException("Options request returned HTTP " + response.statusCode());
		}
		return response.body();
	}

	long lastTime = -1;

	public void setOptions(Object[] options) {

		if (options == null)
			return;
		if (options.length > 0) {

			if (this instanceof DirectoryDisplay == false) {
				String text = replaceEnvVars(options[0].toString()).replace("\\", "/");
				try {
					switch (detectStringType(text)) {
					case "URL":

						options = get(text).split("\n");
						break;
					default:
						File checkDir = new File(text);
						if (checkDir.exists() && checkDir.isDirectory()) {
							options = checkDir.listFiles(file -> file.isFile());
						}
						break;
					}
				} catch (Exception e) {
					e.printStackTrace();
				}
			}
		}

		this.options = options;
		int longest = 0;
		if (options.length > 0) {
			int row = 0;

			String combinedText = "";
			int maxRows = Math.min(options.length, lines());
			if(dynamic) {
				maxRows = options.length;
			}
			if (entries > 0) {
				maxRows = entries;
			}
			scroll = Math.max(0, Math.min(scroll, options.length - maxRows));

			for (int i = 0; i < maxRows; i++) {
				if (i + scroll < options.length) {
					Object option = options[i + scroll];

					String line = option instanceof File ? ((File) option).getName() : option.toString().trim();
					try {
						File file = new File(line);
					} catch (Exception e) {

					}
					longest = Math.max(longest, line.length());
					combinedText += line + "\n";

				}
			}
			
			
			if (showCancel) {
				this.setText(combinedText + "\ncancel");
			} else {
				this.setText(combinedText);
				// this.setText(getText().substring(0, getText().length()));
			}

		}

	}

	@Override
	public Object getValue() {
		if (value == null && options != null && options.length > 0) {
			value = options[0];
		}
		if (value != null) {
			File fobj = new File(value.toString());
			if (fobj.exists()) {
				return fobj.getName();
			}
		}
		return value;
	}

	public void think(Float delta) {
		super.think(delta);

		hoverCursor = graphicsPanel.getHand();
		int[] mouse = inCell(getCamera().getWorldMouse());
		clearInvertTable();

		if (isHovered() && isEnabled()) {
			setTooptip();
			highlightRow(mouse[1]);
			if (canScroll) {
				graphicsPanel.cameras.get(0).canZoom = false;
			}

		}
		int selectedRow = getSelectedRow();
		if (selectedRow >= 0 && selectedRow - scroll >= 0 && (selectedRow - scroll < lines())) {
			highlightRow(selectedRow - scroll);
		}
		if (!isEnabled()) {
			for (int line = 0; line < lines(); line++) {
				tempColorRow(line, 0x444444);
			}
		}

	}

	@Override
	public void draw(Graphics2D g2d) {
		super.draw(g2d);

	}

	public void setTooptip() {
		if (options == null)
			return;
		int[] mouse = inCell(getCamera().getWorldMouse());
		if (mouse[1] + scroll < options.length) {
			tooltip = options[mouse[1] + scroll].toString();
		}
		if (tooltip.length() <= columns()) {
			tooltip = "";
			// tooltipTimer = 0;
		}
	}

	private static int getLongestOption(Object[] options) {
		int maxOptionLength = 0;
		if (options == null)
			return 0;
		for (int j = 0; j < options.length; j++) {
			int lineLength = options[j].toString().length();
			maxOptionLength = Math.max(lineLength, maxOptionLength);
		}
		return maxOptionLength;
	}

	public void onSelect(int selectedRow, String line) {

		if (callback != null) {
			callback.onSelect(selectedRow, line);
		}

	}

	public void keyPressed(KeyEvent e) {
		int key = e.getKeyCode();
		if (scrubbable) {
			if (key == KeyEvent.VK_UP) {
				selectRow(getSelectedRow() - 1);
				if (getSelectedRow() < 0) {
					selectRow(0);
				}
			} else if (key == KeyEvent.VK_DOWN) {
				selectRow(getSelectedRow() + 1);
				if (getSelectedRow() >= lines()) {
					selectRow(lines() - 1);
				}
			} else if (key == KeyEvent.VK_ENTER) {
				onSelect(getSelectedRow(), getLineText(getSelectedRow()));
			}
		}
	}

	public boolean skip;

	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (skip) {
			skip = false;
			return;
		}
		super.onMouseDown(mouse, button);
		if (!isHovered() && hideOnClick) {
			if (getTether() != null) {
				hidden = true;
			} else {
				visible = false;
			}
		}

	}

	public void onMouseUp(Vector2D mouse, ButtonType button) {
		super.onMouseUp(mouse, button);

		if (isHovered() && button == ButtonType.LEFT && visible && isEnabled()) {
			int[] mousec = inCell(getCamera().getWorldMouse());
			int selectedRow = clamp(0, mousec[1], lines() - 1) + scroll;
			String newvalue = getLineText(selectedRow).trim();
			onSelect(selectedRow, newvalue);
			setValue(getLineText(selectedRow).trim());
		}
	}

	@Override
	public void scroll(Vector2D mouse, int amount) {
		// super.scroll(mouse, amount);
		if (isHovered() && canScroll && isEnabled()) {
			scroll -= amount;
			setOptions(options);
		}
	}

	public int getSelectedRow() {
		if (options == null)
			return -1;
		for (int i = 0; i < options.length; i++) {
			if (options[i].equals(value)) {
				return i;
			}
		}
		return -1; // value not found
	}

	public void selectRow(int selectedRow) {
		if (selectedRow < 0) {
			setValue("");
		} else if (options.length > 0) {
			setValue(options[selectedRow]);
		}
	}

	public void setValue(Object string) {
		this.value = string;
	}

	public String getSelectedRowText() {
		return value.toString();
	}

	public String getLineText(int row) {
		return options[row].toString();
	}

	@Override
	public void rightClickMenuRequest() {
	}

	public String getTitle() {
		return title;
	}

	public void setTitle(String title) {
		this.title = title;
		if (getBorder() instanceof TitledBorder) {
			TitledBorder border = (TitledBorder) getBorder();
			border.setTitle(title);
		}
	}

}
