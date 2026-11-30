package io.nl2sql.core;

import io.nl2sql.core.config.Nl2SqlSettings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * One engine per named connection (Test, UAT, Prod, ...), created on first use and reused. Thread-safe.
 *
 * <pre>{@code
 * try (Nl2SqlEngines engines = Nl2SqlEngines.create(settings)) {
 *     engines.engine("uat").ask("How many orders are open?", List.of());
 *     engines.engine().ask(...);   // the default connection (nl2sql.connection)
 * }
 * }</pre>
 */
public final class Nl2SqlEngines implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(Nl2SqlEngines.class);
    private static final String TOP_LEVEL = "\u0000default"; // map key for the top-level nl2sql.db.* settings

    /** A connection as callers see it: no hosts or credentials. */
    public record ConnectionInfo(String id, String name, String environment, boolean isDefault) {
    }

    private final Nl2SqlSettings settings;
    private final Function<Nl2SqlSettings, Nl2SqlEngine> factory;
    private final String defaultId;
    private final Map<String, Nl2SqlEngine> engines = new ConcurrentHashMap<>();

    public static Nl2SqlEngines create(Nl2SqlSettings settings) {
        return new Nl2SqlEngines(settings, Nl2SqlEngine::create);
    }

    /** {@code factory} builds the engine for one connection's settings (for tests, or a custom LLM provider). */
    public Nl2SqlEngines(Nl2SqlSettings settings, Function<Nl2SqlSettings, Nl2SqlEngine> factory) {
        this.settings = settings;
        this.factory = factory;
        settings.getConnections().forEach((id, c) -> {
            String env = settings.connectionEnvironment(id);
            if (!Nl2SqlSettings.ENVIRONMENTS.contains(env)) {
                throw new ConfigurationException("nl2sql.connections." + id + ".environment is '" + env
                        + "'; use one of " + String.join(", ", Nl2SqlSettings.ENVIRONMENTS));
            }
        });
        this.defaultId = settings.defaultConnection();
    }

    /** The engine of the default connection. */
    public Nl2SqlEngine engine() {
        return engine(null);
    }

    /** The engine of a connection given by id or name; null or blank = the default connection. */
    public Nl2SqlEngine engine(String connection) {
        String id = resolve(connection);
        return engines.computeIfAbsent(id == null ? TOP_LEVEL : id, k -> {
            log.info("nl2sql: opening connection {}", id == null ? "(default)" : id);
            return factory.apply(settings.forConnection(id));
        });
    }

    /** Connection id for a caller's id or name (null = the top-level settings); unknown names are an error. */
    public String resolve(String connection) {
        if (connection == null || connection.isBlank()) return defaultId;
        String id = settings.findConnection(connection);
        if (id == null) {
            throw new UnknownConnectionException("No connection called '" + connection.strip() + "'. Configured: "
                    + (settings.getConnections().isEmpty() ? "none" : String.join(", ", settings.getConnections().keySet())));
        }
        return id;
    }

    /** The configured connections, in configuration order. Empty when only {@code nl2sql.db.*} is used. */
    public List<ConnectionInfo> connections() {
        List<ConnectionInfo> out = new ArrayList<>();
        for (String id : settings.getConnections().keySet()) {
            out.add(new ConnectionInfo(id, settings.connectionName(id), settings.connectionEnvironment(id), id.equals(defaultId)));
        }
        return out;
    }

    /** The connection a caller's id or name resolves to; null for the top-level {@code nl2sql.db.*} settings. */
    public ConnectionInfo info(String connection) {
        String id = resolve(connection);
        return id == null ? null
                : new ConnectionInfo(id, settings.connectionName(id), settings.connectionEnvironment(id), id.equals(defaultId));
    }

    /** Id of the default connection; null when it is the top-level {@code nl2sql.db.*} settings. */
    public String defaultConnection() {
        return defaultId;
    }

    @Override
    public void close() {
        for (Nl2SqlEngine e : engines.values()) {
            try {
                e.close();
            } catch (RuntimeException ex) {
                log.warn("nl2sql: closing a connection failed: {}", ex.getMessage());
            }
        }
        engines.clear();
    }
}
