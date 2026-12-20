package com.jinteractive.gui;

import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;

public class ProgressBarDisplay extends SliderDisplay {
	public String status;

	public ProgressBarDisplay(GraphicsPanel panel, Camera camera, Box bounds) {
		super(panel, camera, bounds, 0);
		// TODO Auto-generated constructor stub
		hoverable = false;
		selectable = false;
		movable = false;
	}

	@Override
	public String getValueText() {
		// TODO Auto-generated method stub
		return  status != null  ?  status : "";
	}
}
