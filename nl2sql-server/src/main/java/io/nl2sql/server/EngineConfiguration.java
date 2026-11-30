package io.nl2sql.server;

import io.nl2sql.core.Nl2SqlEngine;
import io.nl2sql.core.Nl2SqlEngines;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.net.InetAddress;

@Configuration(proxyBeanMethods = false)
class EngineConfiguration {
    private static final Logger log = LoggerFactory.getLogger(EngineConfiguration.class);

    /** One engine per named connection (nl2sql.connections.*), opened on first use; the default one at start-up. */
    @Bean(destroyMethod = "close")
    Nl2SqlEngines nl2SqlEngines(Nl2SqlProperties props, @Value("${server.address:}") String address) {
        Nl2SqlEngines engines = Nl2SqlEngines.create(props);
        if (!engines.connections().isEmpty()) {
            log.info("nl2sql: connections {} (default: {})", engines.connections().stream()
                    .map(c -> c.id() + "=" + c.environment()).toList(), engines.defaultConnection() == null ? "nl2sql.db" : engines.defaultConnection());
        }
        log.info("nl2sql: database {} / LLM {}", props.forConnection(engines.defaultConnection()).getDb(), props.getLlm());
        String key = props.getServer().getApiKey();
        if ((key == null || key.isBlank()) && !isLoopback(address)) {
            log.warn("nl2sql: listening on '{}' WITHOUT an API key - anyone who can reach this port can query the "
                    + "database. Set NL2SQL_SERVER_API_KEY (nl2sql.server.api-key).", address.isBlank() ? "all interfaces" : address);
        }
        try {
            engines.engine(); // fail fast on a broken default connection, as before
        } catch (RuntimeException e) {
            engines.close();
            throw e;
        }
        return engines;
    }

    /** The default connection's engine, for code that needs just one. Closed by {@link Nl2SqlEngines}. */
    @Bean(destroyMethod = "")
    Nl2SqlEngine nl2SqlEngine(Nl2SqlEngines engines) {
        return engines.engine();
    }

    private static boolean isLoopback(String address) {
        if (address == null || address.isBlank()) return false;
        try {
            return InetAddress.getByName(address).isLoopbackAddress();
        } catch (Exception e) {
            return false;
        }
    }
}
