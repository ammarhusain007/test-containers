package containers.elasticsearch;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.json.jackson.JacksonJsonpMapper;
import co.elastic.clients.transport.rest_client.RestClientTransport;
import org.apache.http.HttpHost;
import org.elasticsearch.client.RestClient;
import org.elasticsearch.client.RestClientBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

/**
 * Provider for Elasticsearch client.
 * Implements singleton pattern for client management.
 */
public class ElasticsearchClientProvider {
    private static final Logger logger = LoggerFactory.getLogger(ElasticsearchClientProvider.class);
    private static volatile ElasticsearchClient client;
    private static volatile RestClient restClient;
    private static volatile RestClientTransport transport;
    private static final Object lock = new Object();

    private ElasticsearchClientProvider() {
        // Private constructor to prevent instantiation
    }

    /**
     * Gets the singleton Elasticsearch client instance.
     * Thread-safe lazy initialization with double-checked locking.
     *
     * @return configured ElasticsearchClient
     * @throws RuntimeException if initialization fails
     */
    public static ElasticsearchClient getClient() {
        if (client == null) {
            synchronized (lock) {
                if (client == null) {
                    try {
                        Properties props = loadProperties();
                        initializeClient(props);
                        logger.info("Elasticsearch client initialized successfully - {}:{}",
                                props.getProperty("elasticsearch.host", "localhost"),
                                props.getProperty("elasticsearch.port", "9200"));
                    } catch (IOException e) {
                        throw new RuntimeException("Failed to load Elasticsearch configuration", e);
                    } catch (Exception e) {
                        throw new RuntimeException("Failed to initialize Elasticsearch client", e);
                    }
                }
            }
        }
        return client;
    }

    private static Properties loadProperties() throws IOException {
        Properties props = new Properties();
        try (InputStream input = ElasticsearchClientProvider.class.getClassLoader()
                .getResourceAsStream("application.properties")) {
            if (input == null) {
                logger.warn("application.properties not found, using defaults");
                return props;
            }
            props.load(input);
        }
        return props;
    }

    /**
     * Gets a configuration value with environment variable override support.
     */
    private static String getConfigValue(Properties props, String propKey, String envKey, String defaultValue) {
        String envValue = System.getenv(envKey);
        if (envValue != null && !envValue.isEmpty()) {
            return envValue;
        }
        return props.getProperty(propKey, defaultValue);
    }

    private static void initializeClient(Properties props) {
        String host = getConfigValue(props, "elasticsearch.host", "ELASTICSEARCH_HOST", "localhost");
        int port = Integer.parseInt(getConfigValue(props, "elasticsearch.port", "ELASTICSEARCH_PORT", "9200"));
        String scheme = props.getProperty("elasticsearch.scheme", "http");

        // Build REST client with configuration
        RestClientBuilder builder = RestClient.builder(new HttpHost(host, port, scheme));

        // Configure connection timeouts
        builder.setRequestConfigCallback(requestConfigBuilder ->
                requestConfigBuilder
                        .setConnectTimeout(Integer.parseInt(props.getProperty("elasticsearch.connectTimeout", "5000")))
                        .setSocketTimeout(Integer.parseInt(props.getProperty("elasticsearch.socketTimeout", "60000")))
        );

        // Configure HTTP client
        builder.setHttpClientConfigCallback(httpClientBuilder ->
                httpClientBuilder
                        .setMaxConnTotal(Integer.parseInt(props.getProperty("elasticsearch.maxConnTotal", "100")))
                        .setMaxConnPerRoute(Integer.parseInt(props.getProperty("elasticsearch.maxConnPerRoute", "50")))
        );

        restClient = builder.build();
        transport = new RestClientTransport(restClient, new JacksonJsonpMapper());
        client = new ElasticsearchClient(transport);

        // Verify connection
        verifyConnection();
    }

    /**
     * Verifies Elasticsearch connection by checking cluster health.
     */
    private static void verifyConnection() {
        try {
            boolean isAvailable = client.ping().value();
            if (isAvailable) {
                logger.info("Elasticsearch connection verified successfully");
            } else {
                logger.warn("Elasticsearch ping returned false, connection may be unstable");
            }
        } catch (Exception e) {
            logger.error("Failed to verify Elasticsearch connection: {}", e.getMessage());
            throw new RuntimeException("Elasticsearch connection verification failed", e);
        }
    }

    /**
     * Closes the Elasticsearch client and releases all resources.
     * Should be called during application shutdown.
     */
    public static void close() {
        synchronized (lock) {
            IOException lastException = null;

            // Close transport
            if (transport != null) {
                try {
                    transport.close();
                    logger.debug("Elasticsearch transport closed");
                } catch (IOException e) {
                    logger.error("Error closing Elasticsearch transport", e);
                    lastException = e;
                }
                transport = null;
            }

            // Close REST client
            if (restClient != null) {
                try {
                    restClient.close();
                    logger.info("Elasticsearch REST client closed successfully");
                } catch (IOException e) {
                    logger.error("Error closing Elasticsearch REST client", e);
                    lastException = e;
                }
                restClient = null;
            }

            client = null;

            if (lastException != null) {
                logger.warn("Elasticsearch client closed with errors");
            }
        }
    }

    /**
     * Checks if the client is initialized.
     *
     * @return true if client is initialized
     */
    public static boolean isInitialized() {
        return client != null;
    }

    /**
     * Forces reinitialization of the client (useful for testing or configuration changes).
     */
    public static void reinitialize() {
        synchronized (lock) {
            close();
            // Next call to getClient() will reinitialize
        }
    }
}

