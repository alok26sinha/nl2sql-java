package io.nl2sql.core;

import io.nl2sql.core.config.ConnectionSettings;
import io.nl2sql.core.config.Nl2SqlSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NamedConnectionsTest {
    @TempDir
    Path dir;

    private Path db(String file, String table) throws Exception {
        Path p = dir.resolve(file);
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + p); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS " + table + " (id INTEGER PRIMARY KEY, label TEXT)");
            st.execute("INSERT OR IGNORE INTO " + table + " VALUES (1, 'a'), (2, 'b')");
        }
        return p;
    }

    private static ConnectionSettings conn(String name, String env, Path file) {
        ConnectionSettings c = new ConnectionSettings();
        c.setName(name);
        c.setEnvironment(env);
        c.getDb().setType("sqlite");
        c.getDb().setName(file.toString());
        return c;
    }

    private Nl2SqlSettings settings() throws Exception {
        Nl2SqlSettings s = new Nl2SqlSettings();
        s.setExamplesPath(dir.resolve("examples.json").toString());
        s.getConnections().put("test", conn("Test", "test", db("test.db", "test_orders")));
        s.getConnections().put("uat", conn("UAT", "uat", db("uat.db", "uat_orders")));
        s.getConnections().put("prod", conn("Production", "prod", db("prod.db", "prod_orders")));
        return s;
    }

    @Test
    void eachConnectionHasItsOwnDatabase() throws Exception {
        List<Nl2SqlSettings> built = new ArrayList<>();
        try (Nl2SqlEngines engines = new Nl2SqlEngines(settings(), s -> {
            built.add(s);
            return Nl2SqlEngine.create(s, new ScriptedLlm());
        })) {
            // no nl2sql.connection and no top-level nl2sql.db: the first connection is the default
            assertThat(engines.defaultConnection()).isEqualTo("test");
            assertThat(engines.engine().catalog().tables()).containsOnlyKeys("test_orders");
            assertThat(engines.engine("uat").catalog().tables()).containsOnlyKeys("uat_orders");
            // by display name, case-insensitive
            assertThat(engines.engine("production").catalog().tables()).containsOnlyKeys("prod_orders");
            // engines are reused, not reopened
            assertThat(engines.engine("UAT")).isSameAs(engines.engine("uat"));
            assertThat(built).hasSize(3);
            assertThat(engines.connections()).extracting(Nl2SqlEngines.ConnectionInfo::id).containsExactly("test", "uat", "prod");
            assertThat(engines.info("prod")).isEqualTo(new Nl2SqlEngines.ConnectionInfo("prod", "Production", "prod", false));
            assertThat(engines.info(null).isDefault()).isTrue();
        }
    }

    @Test
    void nl2sqlConnectionPicksTheDefault() throws Exception {
        Nl2SqlSettings s = settings();
        s.setConnection("UAT");
        try (Nl2SqlEngines engines = new Nl2SqlEngines(s, x -> Nl2SqlEngine.create(x, new ScriptedLlm()))) {
            assertThat(engines.defaultConnection()).isEqualTo("uat");
            assertThat(engines.engine().catalog().tables()).containsOnlyKeys("uat_orders");
        }
        s.setConnection("staging");
        assertThatThrownBy(() -> new Nl2SqlEngines(s, x -> null))
                .isInstanceOf(ConfigurationException.class).hasMessageContaining("test, uat, prod");
    }

    @Test
    void topLevelDatabaseStaysTheDefault() throws Exception {
        Nl2SqlSettings s = settings();
        s.getDb().setType("sqlite");
        s.getDb().setName(db("main.db", "main_orders").toString());
        try (Nl2SqlEngines engines = new Nl2SqlEngines(s, x -> Nl2SqlEngine.create(x, new ScriptedLlm()))) {
            assertThat(engines.defaultConnection()).isNull();
            assertThat(engines.engine().catalog().tables()).containsOnlyKeys("main_orders");
            assertThat(engines.info(null)).isNull();
            assertThat(engines.engine("test").catalog().tables()).containsOnlyKeys("test_orders");
        }
    }

    @Test
    void unknownConnectionsAndEnvironmentsAreRejected() throws Exception {
        try (Nl2SqlEngines engines = new Nl2SqlEngines(settings(), x -> Nl2SqlEngine.create(x, new ScriptedLlm()))) {
            assertThatThrownBy(() -> engines.engine("qa"))
                    .isInstanceOf(UnknownConnectionException.class).hasMessageContaining("Configured: test, uat, prod");
        }
        Nl2SqlSettings s = settings();
        s.getConnections().get("uat").setEnvironment("preprod");
        assertThatThrownBy(() -> new Nl2SqlEngines(s, x -> null))
                .isInstanceOf(ConfigurationException.class).hasMessageContaining("preprod");
    }

    @Test
    void sharedSettingsAreKept() throws Exception {
        Nl2SqlSettings s = settings();
        s.getLlm().setModel("my-model");
        Nl2SqlSettings uat = s.forConnection("uat");
        assertThat(uat.getLlm()).isSameAs(s.getLlm());
        assertThat(uat.getGuardrails()).isSameAs(s.getGuardrails());
        assertThat(uat.getDb()).isSameAs(s.getConnections().get("uat").getDb());
        assertThat(s.forConnection(null)).isSameAs(s);
    }
}
