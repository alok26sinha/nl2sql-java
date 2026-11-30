package io.nl2sql.server;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ServerApiTest {
    static HttpServer llm;
    static volatile String nextSql = "SELECT name, qty FROM items ORDER BY qty DESC";
    static ConfigurableApplicationContext app;
    static String base;
    static final HttpClient http = HttpClient.newHttpClient();

    @BeforeAll
    static void start() throws Exception {
        Path dir = Files.createTempDirectory("nl2sql-server-test");
        Path db = dir.resolve("shop.db");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE items (id INTEGER PRIMARY KEY, name TEXT NOT NULL, qty INTEGER NOT NULL)");
            st.execute("INSERT INTO items VALUES (1,'bolt',40),(2,'nut',75),(3,'washer',12)");
        }
        Path uatDb = dir.resolve("uat.db");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + uatDb); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE bins (id INTEGER PRIMARY KEY, code TEXT NOT NULL)");
            st.execute("INSERT INTO bins VALUES (1,'A-01'),(2,'A-02')");
        }
        llm = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        llm.createContext("/", ex -> {
            ex.getRequestBody().readAllBytes();
            String content = "{\\\"sql\\\": \\\"" + nextSql + "\\\", \\\"explanation\\\": \\\"ok\\\", \\\"clarification\\\": null}";
            byte[] b = ("{\"model\":\"mock\",\"choices\":[{\"message\":{\"content\":\"" + content + "\"}}]}").getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        llm.start();
        // Isolate from the developer's NL2SQL_* environment variables and -D options: Spring Boot would bind them.
        SpringApplication spring = new SpringApplication(Nl2SqlServerApplication.class);
        spring.setEnvironment(new StandardEnvironment() {
            @Override
            protected void customizePropertySources(MutablePropertySources sources) {
                // no system properties, no environment variables
            }
        });
        app = spring.run(
                "--spring.config.import=optional:file:./nl2sql-test-none.properties", // ignore a developer nl2sql.properties
                "--server.port=0",
                "--nl2sql.db.type=sqlite",
                "--nl2sql.db.name=" + db,
                "--nl2sql.llm.base-url=http://127.0.0.1:" + llm.getAddress().getPort() + "/v1",
                "--nl2sql.llm.api-key=test",
                "--nl2sql.examples-path=" + dir.resolve("examples.json"),
                "--nl2sql.server.api-key=secret-key",
                // a second, named connection; the top-level nl2sql.db stays the default
                "--nl2sql.connections.uat.name=UAT",
                "--nl2sql.connections.uat.environment=uat",
                "--nl2sql.connections.uat.db.type=sqlite",
                "--nl2sql.connections.uat.db.name=" + uatDb);
        base = "http://127.0.0.1:" + app.getEnvironment().getProperty("local.server.port");
    }

    @AfterAll
    static void stop() {
        if (app != null) app.close();
        if (llm != null) llm.stop(0);
    }

    static HttpResponse<String> call(String method, String path, String body, String key) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (body != null) b.header("Content-Type", "application/json");
        if (key != null) b.header("X-API-Key", key);
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void healthIsOpenButApiNeedsKey() throws Exception {
        assertThat(call("GET", "/health", null, null).statusCode()).isEqualTo(200);
        assertThat(call("GET", "/v1/info", null, null).statusCode()).isEqualTo(401);
        assertThat(call("GET", "/v1/info", null, "wrong").statusCode()).isEqualTo(401);
        HttpResponse<String> info = call("GET", "/v1/info", null, "secret-key");
        assertThat(info.statusCode()).isEqualTo(200);
        assertThat(info.body()).contains("\"database_type\"").contains("shop.db").doesNotContain("nl2sql-server-test");
    }

    @Test
    void askReturnsRows() throws Exception {
        nextSql = "SELECT name, qty FROM items ORDER BY qty DESC";
        HttpResponse<String> r = call("POST", "/v1/ask", "{\"question\": \"stock by item\"}", "secret-key");
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        assertThat(r.body()).contains("\"row_count\":3").contains("\"tables_used\"").contains("nut");
    }

    @Test
    void generateAndSchema() throws Exception {
        nextSql = "SELECT COUNT(*) FROM items";
        HttpResponse<String> g = call("POST", "/v1/generate", "{\"question\": \"how many items\"}", "secret-key");
        assertThat(g.statusCode()).as(g.body()).isEqualTo(200);
        assertThat(g.body()).contains("SELECT COUNT(*) FROM items");
        HttpResponse<String> s = call("GET", "/v1/schema", null, "secret-key");
        assertThat(s.statusCode()).isEqualTo(200);
        assertThat(s.body()).contains("items").contains("qty");
    }

    @Test
    void examplesValidateSql() throws Exception {
        assertThat(call("POST", "/v1/examples", "{\"question\": \"q\", \"sql\": \"SELECT name FROM items\"}", "secret-key").statusCode())
                .isEqualTo(201);
        assertThat(call("POST", "/v1/examples", "{\"question\": \"q\", \"sql\": \"DELETE FROM items\"}", "secret-key").statusCode())
                .isEqualTo(400);
    }

    @Test
    void badRequests() throws Exception {
        assertThat(call("POST", "/v1/ask", "{}", "secret-key").statusCode()).isEqualTo(400);
        assertThat(call("POST", "/v1/ask", "not json", "secret-key").statusCode()).isEqualTo(400);
        assertThat(call("GET", "/v1/ask", null, "secret-key").statusCode()).isEqualTo(405);
        assertThat(call("GET", "/v1/nothing", null, "secret-key").statusCode()).isEqualTo(404);
    }

    @Test
    void environmentMapping() {
        Map<String, String> env = Map.of("NL2SQL_DB_TYPE", "postgres", "NL2SQL_SERVER_PORT", "9000", "UNRELATED", "x");
        Map<String, String> props = EnvironmentMapping.toProperties(env);
        assertThat(props).containsEntry("nl2sql.db.type", "postgres").containsEntry("server.port", "9000").hasSize(2);
        assertThat(EnvironmentMapping.toProperties(Map.of("NL2SQL_DB_SSH_HOST", "bastion", "NL2SQL_DB_SSH_PRIVATE_KEY", "~/.ssh/id")))
                .containsEntry("nl2sql.db.ssh.host", "bastion").containsEntry("nl2sql.db.ssh.private-key", "~/.ssh/id");
    }

    static HttpResponse<String> call(String method, String path, String body, String key, String connectionHeader) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
                .header("X-API-Key", key)
                .header("X-NL2SQL-Connection", connectionHeader);
        if (body != null) b.header("Content-Type", "application/json");
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void namedConnections() throws Exception {
        HttpResponse<String> list = call("GET", "/v1/connections", null, "secret-key");
        assertThat(list.statusCode()).isEqualTo(200);
        assertThat(list.body()).contains("\"default\":null").contains("\"id\":\"uat\"").contains("\"name\":\"UAT\"")
                .contains("\"environment\":\"uat\"");

        // default: the top-level database
        HttpResponse<String> info = call("GET", "/v1/info", null, "secret-key");
        assertThat(info.body()).contains("\"tables\":1").contains("\"connection\":null");
        // by query parameter (id or name) and by header
        HttpResponse<String> uat = call("GET", "/v1/info?connection=UAT", null, "secret-key");
        assertThat(uat.statusCode()).isEqualTo(200);
        assertThat(uat.body()).contains("uat.db").contains("\"id\":\"uat\"");
        assertThat(call("GET", "/v1/schema", null, "secret-key", "uat").body()).contains("bins").doesNotContain("items");
        assertThat(call("GET", "/v1/schema", null, "secret-key").body()).contains("items").doesNotContain("bins");

        String saved = nextSql;
        try {
            nextSql = "SELECT code FROM bins ORDER BY id";
            HttpResponse<String> r = call("POST", "/v1/ask?connection=uat", "{\"question\":\"bin codes\"}", "secret-key");
            assertThat(r.statusCode()).isEqualTo(200);
            assertThat(r.body()).contains("A-01").contains("A-02");
        } finally {
            nextSql = saved;
        }

        HttpResponse<String> unknown = call("GET", "/v1/info?connection=prod", null, "secret-key");
        assertThat(unknown.statusCode()).isEqualTo(404);
        assertThat(unknown.body()).contains("No connection called 'prod'").contains("uat");
    }

    @Test
    void connectionEnvironmentVariables() {
        Map<String, String> props = EnvironmentMapping.toProperties(Map.of(
                "NL2SQL_CONNECTION", "uat",
                "NL2SQL_CONNECTIONS_UAT_NAME", "UAT",
                "NL2SQL_CONNECTIONS_UAT_ENVIRONMENT", "uat",
                "NL2SQL_CONNECTIONS_UAT_DB_HOST", "uat-db",
                "NL2SQL_CONNECTIONS_UAT_DB_SSH_HOST", "bastion",
                "NL2SQL_CONNECTIONS_UAT_DB_SSH_PRIVATE_KEY", "~/.ssh/id",
                "NL2SQL_CONNECTIONS_EU_PROD_DB_TYPE", "postgres"));
        assertThat(props)
                .containsEntry("nl2sql.connection", "uat")
                .containsEntry("nl2sql.connections.uat.name", "UAT")
                .containsEntry("nl2sql.connections.uat.environment", "uat")
                .containsEntry("nl2sql.connections.uat.db.host", "uat-db")
                .containsEntry("nl2sql.connections.uat.db.ssh.host", "bastion")
                .containsEntry("nl2sql.connections.uat.db.ssh.private-key", "~/.ssh/id")
                .containsEntry("nl2sql.connections.eu-prod.db.type", "postgres")
                .hasSize(7);
    }
}
