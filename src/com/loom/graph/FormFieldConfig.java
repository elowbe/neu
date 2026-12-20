package com.loom.graph;

/**
 * Helper class for configuring form fields
 */
public class FormFieldConfig {
	public enum FieldType {
		TEXT, CHECKBOX, SLIDER
	}

	public FormFieldConfig.FieldType type;
	public String label;
	public boolean defaultBool;
	public double min;
	public double max;
	public double defaultNum;

	public static FormFieldConfig text(String label) {
		FormFieldConfig config = new FormFieldConfig();
		config.type = FieldType.TEXT;
		config.label = label;
		return config;
	}

	public static FormFieldConfig checkbox(String label, boolean defaultValue) {
		FormFieldConfig config = new FormFieldConfig();
		config.type = FieldType.CHECKBOX;
		config.label = label;
		config.defaultBool = defaultValue;
		return config;
	}

	public static FormFieldConfig slider(String label, double min, double max, double defaultValue) {
		FormFieldConfig config = new FormFieldConfig();
		config.type = FieldType.SLIDER;
		config.label = label;
		config.min = min;
		config.max = max;
		config.defaultNum = defaultValue;
		return config;
	}
}