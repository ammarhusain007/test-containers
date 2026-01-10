package containers;

import containers.cdc.DebeziumCDCConsumer;
import containers.controller.OrderController;
import containers.elasticsearch.ElasticsearchClientProvider;
import containers.elasticsearch.OrderSearchService;
import containers.repository.DataSourceProvider;
import containers.repository.OrderRepository;
import containers.service.OrderService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

public class Application {
    private static final Logger logger = LoggerFactory.getLogger(Application.class);

    public static void main(String[] args) {
        logger.info("Starting Order Management System...");

        try {
            // Load configuration
            Properties config = loadConfig();
            String host = getConfigValue(config, "server.host", "SERVER_HOST", "localhost");
            int port = Integer.parseInt(getConfigValue(config, "server.port", "SERVER_PORT", "8080"));

            // Initialize DataSource
            DataSource dataSource = DataSourceProvider.getDataSource();

            // Initialize Repository
            OrderRepository orderRepository = new OrderRepository(dataSource);
            orderRepository.initializeSchema();

            // Initialize Service
            OrderService orderService = new OrderService(orderRepository);

            // Initialize Elasticsearch
            OrderSearchService searchService = new OrderSearchService(
                    ElasticsearchClientProvider.getClient()
            );

            // Initialize CDC Consumer
            DebeziumCDCConsumer cdcConsumer = new DebeziumCDCConsumer(searchService);
            cdcConsumer.start();

            // Initialize and start HTTP Controller
            OrderController controller = new OrderController(orderService, searchService);
            controller.start(host, port);

            logger.info("Order Management System started successfully on {}:{}", host, port);
            logger.info("Press Ctrl+C to shutdown");

            // Add shutdown hook
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                logger.info("Shutting down...");
                try {
                    controller.stop();
                    cdcConsumer.stop();
                    ElasticsearchClientProvider.close();
                    DataSourceProvider.close();
                    logger.info("Shutdown complete");
                } catch (Exception e) {
                    logger.error("Error during shutdown", e);
                }
            }));

            // Keep the application running
            Thread.currentThread().join();

        } catch (Exception e) {
            logger.error("Failed to start application", e);
            System.exit(1);
        }
    }

    private static Properties loadConfig() throws IOException {
        Properties props = new Properties();
        try (InputStream input = Application.class.getClassLoader()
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
}

