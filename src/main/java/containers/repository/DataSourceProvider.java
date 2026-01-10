package containers.repository;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

/**
 * Provider for HikariCP DataSource for Oracle Database connections.
 * Implements singleton pattern for connection pool management.
 * Thread-safe implementation using double-checked locking.
 */
public class DataSourceProvider {
    private static final Logger logger = LoggerFactory.getLogger(DataSourceProvider.class);
    private static volatile HikariDataSource dataSource;
    private static final Object lock = new Object();

    // Configuration constants with defaults
    private static final String DEFAULT_URL = "jdbc:oracle:thin:@//localhost:1521/XEPDB1";
    private static final String DEFAULT_USERNAME = "orderuser";
    private static final String DEFAULT_PASSWORD = "orderpass";
    private static final String DEFAULT_DRIVER = "oracle.jdbc.OracleDriver";
    private static final int DEFAULT_MAX_POOL_SIZE = 10;
    private static final int DEFAULT_MIN_IDLE = 2;
    private static final long DEFAULT_CONNECTION_TIMEOUT = 30000;
    private static final long DEFAULT_IDLE_TIMEOUT = 600000;
    private static final long DEFAULT_MAX_LIFETIME = 1800000;
    private static final long DEFAULT_LEAK_DETECTION_THRESHOLD = 60000;

    private DataSourceProvider() {
        // Private constructor to prevent instantiation
    }

    /**
     * Gets the singleton DataSource instance.
     * Thread-safe lazy initialization with double-checked locking.
     *
     * @return configured DataSource
     * @throws RuntimeException if configuration or initialization fails
     */
    public static DataSource getDataSource() {
        if (dataSource == null) {
            synchronized (lock) {
                if (dataSource == null) {
                    try {
                        Properties props = loadProperties();
                        dataSource = createDataSource(props);
                        logger.info("HikariCP DataSource initialized successfully");
                        logger.info("Database URL: {}", props.getProperty("db.url", DEFAULT_URL));
                        logger.info("Pool configuration - Max: {}, Min Idle: {}",
                                dataSource.getMaximumPoolSize(),
                                dataSource.getMinimumIdle());
                    } catch (IOException e) {
                        logger.error("Failed to load database configuration", e);
                        throw new RuntimeException("Failed to load database configuration", e);
                    } catch (Exception e) {
                        logger.error("Failed to initialize DataSource", e);
                        throw new RuntimeException("Failed to initialize DataSource", e);
                    }
                }
            }
        }
        return dataSource;
    }

    /**
     * Loads properties from application.properties file.
     *
     * @return Properties object
     * @throws IOException if properties file cannot be read
     */
    private static Properties loadProperties() throws IOException {
        Properties props = new Properties();
        try (InputStream input = DataSourceProvider.class.getClassLoader()
                .getResourceAsStream("application.properties")) {
            if (input == null) {
                logger.warn("application.properties not found in classpath, using defaults");
                return props;
            }
            props.load(input);
            logger.debug("Database configuration loaded from application.properties");
        }
        return props;
    }

    /**
     * Gets a configuration value with environment variable override support.
     * Environment variables take precedence over properties file values.
     */
    private static String getConfigValue(Properties props, String propKey, String envKey, String defaultValue) {
        String envValue = System.getenv(envKey);
        if (envValue != null && !envValue.isEmpty()) {
            return envValue;
        }
        return props.getProperty(propKey, defaultValue);
    }

    /**
     * Creates and configures HikariCP DataSource.
     *
     * @param props configuration properties
     * @return configured HikariDataSource
     */
    private static HikariDataSource createDataSource(Properties props) {
        HikariConfig config = new HikariConfig();

        // JDBC Configuration with environment variable override support
        config.setJdbcUrl(getConfigValue(props, "db.url", "DB_URL", DEFAULT_URL));
        config.setUsername(getConfigValue(props, "db.username", "DB_USERNAME", DEFAULT_USERNAME));
        config.setPassword(getConfigValue(props, "db.password", "DB_PASSWORD", DEFAULT_PASSWORD));
        config.setDriverClassName(props.getProperty("db.driver", DEFAULT_DRIVER));

        // Pool Size Configuration
        config.setMaximumPoolSize(getIntProperty(props, "db.pool.maxSize", DEFAULT_MAX_POOL_SIZE));
        config.setMinimumIdle(getIntProperty(props, "db.pool.minIdle", DEFAULT_MIN_IDLE));

        // Timeout Configuration
        config.setConnectionTimeout(getLongProperty(props, "db.pool.connectionTimeout", DEFAULT_CONNECTION_TIMEOUT));
        config.setIdleTimeout(getLongProperty(props, "db.pool.idleTimeout", DEFAULT_IDLE_TIMEOUT));
        config.setMaxLifetime(getLongProperty(props, "db.pool.maxLifetime", DEFAULT_MAX_LIFETIME));

        // Pool Management
        config.setPoolName("OrderManagementPool");
        config.setLeakDetectionThreshold(getLongProperty(props, "db.pool.leakDetectionThreshold", DEFAULT_LEAK_DETECTION_THRESHOLD));

        // Connection Test Query (Oracle-specific)
        config.setConnectionTestQuery("SELECT 1 FROM DUAL");

        // Auto-commit and validation
        config.setAutoCommit(true);
        config.setValidationTimeout(5000);

        // Additional HikariCP optimizations
        config.addDataSourceProperty("cachePrepStmts", "true");
        config.addDataSourceProperty("prepStmtCacheSize", "250");
        config.addDataSourceProperty("prepStmtCacheSqlLimit", "2048");
        config.addDataSourceProperty("useServerPrepStmts", "true");

        logger.debug("HikariCP configuration created with pool size: {} - {}",
                config.getMinimumIdle(), config.getMaximumPoolSize());

        return new HikariDataSource(config);
    }

    /**
     * Helper method to get integer property with default value.
     */
    private static int getIntProperty(Properties props, String key, int defaultValue) {
        String value = props.getProperty(key);
        if (value == null || value.trim().isEmpty()) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            logger.warn("Invalid integer value for {}: {}, using default: {}", key, value, defaultValue);
            return defaultValue;
        }
    }

    /**
     * Helper method to get long property with default value.
     */
    private static long getLongProperty(Properties props, String key, long defaultValue) {
        String value = props.getProperty(key);
        if (value == null || value.trim().isEmpty()) {
            return defaultValue;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            logger.warn("Invalid long value for {}: {}, using default: {}", key, value, defaultValue);
            return defaultValue;
        }
    }

    /**
     * Closes the DataSource and releases all connections.
     * Should be called during application shutdown.
     * Thread-safe implementation.
     */
    public static void close() {
        if (dataSource != null && !dataSource.isClosed()) {
            synchronized (lock) {
                if (dataSource != null && !dataSource.isClosed()) {
                    String poolName = dataSource.getPoolName();
                    int activeConnections = dataSource.getHikariPoolMXBean().getActiveConnections();

                    if (activeConnections > 0) {
                        logger.warn("Closing connection pool with {} active connections", activeConnections);
                    }

                    dataSource.close();
                    logger.info("DataSource '{}' closed successfully", poolName);
                    dataSource = null;
                }
            }
        } else {
            logger.debug("DataSource already closed or not initialized");
        }
    }

    /**
     * Gets current connection pool statistics for monitoring.
     * Useful for health checks and monitoring dashboards.
     *
     * @return formatted string with pool statistics, or message if pool not initialized
     */
    public static String getPoolStats() {
        if (dataSource != null && !dataSource.isClosed()) {
            try {
                return String.format("Pool[Name=%s, Active=%d, Idle=%d, Total=%d, Waiting=%d, MaxPool=%d]",
                        dataSource.getPoolName(),
                        dataSource.getHikariPoolMXBean().getActiveConnections(),
                        dataSource.getHikariPoolMXBean().getIdleConnections(),
                        dataSource.getHikariPoolMXBean().getTotalConnections(),
                        dataSource.getHikariPoolMXBean().getThreadsAwaitingConnection(),
                        dataSource.getMaximumPoolSize());
            } catch (Exception e) {
                logger.error("Failed to retrieve pool statistics", e);
                return "Pool statistics unavailable";
            }
        }
        return "Pool not initialized or closed";
    }

    /**
     * Checks if the DataSource is initialized and active.
     *
     * @return true if DataSource is initialized and not closed
     */
    public static boolean isInitialized() {
        return dataSource != null && !dataSource.isClosed();
    }

    /**
     * Forces reinitialization of the DataSource.
     * Useful for testing or configuration changes.
     * Closes existing connection pool and allows new initialization.
     */
    public static void reinitialize() {
        synchronized (lock) {
            logger.info("Forcing DataSource reinitialization");
            close();
            // Next call to getDataSource() will create a new instance
        }
    }

    /**
     * Gets the HikariCP MXBean for advanced monitoring.
     * Can be used with JMX or monitoring tools.
     *
     * @return HikariPoolMXBean if initialized, null otherwise
     */
    public static com.zaxxer.hikari.HikariPoolMXBean getPoolMXBean() {
        if (dataSource != null && !dataSource.isClosed()) {
            return dataSource.getHikariPoolMXBean();
        }
        return null;
    }
}

