package com.loom.comfyui;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class InputInfo {
	public Object value;
	public Class<?> javaType;
	public String name;
	public List<Object> options;
	public String optionSource;

	InputInfo(String name, Object value, Class<?> javaType) {
		this.value = value;
		this.javaType = javaType;
		this.name = name;
		this.options = Collections.emptyList();
		this.optionSource = null;
	}

	void setOptions(List<Object> values) {
		this.options = values == null || values.isEmpty()
				? Collections.emptyList()
				: Collections.unmodifiableList(new ArrayList<>(values));
	}

	@Override
	public String toString() {
		return "Value: " + value + ", Type: " + javaType + ", Options: " + options;
	}
}
