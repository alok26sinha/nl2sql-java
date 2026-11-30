package io.nl2sql.core.config;

import io.nl2sql.core.ConfigurationException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** All settings for one nl2sql engine. Bound from {@code nl2sql.*} properties or {@code NL2SQL_*} variables. */
public class Nl2SqlSettings {
    private DatabaseSettings db = new DatabaseSettings();
    private LlmSettings llm = new LlmSettings();
    private GuardrailSettings guardrails = new GuardrailSettings();
    private SummarySettings summary = new SummarySettings();
    /** Semantic layer JSON (table/column descriptions, synonyms, glossary). Same format as the Python version. */
    private String semanticsPath;
    /** Verified question/SQL examples JSON. Same format as the Python version. */
    private String examplesPath;
    /** Extra rules appended to the system prompt. */
    private String extraInstructions;
    /**
     * Named connections, e.g. {@code nl2sql.connections.uat.db.host=...}: one per environment (Test, UAT, Prod...).
     * Each has its own database (and SSH tunnel) settings; everything else is shared.
     */
    private Map<String, ConnectionSettings> connections = new LinkedHashMap<>();
    /** The connection used when a caller does not name one (id or name). Empty: see {@link #defaultConnection()}. */
    private String connection;

    /** Allowed values of {@link ConnectionSettings#getEnvironment()}. */
    public static final List<String> ENVIRONMENTS = List.of("dev", "test", "uat", "staging", "prod", "other");

    public DatabaseSettings getDb() { return db; }
    public void setDb(DatabaseSettings db) { this.db = db; }
    public LlmSettings getLlm() { return llm; }
    public void setLlm(LlmSettings llm) { this.llm = llm; }
    public GuardrailSettings getGuardrails() { return guardrails; }
    public void setGuardrails(GuardrailSettings guardrails) { this.guardrails = guardrails; }
    public SummarySettings getSummary() { return summary; }
    public void setSummary(SummarySettings summary) { this.summary = summary; }
    public String getSemanticsPath() { return semanticsPath; }
    public void setSemanticsPath(String semanticsPath) { this.semanticsPath = semanticsPath; }
    public String getExamplesPath() { return examplesPath; }
    public void setExamplesPath(String examplesPath) { this.examplesPath = examplesPath; }
    public String getExtraInstructions() { return extraInstructions; }
    public void setExtraInstructions(String extraInstructions) { this.extraInstructions = extraInstructions; }
    public Map<String, ConnectionSettings> getConnections() { return connections; }
    public void setConnections(Map<String, ConnectionSettings> connections) {
        this.connections = connections == null ? new LinkedHashMap<>() : connections;
    }
    public String getConnection() { return connection; }
    public void setConnection(String connection) { this.connection = connection; }

    /** The id of a named connection, looked up by id or display name (case-insensitive); null if there is none. */
    public String findConnection(String idOrName) {
        if (idOrName == null || idOrName.isBlank()) return null;
        String want = idOrName.strip();
        if (connections.containsKey(want)) return want;
        for (Map.Entry<String, ConnectionSettings> e : connections.entrySet()) {
            String name = e.getValue() == null ? null : e.getValue().getName();
            if (e.getKey().equalsIgnoreCase(want) || (name != null && name.strip().equalsIgnoreCase(want))) return e.getKey();
        }
        return null;
    }

    /**
     * The connection used when none is named: {@code nl2sql.connection} if set; otherwise null (the top-level
     * {@code nl2sql.db.*} settings) when those are configured; otherwise the first named connection.
     */
    public String defaultConnection() {
        if (connection != null && !connection.isBlank()) {
            String id = findConnection(connection);
            if (id == null) {
                throw new ConfigurationException("nl2sql.connection is '" + connection + "', but no connection by that "
                        + "name is configured. Configured: " + (connections.isEmpty() ? "none" : String.join(", ", connections.keySet())));
            }
            return id;
        }
        boolean topLevel = db != null && ((db.getType() != null && !db.getType().isBlank())
                || (db.getUrl() != null && !db.getUrl().isBlank()));
        if (topLevel || connections.isEmpty()) return null;
        return connections.keySet().iterator().next();
    }

    /** Display name of a connection id (the id itself when no name is set). */
    public String connectionName(String id) {
        ConnectionSettings c = id == null ? null : connections.get(id);
        return c != null && c.getName() != null && !c.getName().isBlank() ? c.getName().strip() : id;
    }

    /** Environment of a connection id (dev, test, uat, staging, prod or other). */
    public String connectionEnvironment(String id) {
        ConnectionSettings c = id == null ? null : connections.get(id);
        String env = c == null || c.getEnvironment() == null ? "other" : c.getEnvironment().strip().toLowerCase(Locale.ROOT);
        return env.isEmpty() ? "other" : env;
    }

    /**
     * These settings with the database of the named connection ({@code null} = the top-level {@code nl2sql.db.*}).
     * The LLM, guardrails, summary and knowledge-file settings are shared, not copied.
     */
    public Nl2SqlSettings forConnection(String id) {
        if (id == null) return this;
        ConnectionSettings c = connections.get(id);
        if (c == null) throw new ConfigurationException("No connection '" + id + "' is configured");
        Nl2SqlSettings s = new Nl2SqlSettings();
        s.setDb(c.getDb() == null ? new DatabaseSettings() : c.getDb());
        s.setLlm(llm);
        s.setGuardrails(guardrails);
        s.setSummary(summary);
        s.setSemanticsPath(semanticsPath);
        s.setExamplesPath(examplesPath);
        s.setExtraInstructions(extraInstructions);
        s.setConnections(connections);
        s.setConnection(id);
        return s;
    }
}
