package containers.repository;

import containers.model.Order;
import containers.model.OrderState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class OrderRepository {
    private static final Logger logger = LoggerFactory.getLogger(OrderRepository.class);
    private final DataSource dataSource;

    public OrderRepository(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public void initializeSchema() throws SQLException {
        String createTableSql = """
            CREATE TABLE orders (
                id VARCHAR2(255) PRIMARY KEY,
                customer_id VARCHAR2(255) NOT NULL,
                product_id VARCHAR2(255) NOT NULL,
                quantity NUMBER(10) NOT NULL,
                total_amount NUMBER(10,2) NOT NULL,
                state VARCHAR2(50) NOT NULL,
                created_at TIMESTAMP NOT NULL,
                updated_at TIMESTAMP NOT NULL
            )
            """;

        String enableSupplementalLoggingSql =
            "ALTER TABLE orders ADD SUPPLEMENTAL LOG DATA (ALL) COLUMNS";

        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement()) {

            try {
                stmt.execute(createTableSql);
                logger.info("Orders table created successfully");
            } catch (SQLException e) {
                if (e.getErrorCode() == 955) { // ORA-00955: name is already used by an existing object
                    logger.info("Orders table already exists");
                } else {
                    throw e;
                }
            }

            // Enable supplemental logging for CDC (Debezium)
            try {
                stmt.execute(enableSupplementalLoggingSql);
                logger.info("Supplemental logging enabled for orders table");
            } catch (SQLException e) {
                // ORA-32588: supplemental logging attribute already exists
                if (e.getErrorCode() == 32588) {
                    logger.info("Supplemental logging already enabled for orders table");
                } else {
                    logger.warn("Failed to enable supplemental logging: {}", e.getMessage());
                }
            }
        }
    }

    public Order save(Order order) throws SQLException {
        String sql = """
            INSERT INTO orders (id, customer_id, product_id, quantity, total_amount, state, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """;

        try (Connection conn = dataSource.getConnection();
             PreparedStatement pstmt = conn.prepareStatement(sql)) {
            pstmt.setString(1, order.getId());
            pstmt.setString(2, order.getCustomerId());
            pstmt.setString(3, order.getProductId());
            pstmt.setInt(4, order.getQuantity());
            pstmt.setDouble(5, order.getTotalAmount());
            pstmt.setString(6, order.getState().name());
            pstmt.setTimestamp(7, Timestamp.valueOf(order.getCreatedAt()));
            pstmt.setTimestamp(8, Timestamp.valueOf(order.getUpdatedAt()));
            pstmt.executeUpdate();
            logger.info("Order saved: {}", order.getId());
            return order;
        }
    }

    public Optional<Order> findById(String id) throws SQLException {
        String sql = "SELECT * FROM orders WHERE id = ?";

        try (Connection conn = dataSource.getConnection();
             PreparedStatement pstmt = conn.prepareStatement(sql)) {
            pstmt.setString(1, id);
            try (ResultSet rs = pstmt.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(mapResultSetToOrder(rs));
                }
            }
        }
        return Optional.empty();
    }

    public List<Order> findAll() throws SQLException {
        String sql = "SELECT * FROM orders ORDER BY created_at DESC";
        List<Order> orders = new ArrayList<>();

        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                orders.add(mapResultSetToOrder(rs));
            }
        }
        return orders;
    }

    public void updateState(String id, OrderState newState) throws SQLException {
        String sql = "UPDATE orders SET state = ?, updated_at = ? WHERE id = ?";

        try (Connection conn = dataSource.getConnection();
             PreparedStatement pstmt = conn.prepareStatement(sql)) {
            pstmt.setString(1, newState.name());
            pstmt.setTimestamp(2, Timestamp.valueOf(LocalDateTime.now()));
            pstmt.setString(3, id);
            int updated = pstmt.executeUpdate();
            if (updated > 0) {
                logger.info("Order {} state updated to {}", id, newState);
            }
        }
    }

    private Order mapResultSetToOrder(ResultSet rs) throws SQLException {
        Order order = new Order();
        order.setId(rs.getString("id"));
        order.setCustomerId(rs.getString("customer_id"));
        order.setProductId(rs.getString("product_id"));
        order.setQuantity(rs.getInt("quantity"));
        order.setTotalAmount(rs.getDouble("total_amount"));
        order.setState(OrderState.valueOf(rs.getString("state")));
        order.setCreatedAt(rs.getTimestamp("created_at").toLocalDateTime());
        order.setUpdatedAt(rs.getTimestamp("updated_at").toLocalDateTime());
        return order;
    }
}

