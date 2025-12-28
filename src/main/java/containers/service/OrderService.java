package containers.service;

import containers.model.Order;
import containers.model.OrderState;
import containers.repository.OrderRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

/**
 * Business logic service for Order management.
 * Handles order lifecycle and state transitions.
 */
public class OrderService {
    private static final Logger logger = LoggerFactory.getLogger(OrderService.class);
    private final OrderRepository repository;

    public OrderService(OrderRepository repository) {
        if (repository == null) {
            throw new IllegalArgumentException("OrderRepository cannot be null");
        }
        this.repository = repository;
    }

    /**
     * Creates a new order with CREATED state.
     *
     * @param customerId customer identifier
     * @param productId product identifier
     * @param quantity order quantity
     * @param totalAmount total amount
     * @return created order
     * @throws SQLException if database operation fails
     * @throws IllegalArgumentException if parameters are invalid
     */
    public Order createOrder(String customerId, String productId, int quantity, double totalAmount) throws SQLException {
        validateOrderCreation(customerId, productId, quantity, totalAmount);

        Order order = new Order(customerId, productId, quantity, totalAmount);
        Order savedOrder = repository.save(order);

        logger.info("Order created: {} for customer: {} with amount: {}",
                savedOrder.getId(), customerId, totalAmount);

        return savedOrder;
    }

    /**
     * Retrieves an order by its ID.
     *
     * @param id order ID
     * @return Optional containing the order if found
     * @throws SQLException if database operation fails
     */
    public Optional<Order> getOrder(String id) throws SQLException {
        if (id == null || id.trim().isEmpty()) {
            throw new IllegalArgumentException("Order ID cannot be null or empty");
        }
        return repository.findById(id);
    }

    /**
     * Retrieves all orders.
     *
     * @return list of all orders
     * @throws SQLException if database operation fails
     */
    public List<Order> getAllOrders() throws SQLException {
        List<Order> orders = repository.findAll();
        logger.debug("Retrieved {} orders", orders.size());
        return orders;
    }

    /**
     * Transitions order to a new state if valid.
     * Validates state transition rules before updating.
     *
     * @param orderId order ID
     * @param newState desired new state
     * @return true if transition successful, false otherwise
     * @throws SQLException if database operation fails
     */
    public boolean transitionState(String orderId, OrderState newState) throws SQLException {
        if (orderId == null || newState == null) {
            throw new IllegalArgumentException("Order ID and new state cannot be null");
        }

        Optional<Order> orderOpt = repository.findById(orderId);
        if (orderOpt.isEmpty()) {
            logger.warn("Order not found: {}", orderId);
            return false;
        }

        Order order = orderOpt.get();
        OrderState currentState = order.getState();

        if (currentState == newState) {
            logger.info("Order {} already in state {}", orderId, newState);
            return true;
        }

        if (isValidTransition(currentState, newState)) {
            repository.updateState(orderId, newState);
            logger.info("Order {} transitioned: {} -> {}", orderId, currentState, newState);
            return true;
        } else {
            logger.warn("Invalid state transition for order {}: {} -> {}", orderId, currentState, newState);
            return false;
        }
    }

    /**
     * Cancels an order if it's in a cancellable state.
     *
     * @param orderId order ID
     * @return true if cancellation successful, false otherwise
     * @throws SQLException if database operation fails
     */
    public boolean cancelOrder(String orderId) throws SQLException {
        if (orderId == null || orderId.trim().isEmpty()) {
            throw new IllegalArgumentException("Order ID cannot be null or empty");
        }

        Optional<Order> orderOpt = repository.findById(orderId);
        if (orderOpt.isEmpty()) {
            logger.warn("Cannot cancel - order not found: {}", orderId);
            return false;
        }

        Order order = orderOpt.get();
        OrderState currentState = order.getState();

        if (currentState == OrderState.CLOSED) {
            logger.warn("Cannot cancel order {} - already closed", orderId);
            return false;
        }

        if (currentState == OrderState.CANCELLED) {
            logger.info("Order {} already cancelled", orderId);
            return true;
        }

        repository.updateState(orderId, OrderState.CANCELLED);
        logger.info("Order {} cancelled from state {}", orderId, currentState);
        return true;
    }

    /**
     * Validates state transition according to business rules.
     * State flow: CREATED -> PAID -> CONFIRMED -> SHIPPED -> CLOSED
     * Can cancel at any point except CLOSED or CANCELLED.
     *
     * @param current current state
     * @param next desired next state
     * @return true if transition is valid
     */
    private boolean isValidTransition(OrderState current, OrderState next) {
        return switch (current) {
            case CREATED -> next == OrderState.PAID || next == OrderState.CANCELLED;
            case PAID -> next == OrderState.CONFIRMED || next == OrderState.CANCELLED;
            case CONFIRMED -> next == OrderState.SHIPPED || next == OrderState.CANCELLED;
            case SHIPPED -> next == OrderState.CLOSED;
            case CLOSED, CANCELLED -> false;
        };
    }

    /**
     * Validates order creation parameters.
     *
     * @throws IllegalArgumentException if any parameter is invalid
     */
    private void validateOrderCreation(String customerId, String productId, int quantity, double totalAmount) {
        if (customerId == null || customerId.trim().isEmpty()) {
            throw new IllegalArgumentException("Customer ID cannot be null or empty");
        }
        if (productId == null || productId.trim().isEmpty()) {
            throw new IllegalArgumentException("Product ID cannot be null or empty");
        }
        if (quantity <= 0) {
            throw new IllegalArgumentException("Quantity must be positive");
        }
        if (totalAmount < 0) {
            throw new IllegalArgumentException("Total amount cannot be negative");
        }
    }
}

