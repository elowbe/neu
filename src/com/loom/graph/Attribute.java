package com.loom.graph;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.json.JSONObject;

import com.loom.NumberConverter;
import com.jinteractive.media.Video;
import com.loom.WildcardStringProcessor;

public class Attribute {
	private static final Object NULL_VALUE = new Object();
	private volatile Object value, lastValue;
	private final Map<Object, Object> routedValues = new ConcurrentHashMap<>();
	private final Map<Object, Object> routedLastValues = new ConcurrentHashMap<>();
	private IOState ioState; // INPUT or OUTPUT
	public String label;
	public String options;
	private String optionSource;
	private Class<?> type;
	private volatile JSONObject connectedObj = new JSONObject().put("nodeID", 0).put("label", "");
	public boolean required;
	public Node parent;

	public Attribute(Node parent, Class<?> type, String label, IOState ioState, boolean required) {
		this.ioState = ioState;
		this.type = type;
		this.label = label;
		this.required = required;
		this.parent = parent;
	}

	public Attribute(Node parent, Class<?> type, String label, IOState ioState, boolean required, Object defaultValue) {
		this.ioState = ioState;
		this.type = type;
		this.label = label;
		this.required = required;
		this.parent = parent;
		setValue(defaultValue);
	}

	/**
	 * Limits this input's inline editor to the supplied choices without changing
	 * its declared value type or terminal type. Neu renders input attributes with
	 * choices as a dropdown; a connected terminal still takes precedence through
	 * {@link #getValue()}.
	 * <p>
	 * This method returns the attribute so node constructors can configure it
	 * inline:
	 *
	 * <pre>{@code
	 * addAttribute(new Attribute(this, String.class, "aspectRatio", IOState.INPUT, true, "1:1")
	 *         .setOptions("1:1", "16:9", "9:16"));
	 * }</pre>
	 */
	public Attribute setOptions(Object... optionValues) {
		return setOptions(optionValues == null ? Collections.emptyList() : Arrays.asList(optionValues));
	}

	/** Sets dropdown choices from any iterable collection. */
	public Attribute setOptions(Iterable<?> optionValues) {
		StringBuilder encoded = new StringBuilder();
		if (optionValues != null) {
			for (Object option : optionValues) {
				if (option == null || option == JSONObject.NULL) {
					continue;
				}
				if (encoded.length() > 0) {
					encoded.append('\n');
				}
				encoded.append(option);
			}
		}
		options = encoded.toString();
		return this;
	}

	/** Returns the currently declared inline choices. */
	public List<String> getOptions() {
		if (!hasOptions()) {
			return Collections.emptyList();
		}
		return Collections.unmodifiableList(Arrays.asList(options.split("\\R", -1)));
	}

	/** Returns whether this attribute should use a dropdown inline editor. */
	public boolean hasOptions() {
		return options != null && !options.isBlank();
	}

	/**
	 * Sets an optional dynamic source for this attribute's choices. The cached
	 * {@link #options} remain available for immediate rendering, while consumers
	 * such as Neu's terminal shortcut can preserve the dynamic source when cloning
	 * the input (for example {@code #{loras}}).
	 */
	public Attribute setOptionSource(String optionSource) {
		this.optionSource = optionSource == null || optionSource.isBlank() ? null : optionSource.trim();
		return this;
	}

	public String getOptionSource() {
		return optionSource;
	}

	/**
	 * Converts a dropdown's textual selection back to this attribute's declared
	 * runtime type. This matters for numeric and boolean choice inputs, whose UI
	 * labels are strings but whose node values must remain typed.
	 */
	@SuppressWarnings({ "unchecked", "rawtypes" })
	public Object coerceOptionValue(Object selectedValue) {
		if (selectedValue == null || selectedValue == JSONObject.NULL || type == null
				|| type.isInstance(selectedValue)) {
			return selectedValue == JSONObject.NULL ? null : selectedValue;
		}
		String text = String.valueOf(selectedValue);
		try {
			if (type == String.class) return text;
			if (type == Integer.class || type == int.class) return Integer.valueOf(text);
			if (type == Long.class || type == long.class) return Long.valueOf(text);
			if (type == Double.class || type == double.class) return Double.valueOf(text);
			if (type == Float.class || type == float.class) return Float.valueOf(text);
			if (type == Short.class || type == short.class) return Short.valueOf(text);
			if (type == Byte.class || type == byte.class) return Byte.valueOf(text);
			if (type == BigDecimal.class) return new BigDecimal(text);
			if (type == BigInteger.class) return new BigInteger(text);
			if (type == Boolean.class || type == boolean.class) return Boolean.valueOf(text);
			if (type == Number.class) {
				if (text.matches("[-+]?\\d+")) {
					return Long.valueOf(text);
				}
				return Double.valueOf(text);
			}
			if (type.isEnum()) {
				for (Object constant : type.getEnumConstants()) {
					if (String.valueOf(constant).equalsIgnoreCase(text)) {
						return Enum.valueOf((Class<? extends Enum>) type, ((Enum) constant).name());
					}
				}
			}
		} catch (RuntimeException ignored) {
			// Keep the original value so custom value types remain backwards compatible.
		}
		return selectedValue;
	}

	boolean wasChanged() {
		
			boolean changed = getValue() != null && ( getLastValue() == null || getLastValue().equals(getValue()) == false);

			return changed;
		
	}

	public Class<?> getType() {
		return type;
	}

	/**
	 * Changes the declared runtime type without replacing this attribute. Keeping
	 * the same object preserves its connection identity while an editor rebuilds.
	 */
	public void setType(Class<?> type) {
		this.type = type == null ? Object.class : type;
	}

	@Deprecated
	public Object getValue() {
		Object route = parent.getExecutionRoute();
		Attribute source = isInput() ? getConnected() : null;
		if (source != null) {
			return com.loom.ProjectResources.resolveInput(this, source.getValueForRoute(route));
		}
		Object value = convertStoredValue(getLocalValueForRoute(route));
		// Path inputs written as res/... reach the project's resources folder wherever the graph runs.
		return isInput() ? com.loom.ProjectResources.resolveInput(this, value) : value;
	}

	private Object getValueForRoute(Object route) {
		if (!routedValues.isEmpty() && (route == null || !routedValues.containsKey(route))) {
			// Once an output carries routed data, a consumer may only see the value
			// explicitly labeled for its own route. Falling back to the latest plain
			// value here would leak another request into a sibling branch.
			return null;
		}
		return convertStoredValue(getLocalValueForRoute(route));
	}

	private Object getLocalValueForRoute(Object route) {
		if (route != null && routedValues.containsKey(route)) {
			return decodeNull(routedValues.get(route));
		}
		return value;
	}

	private Object convertStoredValue(Object storedValue) {
		if (storedValue instanceof Number) {
			if (type.equals(Integer.class)) {
				return NumberConverter.toInteger((Number) storedValue);
			} else if (type.equals(Double.class)) {
				return NumberConverter.toDouble((Number) storedValue);
			}
		}
		return storedValue;
	}

	public void reset() {
		Object route = parent.getExecutionRoute();
		if (route != null && Node.isScopedReset()) {
			routedLastValues.remove(route);
			if (isOutput()) {
				// An explicit routed null prevents stale plain or sibling-route output
				// values from making downstream nodes ready before this route runs.
				routedValues.put(route, NULL_VALUE);
			} else {
				routedValues.remove(route);
			}
			return;
		}
		lastValue = value = null;
		routedValues.clear();
		routedLastValues.clear();
	}

	public void setValue(Object value2) {
		setValueForRoute(parent.getExecutionRoute(), value2);
	}

	/** Stores a value under an explicit execution-route label. */
	public void setValueForRoute(Object route, Object value2) {
		Object coercedValue = hasOptions() ? coerceOptionValue(value2) : value2;
		if (route == null) {
			this.value = coercedValue;
		} else {
			routedValues.put(route, encodeNull(coercedValue));
		}
		if (coercedValue instanceof Video) {
			parent.getGraph().addVideo((Video) coercedValue);
		}
	}

	private static Object encodeNull(Object candidate) {
		return candidate == null ? NULL_VALUE : candidate;
	}

	private static Object decodeNull(Object candidate) {
		return candidate == NULL_VALUE ? null : candidate;
	}

	public boolean isInput() {
		return ioState.equals(IOState.INPUT);
	}

	public boolean isOutput() {
		return ioState.equals(IOState.OUTPUT);
	}

	public void connect(Attribute partner) {

		if (isInput()) {
			if (partner.isOutput()) {
				connectedObj = new JSONObject().put("nodeID", partner.parent.getID()).put("label", partner.label);
			}
		} else {
			if (partner.isInput()) {
				partner.connect(this);
			}
		}
	}

	public void disconnect() {
		if (isInput()) {
			disconnect(getConnected());
		} else {
			ArrayList<Attribute> connected = parent.getGraph().getAllConnected(this);
			for (Attribute a : connected) {
				a.disconnect();
			}
		}
	}

	public void disconnect(Attribute partner) {
		connectedObj = new JSONObject().put("nodeID", 0).put("label", "");
	}

	public Attribute getConnected() {
		JSONObject link = connectedObj;
		String name = link.optString("label");
		if (name.isEmpty() || !link.has("nodeID")) {
			return null;
		}
		Node source = parent.getGraph().findNode(link.getInt("nodeID"));
		return source == null ? null : source.getAttribute(name);
	}

	public JSONObject toJSON() {
		JSONObject obj = new JSONObject();
		obj.put("label", label);
		obj.put("type", type.getName());
		if (isInput()) {
			obj.put("ioState", "input");
			// if (getConnected() != null) {
			obj.put("connected", connectedObj);
			/// }
		} else {
			obj.put("ioState", "output");
		}
		obj.put("required", required);
		if (options != null) {
			obj.put("options", options);
			// System.out.println("saving options:" + options);
		}
		if (optionSource != null) {
			obj.put("optionSource", optionSource);
		}
		return obj;
	}

	void setConnected(JSONObject obj) {
		this.connectedObj = obj;
	}

	public static Attribute fromJSON(Node node, JSONObject obj) {
		String label = obj.getString("label");
		Class<?> type = Object.class;
		try {
			type = LegacyTypeNames.forName(obj.getString("type"));
		} catch (ClassNotFoundException e) {
			// A null type surfaces much later as an NPE in toJSON, which gives no hint
			// about the real cause, so say plainly which type failed to resolve.
			System.err.println("Attribute '" + label + "' references unknown type '" + obj.getString("type")
					+ "'; add an alias in LegacyTypeNames if the class was moved or renamed.");
		}
		IOState ioState = obj.getString("ioState").equals("input") ? IOState.INPUT : IOState.OUTPUT;
		boolean required = obj.getBoolean("required");
		Attribute attribute = new Attribute(node, type, label, ioState, required);
		if (obj.has("connected")) {
			JSONObject connectedObj = obj.getJSONObject("connected");
			attribute.setConnected(connectedObj);
		}
		if (obj.has("options")) {
			attribute.options = obj.getString("options");
		}
		if (obj.has("optionSource")) {
			attribute.setOptionSource(obj.optString("optionSource", null));
		}
		return attribute;
	}

	public Object getLastValue() {
		Object route = parent.getExecutionRoute();
		if (route != null && routedLastValues.containsKey(route)) {
			return decodeNull(routedLastValues.get(route));
		}
		return lastValue;
	}

	public void setLastValue(Object lastValue) {
		Object route = parent.getExecutionRoute();
		if (route == null) {
			this.lastValue = lastValue;
		} else {
			routedLastValues.put(route, encodeNull(lastValue));
		}
	}
}
