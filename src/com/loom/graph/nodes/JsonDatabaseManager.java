package com.loom.graph.nodes;

import com.jinteractive.main.AppDirs;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Simple JSON database manager with per-label databases persisted under .databases directory.
 * Each database has a single JSON schema and an array of entries. Every entry gets a unique
 * id and addedAt timestamp. This is an in-memory store backed by disk for persistence.
 */
public class JsonDatabaseManager {

	private static final JsonDatabaseManager INSTANCE = new JsonDatabaseManager();

	public static JsonDatabaseManager getInstance() {
 		return INSTANCE;
 	}

	private final Map<String, Database> labelToDatabase;
 	private final File databasesDir;
 	private final File backupDir;

 	private JsonDatabaseManager() {
 		this.labelToDatabase = new ConcurrentHashMap<>();
 		this.databasesDir = AppDirs.dir(".databases");
 		if (!databasesDir.exists()) {
 			//noinspection ResultOfMethodCallIgnored
 			databasesDir.mkdirs();
 		}
 		this.backupDir = AppDirs.dir(".databases_backup");
 		if (!backupDir.exists()) {
 			//noinspection ResultOfMethodCallIgnored
 			backupDir.mkdirs();
 		}
 	}

	public synchronized Database initDatabase(String label, Object schemaInput) throws IOException {
		return initDatabase(label, schemaInput, false, false);
	}

	public synchronized Database initDatabase(String label, Object schemaInput, boolean override) throws IOException {
		return initDatabase(label, schemaInput, override, false);
	}

	public synchronized Database initDatabase(String label, Object schemaInput, boolean override, boolean backup) throws IOException {
		if (label == null || label.trim().isEmpty()) {
			throw new IllegalArgumentException("Database label cannot be null or empty");
		}

		// If override is true, backup (if requested) and remove existing database
		if (override) {
			if (backup) {
				backupAndRemoveDatabase(label);
			} else {
				removeDatabase(label);
			}
		} else {
			Database existing = labelToDatabase.get(label);
			if (existing != null) {
				return existing;
			}

			File dbFile = getDatabaseFile(label);
			if (dbFile.exists()) {
				Database loaded = loadFromFile(dbFile);
				labelToDatabase.put(label, loaded);
				return loaded;
			}
		}

		if (schemaInput == null) {
			throw new IllegalArgumentException("Schema must be provided when creating a new database");
		}
		JSONObject schema = toJSONObject(schemaInput);
		validateSchemaFormat(schema);

		Database created = new Database(label, schema, new JSONArray());
		labelToDatabase.put(label, created);
		saveToFile(created);
		return created;
	}

	public synchronized void removeDatabase(String label) throws IOException {
		if (label == null || label.trim().isEmpty()) {
			throw new IllegalArgumentException("Database label cannot be null or empty");
		}
		// Remove from memory
		labelToDatabase.remove(label);
		// Delete file if it exists
		File dbFile = getDatabaseFile(label);
		if (dbFile.exists()) {
			if (!dbFile.delete()) {
				throw new IOException("Failed to delete database file: " + dbFile.getAbsolutePath());
			}
		}
	}

	private synchronized void backupAndRemoveDatabase(String label) throws IOException {
		if (label == null || label.trim().isEmpty()) {
			throw new IllegalArgumentException("Database label cannot be null or empty");
		}
		
		File dbFile = getDatabaseFile(label);
		if (dbFile.exists()) {
			// Create backup filename with timestamp
			String timestamp = DateTimeFormatter.ISO_INSTANT.format(Instant.now()).replace(":", "-");
			String backupFileName = label + "_" + timestamp + ".json";
			File backupFile = new File(backupDir, backupFileName);
			
			// Copy file to backup location
			try (FileInputStream fis = new FileInputStream(dbFile);
				 FileOutputStream fos = new FileOutputStream(backupFile);
				 FileChannel source = fis.getChannel();
				 FileChannel destination = fos.getChannel()) {
				destination.transferFrom(source, 0, source.size());
			}
		}
		
		// Remove from memory and delete original file
		removeDatabase(label);
	}

 	public Database getDatabase(String label) throws IOException {
 		if (label == null || label.trim().isEmpty()) {
 			throw new IllegalArgumentException("Database label cannot be null or empty");
 		}
 		Database db = labelToDatabase.get(label);
 		if (db != null) return db;
 		File dbFile = getDatabaseFile(label);
 		if (dbFile.exists()) {
 			Database loaded = loadFromFile(dbFile);
 			labelToDatabase.put(label, loaded);
 			return loaded;
 		}
 		throw new IllegalStateException("Database not initialized: " + label);
 	}

	public synchronized String add(String label, Object objectInput) throws IOException {
		Database db = getDatabase(label);
		JSONObject object = toJSONObject(objectInput);
		
		// Validate before any modification - ensures database remains unchanged on error
		validateObjectAgainstSchema(db.schema, object);
		validateUniqueConstraints(db, object, null);

		// Only proceed if validation passes - database is not modified until this point
		JSONObject toStore = deepCopy(object);
		String id = UUID.randomUUID().toString();
		String addedAt = DateTimeFormatter.ISO_INSTANT.format(Instant.now());
		toStore.put("id", id);
		toStore.put("addedAt", addedAt);

		synchronized (db) {
			db.entries.put(toStore);
		}
		saveToFile(db);
		return id;
	}

 	public synchronized JSONObject getById(String label, String id) throws IOException {
 		Database db = getDatabase(label);
 		JSONObject found = null;
 		synchronized (db) {
 			for (int i = 0; i < db.entries.length(); i++) {
 				JSONObject obj = db.entries.getJSONObject(i);
 				if (id.equals(obj.optString("id"))) {
 					found = deepCopy(obj);
 					break;
 				}
 			}
 		}
 		return found;
 	}

	public synchronized boolean update(String label, String id, Object objectInput) throws IOException {
		Database db = getDatabase(label);
		JSONObject object = toJSONObject(objectInput);
		// preserve id and addedAt
		JSONObject existing = getById(label, id);
		if (existing == null) return false;
		JSONObject merged = deepCopy(object);
		merged.put("id", existing.getString("id"));
		merged.put("addedAt", existing.getString("addedAt"));

		validateObjectAgainstSchema(db.schema, merged);
		validateUniqueConstraints(db, merged, id);

		boolean replaced = false;
		synchronized (db) {
			for (int i = 0; i < db.entries.length(); i++) {
				JSONObject obj = db.entries.getJSONObject(i);
				if (id.equals(obj.optString("id"))) {
					db.entries.put(i, merged);
					replaced = true;
					break;
				}
			}
		}
		if (replaced) saveToFile(db);
		return replaced;
	}

 	public synchronized boolean delete(String label, String id) throws IOException {
 		Database db = getDatabase(label);
 		boolean removed = false;
 		synchronized (db) {
 			JSONArray newEntries = new JSONArray();
 			for (int i = 0; i < db.entries.length(); i++) {
 				JSONObject obj = db.entries.getJSONObject(i);
 				if (!id.equals(obj.optString("id"))) {
 					newEntries.put(obj);
 				} else {
 					removed = true;
 				}
 			}
 			db.entries = newEntries;
 		}
 		if (removed) saveToFile(db);
 		return removed;
 	}

 	public synchronized int clear(String label) throws IOException {
 		Database db = getDatabase(label);
 		int count;
 		synchronized (db) {
 			count = db.entries.length();
 			db.entries = new JSONArray();
 		}
 		saveToFile(db);
 		return count;
 	}

 	public JSONArray list(String label) throws IOException {
 		Database db = getDatabase(label);
 		JSONArray out = new JSONArray();
 		synchronized (db) {
 			for (int i = 0; i < db.entries.length(); i++) {
 				out.put(deepCopy(db.entries.getJSONObject(i)));
 			}
 		}
 		return out;
 	}

 	public JSONArray queryEquals(String label, String key, Object value) throws IOException {
 		Database db = getDatabase(label);
 		JSONArray out = new JSONArray();
 		synchronized (db) {
 			for (int i = 0; i < db.entries.length(); i++) {
 				JSONObject obj = db.entries.getJSONObject(i);
 				if (!obj.has(key)) continue;
 				Object candidate = obj.get(key);
 				if (valuesEqual(candidate, value)) {
 					out.put(deepCopy(obj));
 				}
 			}
 		}
 		return out;
 	}

 	private boolean valuesEqual(Object a, Object b) {
 		if (a == null && b == null) return true;
 		if (a == null || b == null) return false;
 		if (a instanceof Number && b instanceof Number) {
 			return ((Number) a).doubleValue() == ((Number) b).doubleValue();
 		}
 		return a.equals(b) || a.toString().equals(b.toString());
 	}

 	private File getDatabaseFile(String label) {
 		return new File(databasesDir, label + ".json");
 	}

 	private void saveToFile(Database db) throws IOException {
 		File file = getDatabaseFile(db.label);
 		JSONObject wrapper = new JSONObject();
 		wrapper.put("label", db.label);
 		wrapper.put("schema", db.schema);
 		wrapper.put("entries", db.entries);

 		try (BufferedWriter bw = new BufferedWriter(new FileWriter(file, StandardCharsets.UTF_8))) {
 			bw.write(wrapper.toString(2));
 		}
 	}

 	private Database loadFromFile(File file) throws IOException {
 		StringBuilder sb = new StringBuilder();
 		try (BufferedReader br = new BufferedReader(new FileReader(file, StandardCharsets.UTF_8))) {
 			String line;
 			while ((line = br.readLine()) != null) {
 				sb.append(line).append('\n');
 			}
 		}
 		JSONObject wrapper = new JSONObject(sb.toString());
 		String label = wrapper.getString("label");
 		JSONObject schema = wrapper.getJSONObject("schema");
 		JSONArray entries = wrapper.optJSONArray("entries");
 		if (entries == null) entries = new JSONArray();
 		// validate stored entries against schema to be safe
 		for (int i = 0; i < entries.length(); i++) {
 			JSONObject obj = entries.getJSONObject(i);
 			validateObjectAgainstSchema(schema, obj);
 		}
 		return new Database(label, schema, entries);
 	}

 	private JSONObject toJSONObject(Object input) {
 		if (input instanceof JSONObject) {
 			return (JSONObject) input;
 		} else if (input instanceof String) {
 			return new JSONObject((String) input);
 		} else {
 			throw new IllegalArgumentException("Expected JSONObject or JSON string; got: " + (input == null ? "null" : input.getClass().getName()));
 		}
 	}

 	private JSONObject deepCopy(JSONObject original) {
 		return new JSONObject(original.toString());
 	}

	private void validateSchemaFormat(JSONObject schema) {
		String type = schema.optString("type", "");
		if (!"object".equals(type)) {
			throw new IllegalArgumentException("Schema 'type' must be 'object'");
		}
		// properties is optional but if present must be an object
		if (schema.has("properties") && !(schema.get("properties") instanceof JSONObject)) {
			throw new IllegalArgumentException("Schema 'properties' must be an object if present");
		}
		if (schema.has("required") && !(schema.get("required") instanceof JSONArray)) {
			throw new IllegalArgumentException("Schema 'required' must be an array if present");
		}
		if (schema.has("unique") && !(schema.get("unique") instanceof JSONArray)) {
			throw new IllegalArgumentException("Schema 'unique' must be an array if present");
		}
		// Validate that unique fields exist in properties
		JSONArray unique = schema.optJSONArray("unique");
		if (unique != null) {
			JSONObject properties = schema.optJSONObject("properties");
			if (properties == null) {
				throw new IllegalArgumentException("Schema 'unique' fields must exist in 'properties'");
			}
			for (int i = 0; i < unique.length(); i++) {
				String uniqueKey = unique.getString(i);
				if (!properties.has(uniqueKey)) {
					throw new IllegalArgumentException("Unique field '" + uniqueKey + "' must exist in 'properties'");
				}
			}
		}
	}

 	private void validateObjectAgainstSchema(JSONObject schema, JSONObject object) {
 		// required
 		JSONArray required = schema.optJSONArray("required");
 		if (required != null) {
 			for (int i = 0; i < required.length(); i++) {
 				String key = required.getString(i);
 				if (!object.has(key)) {
 					throw new IllegalArgumentException("Missing required field: " + key);
 				}
 			}
 		}

 		JSONObject properties = schema.optJSONObject("properties");
 		if (properties == null) return; // nothing more to validate

 		Iterator<String> keys = properties.keys();
 		while (keys.hasNext()) {
 			String key = keys.next();
 			if (!object.has(key)) continue; // optional
 			Object value = object.get(key);
 			JSONObject propSchema = properties.getJSONObject(key);
 			String expectedType = propSchema.optString("type", "");

 			switch (expectedType) {
 				case "string":
 					if (!(value instanceof String)) {
 						throw typeError(key, "string", value);
 					}
 					break;
 				case "number":
 					if (!(value instanceof Number)) {
 						throw typeError(key, "number", value);
 					}
 					break;
 				case "integer":
 					if (!(value instanceof Integer || value instanceof Long)) {
 						throw typeError(key, "integer", value);
 					}
 					break;
 				case "boolean":
 					if (!(value instanceof Boolean)) {
 						throw typeError(key, "boolean", value);
 					}
 					break;
 				case "array":
 					if (!(value instanceof JSONArray)) {
 						throw typeError(key, "array", value);
 					}
 					JSONObject items = propSchema.optJSONObject("items");
 					if (items != null) {
 						String itemType = items.optString("type", "");
 						JSONArray array = (JSONArray) value;
 						for (int i = 0; i < array.length(); i++) {
 							Object v = array.get(i);
 							switch (itemType) {
 								case "string":
 									if (!(v instanceof String)) throw typeError(key + "[" + i + "]", "string", v);
 									break;
 								case "number":
 									if (!(v instanceof Number)) throw typeError(key + "[" + i + "]", "number", v);
 									break;
 								case "integer":
 									if (!(v instanceof Integer || v instanceof Long)) throw typeError(key + "[" + i + "]", "integer", v);
 									break;
 								case "boolean":
 									if (!(v instanceof Boolean)) throw typeError(key + "[" + i + "]", "boolean", v);
 									break;
 								default:
 									// unsupported item type -> don't validate further
 									break;
 							}
 						}
 					}
 					break;
 				case "object":
 					if (!(value instanceof JSONObject)) {
 						throw typeError(key, "object", value);
 					}
 					break;
 				default:
 					// unsupported type -> skip validation
 					break;
 			}
 		}
 	}

	private IllegalArgumentException typeError(String key, String expected, Object actual) {
		return new IllegalArgumentException("Field '" + key + "' expected type '" + expected + "' but got '" + (actual == null ? "null" : actual.getClass().getSimpleName()) + "'");
	}

	private void validateUniqueConstraints(Database db, JSONObject object, String excludeId) {
		JSONArray unique = db.schema.optJSONArray("unique");
		if (unique == null) return; // no unique constraints

		synchronized (db) {
			for (int i = 0; i < unique.length(); i++) {
				String uniqueKey = unique.getString(i);
				if (!object.has(uniqueKey)) continue; // skip if field not present

				Object value = object.get(uniqueKey);
				// Check for duplicates in existing entries
				for (int j = 0; j < db.entries.length(); j++) {
					JSONObject existing = db.entries.getJSONObject(j);
					String existingId = existing.optString("id");
					// Skip the entry being updated
					if (excludeId != null && excludeId.equals(existingId)) {
						continue;
					}
					// Check if this entry has the same value for the unique key
					if (existing.has(uniqueKey) && valuesEqual(existing.get(uniqueKey), value)) {
						String valueStr = value != null ? value.toString() : "null";
						throw new IllegalArgumentException("Duplicate value found: field '" + uniqueKey + "' with value '" + valueStr + "' already exists in the database. The database was not modified.");
					}
				}
			}
		}
	}

 	public static class Database {
 		public final String label;
 		public final JSONObject schema;
 		public JSONArray entries;

 		public Database(String label, JSONObject schema, JSONArray entries) {
 			this.label = label;
 			this.schema = schema;
 			this.entries = entries == null ? new JSONArray() : entries;
 		}
 	}
}


