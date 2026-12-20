package com.loom.comfyui;

import java.util.Map;

public class NodeInfo {
	public String id;
	public String classType;
	public String title;
	public Map<String, InputInfo> inputs;

	NodeInfo(String id, String classType, String title, Map<String, InputInfo> inputs) {
		this.id = id;
		this.classType = classType;
		this.title = title;
		this.inputs = inputs;
	}
}