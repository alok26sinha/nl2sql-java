package io.nl2sql.server;

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.nl2sql.core.QueryResult;
import io.nl2sql.core.prompt.Turn;

import java.util.ArrayList;
import java.util.List;

/** Request and response bodies. Field names match the Python version's REST API. */
final class ApiModels {
    private ApiModels() {
    }

    record TurnDto(String question, String sql) {
    }

    record AskRequest(String question, List<TurnDto> history) {
        List<Turn> turns() {
            List<Turn> out = new ArrayList<>();
            if (history != null) {
                for (TurnDto t : history) {
                    if (t != null && notBlank(t.question()) && notBlank(t.sql())) out.add(new Turn(t.question(), t.sql()));
                }
            }
            return out;
        }
    }

    record GenerateResponse(
            String question,
            String sql,
            String explanation,
            String clarification,
            @JsonProperty("tables_used") List<String> tablesUsed,
            int attempts,
            String error) {
        static GenerateResponse of(QueryResult r) {
            return new GenerateResponse(r.question(), r.sql(), r.explanation(), r.clarification(), r.tablesUsed(),
                    r.attempts(), r.error());
        }
    }

    record AskResponse(
            String question,
            String sql,
            String explanation,
            String clarification,
            @JsonProperty("tables_used") List<String> tablesUsed,
            int attempts,
            String error,
            List<String> columns,
            List<List<Object>> rows,
            @JsonProperty("row_count") int rowCount,
            boolean truncated,
            @JsonProperty("elapsed_ms") double elapsedMs,
            String summary) {
        static AskResponse of(QueryResult r) {
            return new AskResponse(r.question(), r.sql(), r.explanation(), r.clarification(), r.tablesUsed(),
                    r.attempts(), r.error(), r.columns(), r.rows(), r.rowCount(), r.truncated(), r.elapsedMs(), r.summary());
        }
    }

    record ExampleRequest(String question, String sql) {
    }

    record InfoResponse(
            String database,
            @JsonProperty("database_type") String databaseType,
            String schema,
            int tables,
            String version,
            Map<String, Object> connection) {
    }

    /** {id, name, environment, default} of a named connection; null for the top-level nl2sql.db settings. */
    static Map<String, Object> connection(io.nl2sql.core.Nl2SqlEngines.ConnectionInfo c) {
        if (c == null) return null;
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("id", c.id());
        m.put("name", c.name());
        m.put("environment", c.environment());
        m.put("default", c.isDefault());
        return m;
    }

    record ErrorResponse(String error) {
    }

    static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
