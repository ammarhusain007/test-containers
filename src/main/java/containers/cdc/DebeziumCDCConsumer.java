package containers.cdc;

import containers.elasticsearch.OrderSearchService;
import containers.model.Order;
import containers.model.OrderState;
import io.debezium.config.Configuration;
import io.debezium.embedded.Connect;
import io.debezium.engine.DebeziumEngine;
import io.debezium.engine.RecordChangeEvent;
import io.debezium.engine.format.ChangeEventFormat;
import org.apache.kafka.connect.data.Field;
import org.apache.kafka.connect.data.Struct;
import org.apache.kafka.connect.source.SourceRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Properties;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class DebeziumCDCConsumer {
    private static final Logger logger = LoggerFactory.getLogger(DebeziumCDCConsumer.class);
    private final OrderSearchService searchService;
    private DebeziumEngine<RecordChangeEvent<SourceRecord>> engine;
    private ExecutorService executor;

    public DebeziumCDCConsumer(OrderSearchService searchService) {
        this.searchService = searchService;
    }

    public void start() throws IOException {
        Properties props = new Properties();
        try (InputStream input = getClass().getClassLoader()
                .getResourceAsStream("application.properties")) {
            if (input == null) {
                throw new RuntimeException("Unable to find application.properties");
            }
            props.load(input);
        }

        Configuration config = Configuration.create()
                .with("name", "oracle-connector")
                .with("connector.class", "io.debezium.connector.oracle.OracleConnector")
                .with("offset.storage", "org.apache.kafka.connect.storage.FileOffsetBackingStore")
                .with("offset.storage.file.filename", props.getProperty("debezium.offset.file", "./offsets.dat"))
                .with("offset.flush.interval.ms", 60000)
                .with("database.hostname", props.getProperty("debezium.db.hostname", "localhost"))
                .with("database.port", props.getProperty("debezium.db.port", "1521"))
                .with("database.user", props.getProperty("debezium.db.username"))
                .with("database.password", props.getProperty("debezium.db.password"))
                .with("database.dbname", "XE")  // Connect to CDB for LogMiner
                .with("database.pdb.name", props.getProperty("debezium.db.name"))  // Monitor PDB
                .with("database.server.name", props.getProperty("debezium.server.name", "oracledb"))
                .with("table.include.list", props.getProperty("debezium.table.include", ".*\\.ORDERS"))
                .with("database.history", "io.debezium.relational.history.FileDatabaseHistory")
                .with("database.history.file.filename", props.getProperty("debezium.history.file", "./dbhistory.dat"))
                .with("schema.history.internal", "io.debezium.storage.file.history.FileSchemaHistory")
                .with("schema.history.internal.file.filename", props.getProperty("debezium.history.file", "./dbhistory.dat"))
                .with("topic.prefix", props.getProperty("debezium.topic.prefix", "oracle"))
                .build();

        engine = DebeziumEngine.create(ChangeEventFormat.of(Connect.class))
                .using(config.asProperties())
                .notifying(this::handleChangeEvent)
                .build();

        executor = Executors.newSingleThreadExecutor();
        executor.execute(engine);
        logger.info("Debezium CDC Consumer started");
    }

    private void handleChangeEvent(RecordChangeEvent<SourceRecord> event) {
        SourceRecord record = event.record();

        if (record.value() == null) {
            return;
        }

        Struct value = (Struct) record.value();

        // Check if this is a snapshot or streaming event
        // Snapshot events may have different structure
        if (value.schema().field("op") == null) {
            logger.debug("Received event without 'op' field (likely snapshot metadata), skipping");
            return;
        }

        String operation = value.getString("op");

        try {
            switch (operation) {
                case "r": // READ (snapshot)
                case "c": // CREATE
                case "u": // UPDATE
                    Struct after = value.getStruct("after");
                    if (after != null) {
                        Order order = extractOrder(after);
                        searchService.indexOrder(order);
                        logger.info("Order {} indexed after {} operation", order.getId(), operation);
                    }
                    break;
                case "d": // DELETE
                    Struct before = value.getStruct("before");
                    if (before != null) {
                        String orderId = before.getString("ID");
                        logger.info("Delete operation detected for order {}", orderId);
                        // You can delete from Elasticsearch here if needed
                    }
                    break;
                default:
                    logger.debug("Unhandled operation: {}", operation);
            }
        } catch (Exception e) {
            logger.error("Error processing CDC event", e);
        }
    }

    private Order extractOrder(Struct struct) {
        Order order = new Order();

        for (Field field : struct.schema().fields()) {
            String fieldName = field.name();
            Object value = struct.get(field);

            // Debug logging for timestamp fields
            if ((fieldName.equals("CREATED_AT") || fieldName.equals("UPDATED_AT")) && value != null) {
                logger.debug("Timestamp field {}: value={}, type={}", fieldName, value, value.getClass().getName());
            }

            switch (fieldName.toUpperCase()) {
                case "ID":
                    order.setId(value != null ? value.toString() : null);
                    break;
                case "CUSTOMER_ID":
                    order.setCustomerId(value != null ? value.toString() : null);
                    break;
                case "PRODUCT_ID":
                    order.setProductId(value != null ? value.toString() : null);
                    break;
                case "QUANTITY":
                    order.setQuantity(value != null ? ((Number) value).intValue() : 0);
                    break;
                case "TOTAL_AMOUNT":
                    order.setTotalAmount(value != null ? ((Number) value).doubleValue() : 0.0);
                    break;
                case "STATE":
                    order.setState(value != null ? OrderState.valueOf(value.toString()) : OrderState.CREATED);
                    break;
                case "CREATED_AT":
                    if (value != null) {
                        order.setCreatedAt(parseTimestamp(value));
                    }
                    break;
                case "UPDATED_AT":
                    if (value != null) {
                        order.setUpdatedAt(parseTimestamp(value));
                    }
                    break;
            }
        }

        return order;
    }

    private LocalDateTime parseTimestamp(Object value) {
        try {
            if (value instanceof Long) {
                // Debezium sends Oracle TIMESTAMP as microseconds since epoch
                long microseconds = (Long) value;
                long seconds = microseconds / 1_000_000;
                int nanos = (int) ((microseconds % 1_000_000) * 1000);
                return LocalDateTime.ofEpochSecond(seconds, nanos, java.time.ZoneOffset.UTC);
            } else if (value instanceof Integer) {
                // Handle as seconds
                return LocalDateTime.ofEpochSecond(((Integer) value).longValue(), 0, java.time.ZoneOffset.UTC);
            } else if (value instanceof String) {
                // Try to parse ISO format
                String strValue = (String) value;
                if (strValue.contains("T")) {
                    return LocalDateTime.parse(strValue, DateTimeFormatter.ISO_LOCAL_DATE_TIME);
                }
            }
        } catch (Exception e) {
            logger.error("Failed to parse timestamp value: {} (type: {})", value, value.getClass().getName(), e);
        }
        return LocalDateTime.now();
    }

    public void stop() throws IOException {
        if (engine != null) {
            engine.close();
            logger.info("Debezium engine closed");
        }
        if (executor != null) {
            executor.shutdown();
            logger.info("Executor shutdown");
        }
    }
}

