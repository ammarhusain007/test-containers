package containers.controller;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import containers.elasticsearch.OrderSearchService;
import containers.model.Order;
import containers.model.OrderState;
import containers.service.OrderService;
import io.undertow.Undertow;
import io.undertow.server.HttpHandler;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;
import io.undertow.util.StatusCodes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

public class OrderController {
    private static final Logger logger = LoggerFactory.getLogger(OrderController.class);
    private final OrderService orderService;
    private final OrderSearchService searchService;
    private final Gson gson;
    private Undertow server;

    public OrderController(OrderService orderService, OrderSearchService searchService) {
        this.orderService = orderService;
        this.searchService = searchService;
        this.gson = new GsonBuilder()
                .registerTypeAdapter(LocalDateTime.class, new LocalDateTimeAdapter())
                .create();
    }

    public void start(String host, int port) {
        server = Undertow.builder()
                .addHttpListener(port, host)
                .setHandler(this::routeHandler)
                .build();
        server.start();
        logger.info("Order Controller started on {}:{}", host, port);
    }

    public void stop() {
        if (server != null) {
            server.stop();
            logger.info("Order Controller stopped");
        }
    }

    private void routeHandler(HttpServerExchange exchange) {
        String path = exchange.getRelativePath();
        String method = exchange.getRequestMethod().toString();

        logger.debug("Request: {} {}", method, path);

        try {
            if (path.equals("/orders") && method.equals("POST")) {
                handleCreateOrder(exchange);
            } else if (path.equals("/orders") && method.equals("GET")) {
                handleGetAllOrders(exchange);
            } else if (path.startsWith("/orders/") && method.equals("GET")) {
                String orderId = path.substring("/orders/".length());
                handleGetOrder(exchange, orderId);
            } else if (path.startsWith("/orders/") && path.endsWith("/state") && method.equals("PUT")) {
                String orderId = path.substring("/orders/".length(), path.length() - "/state".length());
                handleUpdateOrderState(exchange, orderId);
            } else if (path.startsWith("/orders/") && path.endsWith("/cancel") && method.equals("POST")) {
                String orderId = path.substring("/orders/".length(), path.length() - "/cancel".length());
                handleCancelOrder(exchange, orderId);
            } else if (path.equals("/orders/search") && method.equals("GET")) {
                handleSearchOrders(exchange);
            } else {
                sendResponse(exchange, StatusCodes.NOT_FOUND, "{\"error\":\"Not found\"}");
            }
        } catch (Exception e) {
            logger.error("Error handling request", e);
            sendResponse(exchange, StatusCodes.INTERNAL_SERVER_ERROR,
                    "{\"error\":\"Internal server error: " + e.getMessage() + "\"}");
        }
    }

    private void handleCreateOrder(HttpServerExchange exchange) throws Exception {
        if (exchange.isInIoThread()) {
            exchange.dispatch(this::handleCreateOrder);
            return;
        }

        String body = readRequestBody(exchange);
        JsonObject json = JsonParser.parseString(body).getAsJsonObject();

        String customerId = json.get("customerId").getAsString();
        String productId = json.get("productId").getAsString();
        int quantity = json.get("quantity").getAsInt();
        double totalAmount = json.get("totalAmount").getAsDouble();

        Order order = orderService.createOrder(customerId, productId, quantity, totalAmount);
        sendResponse(exchange, StatusCodes.CREATED, gson.toJson(order));
    }

    private void handleGetAllOrders(HttpServerExchange exchange) throws Exception {
        List<Order> orders = orderService.getAllOrders();
        sendResponse(exchange, StatusCodes.OK, gson.toJson(orders));
    }

    private void handleGetOrder(HttpServerExchange exchange, String orderId) throws Exception {
        Optional<Order> order = orderService.getOrder(orderId);
        if (order.isPresent()) {
            sendResponse(exchange, StatusCodes.OK, gson.toJson(order.get()));
        } else {
            sendResponse(exchange, StatusCodes.NOT_FOUND, "{\"error\":\"Order not found\"}");
        }
    }

    private void handleUpdateOrderState(HttpServerExchange exchange, String orderId) throws Exception {
        if (exchange.isInIoThread()) {
            exchange.dispatch(ex -> handleUpdateOrderState(ex, orderId));
            return;
        }

        String body = readRequestBody(exchange);
        JsonObject json = JsonParser.parseString(body).getAsJsonObject();
        String newState = json.get("state").getAsString();

        boolean success = orderService.transitionState(orderId, OrderState.valueOf(newState));
        if (success) {
            sendResponse(exchange, StatusCodes.OK, "{\"success\":true}");
        } else {
            sendResponse(exchange, StatusCodes.BAD_REQUEST,
                    "{\"error\":\"Invalid state transition or order not found\"}");
        }
    }

    private void handleCancelOrder(HttpServerExchange exchange, String orderId) throws Exception {
        if (exchange.isInIoThread()) {
            exchange.dispatch(ex -> handleCancelOrder(ex, orderId));
            return;
        }

        boolean success = orderService.cancelOrder(orderId);
        if (success) {
            sendResponse(exchange, StatusCodes.OK, "{\"success\":true}");
        } else {
            sendResponse(exchange, StatusCodes.BAD_REQUEST,
                    "{\"error\":\"Cannot cancel order\"}");
        }
    }

    private void handleSearchOrders(HttpServerExchange exchange) {
        if (exchange.isInIoThread()) {
            exchange.dispatch(() -> {
                try {
                    handleSearchOrders(exchange);
                } catch (Exception e) {
                    logger.error("Error in dispatched search handler", e);
                    sendResponse(exchange, StatusCodes.INTERNAL_SERVER_ERROR,
                            "{\"error\":\"Internal server error: " + e.getMessage() + "\"}");
                }
            });
            return;
        }

        try {
            String queryParams = exchange.getQueryString();
            logger.info("Search request received with query params: '{}'", queryParams);

            if (queryParams == null || queryParams.isEmpty()) {
                logger.info("No query params, searching all orders");
                List<Order> results = searchService.searchAll();
                logger.info("Returning {} orders", results.size());
                sendResponse(exchange, StatusCodes.OK, gson.toJson(results));
                return;
            }

            List<Order> results;

            if (queryParams.contains("state=")) {
                String state = extractParam(queryParams, "state");
                logger.info("Extracted state parameter: '{}'", state);
                if (state != null && !state.isEmpty()) {
                    try {
                        OrderState orderState = OrderState.valueOf(state.toUpperCase());
                        logger.info("Searching for orders with state: {}", orderState);
                        results = searchService.searchByState(orderState);
                    } catch (IllegalArgumentException e) {
                        logger.error("Invalid state value: {}", state, e);
                        sendResponse(exchange, StatusCodes.BAD_REQUEST,
                                "{\"error\":\"Invalid state: " + state + "\"}");
                        return;
                    }
                } else {
                    sendResponse(exchange, StatusCodes.BAD_REQUEST,
                            "{\"error\":\"State parameter is empty\"}");
                    return;
                }
            } else if (queryParams.contains("customerId=")) {
                String customerId = extractParam(queryParams, "customerId");
                logger.info("Extracted customerId parameter: '{}'", customerId);
                results = searchService.searchByCustomerId(customerId);
            } else {
                logger.info("No matching query params, searching all orders");
                results = searchService.searchAll();
            }

            logger.info("Returning {} orders", results.size());
            sendResponse(exchange, StatusCodes.OK, gson.toJson(results));

        } catch (Exception e) {
            logger.error("Error handling search request", e);
            sendResponse(exchange, StatusCodes.INTERNAL_SERVER_ERROR,
                    "{\"error\":\"Internal server error: " + e.getMessage() + "\"}");
        }
    }

    private String extractParam(String queryString, String paramName) {
        if (queryString == null || queryString.isEmpty()) {
            logger.warn("Query string is null or empty");
            return null;
        }

        logger.debug("Extracting param '{}' from query string: '{}'", paramName, queryString);
        String[] params = queryString.split("&");
        for (String param : params) {
            String[] keyValue = param.split("=", 2); // Limit to 2 parts
            if (keyValue.length == 2 && keyValue[0].equals(paramName)) {
                String value = keyValue[1];
                logger.debug("Found param '{}' with value: '{}'", paramName, value);
                return value;
            }
        }
        logger.debug("Param '{}' not found in query string", paramName);
        return null;
    }

    private String readRequestBody(HttpServerExchange exchange) throws Exception {
        exchange.startBlocking();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(exchange.getInputStream(), StandardCharsets.UTF_8))) {
            return reader.lines().collect(Collectors.joining("\n"));
        }
    }

    private void sendResponse(HttpServerExchange exchange, int statusCode, String body) {
        exchange.setStatusCode(statusCode);
        exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, "application/json");
        exchange.getResponseSender().send(body);
    }
}

