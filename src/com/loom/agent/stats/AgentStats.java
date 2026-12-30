package com.loom.agent.stats;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import com.jinteractive.main.AppDirs;

/**
 * Local, content-free daily counters. Open per operation so a moved data directory
 * takes effect immediately. Writers run on inference and MCP threads, never the UI.
 */
public final class AgentStats {
	private AgentStats() {}

	public record Model(String name, long input, long cached, long written, long generated, Double cost) {}
	public record Calls(Source source, long count, long errors, long millis) {}

	/** MCP servers and .neu agent tools are counted separately. Neu’s internal tools have no source. */
	public enum Kind { SERVER, TOOL }

	public record Source(Kind kind, String id, String name, String filename) {
		public static Source server(String name) {
			return new Source(Kind.SERVER, name, name, "");
		}

		// Configured server names cannot contain a colon. Keep historical custom servers distinct.
		public static Source builtInServer(String name) {
			return new Source(Kind.SERVER, "builtin:" + name, name, "");
		}

		public boolean isBuiltInServer() {
			return kind == Kind.SERVER && id.startsWith("builtin:");
		}

		public static Source tool(String id, String name, String filename) {
			return new Source(Kind.TOOL, id, name, filename);
		}
	}

	public record Limit(String provider, String profile, String window, Double remaining, String status,
			long reset, long observed) {}
	public record Snapshot(List<Model> models, List<Calls> servers, List<Calls> tools, List<Limit> limits) {}

	private static volatile boolean dropped;
	public static boolean missedWrites() { return dropped; }

	private static Connection open() throws SQLException {
		Path file = AppDirs.file("agent-stats.sqlite").toPath();
		Connection db = DriverManager.getConnection("jdbc:sqlite:" + file.toAbsolutePath());
		try (var sql = db.createStatement()) {
			sql.execute("PRAGMA busy_timeout=500");
			sql.execute("""
					CREATE TABLE IF NOT EXISTS models (
					    day TEXT, model TEXT, input INTEGER, cached INTEGER, written INTEGER,
					    generated INTEGER, cost REAL, PRIMARY KEY(day, model))""");
			sql.execute("""
					CREATE TABLE IF NOT EXISTS user_calls (
					    day TEXT, kind TEXT, source_id TEXT, name TEXT, filename TEXT,
					    calls INTEGER, errors INTEGER, millis INTEGER, PRIMARY KEY(day, kind, source_id))""");
			sql.execute("""
					CREATE TABLE IF NOT EXISTS limits_latest (
					    provider TEXT, profile TEXT, window TEXT, remaining REAL, status TEXT,
					    reset INTEGER, observed INTEGER, PRIMARY KEY(provider, profile, window))""");
			return db;
		} catch (SQLException ex) {
			db.close();
			throw ex;
		}
	}

	private static synchronized void write(String query, Object... args) {
		if (!AppDirs.isInitialized()) return;
		try (var db = open(); var sql = db.prepareStatement(query)) {
			for (int i = 0; i < args.length; i++) sql.setObject(i + 1, args[i]);
			sql.executeUpdate();
		} catch (SQLException | RuntimeException | LinkageError failure) {
			// A locked or unwritable database must never abort a tool call or a model turn.
			dropped = true;
		}
	}

	/** Input includes all reads and writes. Output includes any reasoning tokens. */
	public static void tokens(String model, long input, long cached, long written, long longWrites, long generated) {
		recordTokens(model, input, cached, written, longWrites, generated, null);
	}

	/** Some routers report the actual request cost, including their choice of upstream model. */
	public static void reportedTokens(String model, long input, long cached, long generated, double dollars) {
		recordTokens(model, input, cached, 0, 0, generated, Double.isFinite(dollars) && dollars >= 0 ? dollars : null);
	}

	private static void recordTokens(String model, long input, long cached, long written, long longWrites,
			long generated, Double cost) {
		if (input < 0 || generated < 0 || (input == 0 && generated == 0)) return;
		cached = Math.clamp(cached, 0L, input);
		written = Math.clamp(written, 0L, input - cached);
		longWrites = Math.clamp(longWrites, 0L, written);
		var rates = ModelRates.forModel(model);
		if (cost == null && rates != null) cost = rates.dollars(input, cached, written, longWrites, generated);
		write("""
				INSERT INTO models VALUES(?,?,?,?,?,?,?) ON CONFLICT(day,model) DO UPDATE SET
				input=input+excluded.input, cached=cached+excluded.cached, written=written+excluded.written,
				generated=generated+excluded.generated, cost=cost+excluded.cost""",
				LocalDate.now().toString(), model, input, cached, written, generated, cost);
	}

	public static void call(Source source, boolean failed, long millis) {
		write("""
				INSERT INTO user_calls VALUES(?,?,?,?,?,?,?,?) ON CONFLICT(day,kind,source_id) DO UPDATE SET
				name=excluded.name, filename=excluded.filename, calls=calls+1,
				errors=errors+excluded.errors, millis=millis+excluded.millis""",
				LocalDate.now().toString(), source.kind.name(), source.id, source.name, source.filename,
				1, failed ? 1 : 0, millis);
	}

	private static final String SAVE_LIMIT = """
			INSERT INTO limits_latest VALUES(?,?,?,?,?,?,?) ON CONFLICT(provider,profile,window)
			DO UPDATE SET remaining=excluded.remaining, status=excluded.status, reset=excluded.reset,
			observed=excluded.observed WHERE excluded.observed >= observed""";

	static void limit(Limit l) {
		write(SAVE_LIMIT, l.provider, l.profile, l.window, l.remaining, l.status, l.reset, l.observed);
	}

	/** A successful account query supersedes obsolete windows for this profile only. */
	static synchronized void replaceLimits(List<Limit> limits) throws SQLException {
		var account = limits.getFirst();
		try (var db = open(); var remove = db.prepareStatement(
				"DELETE FROM limits_latest WHERE provider=? AND profile=? AND observed<=?");
				var save = db.prepareStatement(SAVE_LIMIT)) {
			db.setAutoCommit(false);
			remove.setString(1, account.provider);
			remove.setString(2, account.profile);
			remove.setLong(3, account.observed);
			remove.executeUpdate();
			for (var l : limits) {
				save.setString(1, l.provider);
				save.setString(2, l.profile);
				save.setString(3, l.window);
				save.setObject(4, l.remaining);
				save.setString(5, l.status);
				save.setLong(6, l.reset);
				save.setLong(7, l.observed);
				save.addBatch();
			}
			save.executeBatch();
			db.commit();
		}
	}

	public static Snapshot read(int days) throws SQLException {
		return read(days, List.of());
	}

	public static synchronized Snapshot read(int days, List<Source> configured) throws SQLException {
		String since = days <= 0 ? "" : LocalDate.now().minusDays(days - 1L).toString();
		var models = new ArrayList<Model>();
		var limits = new ArrayList<Limit>();
		try (var db = open()) {
			db.setAutoCommit(false);
			try (var sql = db.prepareStatement("""
					SELECT model, sum(input), sum(cached), sum(written), sum(generated),
					CASE WHEN count(cost)=count(*) THEN sum(cost) END FROM models
					WHERE day>=? GROUP BY model ORDER BY sum(generated) DESC, model""")) {
				sql.setString(1, since);
				try (var rows = sql.executeQuery()) {
					while (rows.next()) models.add(new Model(rows.getString(1), rows.getLong(2), rows.getLong(3),
							rows.getLong(4), rows.getLong(5), rows.getObject(6) == null ? null : rows.getDouble(6)));
				}
			}
			try (var sql = db.createStatement(); var rows = sql.executeQuery(
					"SELECT * FROM limits_latest ORDER BY provider, window, profile")) {
				while (rows.next()) limits.add(new Limit(rows.getString(1), rows.getString(2), rows.getString(3),
						rows.getObject(4) == null ? null : rows.getDouble(4), rows.getString(5), rows.getLong(6), rows.getLong(7)));
			}
			return new Snapshot(List.copyOf(models), calls(db, since, Kind.SERVER, configured),
					calls(db, since, Kind.TOOL, configured), List.copyOf(limits));
		}
	}

	private static List<Calls> calls(Connection db, String since, Kind kind, List<Source> configured) throws SQLException {
		var result = new LinkedHashMap<String, Calls>();
		// SQLite selects name and filename from the row with max(day). A rename keeps the tool's history.
		try (var sql = db.prepareStatement("""
				SELECT source_id, name, filename, sum(calls), sum(errors), sum(millis), max(day)
				FROM user_calls WHERE day>=? AND kind=? GROUP BY source_id ORDER BY sum(calls) DESC, name""")) {
			sql.setString(1, since);
			sql.setString(2, kind.name());
			try (var rows = sql.executeQuery()) {
				while (rows.next()) {
					var source = new Source(kind, rows.getString(1), rows.getString(2), rows.getString(3));
					result.put(source.id, new Calls(source, rows.getLong(4), rows.getLong(5), rows.getLong(6)));
				}
			}
		}
		// Show unused entries too. Prefer their current labels over the names at the time of the last call.
		for (var source : configured) {
			if (source.kind != kind) continue;
			var previous = result.get(source.id);
			result.put(source.id, previous == null ? new Calls(source, 0, 0, 0)
					: new Calls(source, previous.count, previous.errors, previous.millis));
		}
		return List.copyOf(result.values());
	}
}
