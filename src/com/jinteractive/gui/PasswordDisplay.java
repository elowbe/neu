package com.jinteractive.gui;

import java.awt.Graphics2D;

import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class PasswordDisplay extends InputDisplay {

	public boolean obscure = true;

	public PasswordDisplay(GraphicsPanel panel, Camera camera, String title, Vector2D position, int minimumColumns,
			int minimumLines) {
		super(panel, camera, title, position, minimumColumns, minimumLines);

	}

	public void drawCharacter(Graphics2D g2d, int i, int j) {
		final int cellW = getFullCellWidth();
		final int cellH = getFullCellHeight();
		float col = i * cellW;
		float line = j * cellH;
		if (!obscure) {
			g2d.drawString(charTableBuffer[i][j] + "", (int) col  - Settings.getLetterSpacing() * 2,
					(int) line + cellH - cellH / 5 + Settings.getLineSpacing());
		} else {
			if (charTableBuffer[i][j] > 0) {
				g2d.drawString("*", (int) col  - Settings.getLetterSpacing() * 2,
						(int) line + cellH - cellH / 5 + Settings.getLineSpacing());
			}

		}
		if (charTableBuffer[i][j] == '\n') {
			// g2d.fillOval((int) col + cellW / 4, (int) line + cellH / 2 - 4, 8, 8);
		}

	}

}
