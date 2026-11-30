package io.nl2sql.core.config;

/**
 * One named database connection (for example Test, UAT or Prod) under {@code nl2sql.connections.<id>}.
 * Only the database settings (including an SSH tunnel) differ between connections; the LLM, guardrails,
 * summary and knowledge files are shared.
 */
public class ConnectionSettings {
    /** Display name, e.g. "UAT". Defaults to the id. */
    private String name;
    /** dev, test, uat, staging, prod or other: lets callers and screens mark production clearly. */
    private String environment = "other";
    private DatabaseSettings db = new DatabaseSettings();

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getEnvironment() { return environment; }
    public void setEnvironment(String environment) { this.environment = environment; }
    public DatabaseSettings getDb() { return db; }
    public void setDb(DatabaseSettings db) { this.db = db; }
}
