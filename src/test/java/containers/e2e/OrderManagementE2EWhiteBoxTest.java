package containers.e2e;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.json.jackson.JacksonJsonpMapper;
import co.elastic.clients.transport.ElasticsearchTransport;
import co.elastic.clients.transport.rest_client.RestClientTransport;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import containers.controller.OrderController;
import containers.elasticsearch.OrderSearchService;
import containers.model.Order;
import containers.model.OrderState;
import containers.repository.OrderRepository;
import containers.service.OrderService;
import org.apache.http.HttpHost;
import org.elasticsearch.client.RestClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.testcontainers.elasticsearch.ElasticsearchContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.oracle.OracleContainer;
import org.testcontainers.utility.DockerImageName;

import javax.sql.DataSource;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-End Integration Tests using Testcontainers.
 * Tests the complete order management workflow with Oracle DB and Elasticsearch.
 */
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class OrderManagementE2EWhiteBoxTest {

    private static final DockerImageName ELASTICSEARCH_IMAGE =
            DockerImageName.parse("docker.elastic.co/elasticsearch/elasticsearch:8.17.0");
    private static final DockerImageName ORACLE_IMAGE =
            DockerImageName.parse("gvenzl/oracle-free:23-slim-faststart");

    // NOTE: Do NOT use @Container annotation when using withReuse(true)
    // The @Container annotation manages lifecycle and will stop containers after tests
    static OracleContainer oracleContainer = new OracleContainer(ORACLE_IMAGE)
            .withDatabaseName("testdb")
            .withUsername("testuser")
            .withPassword("testpass")
            .withReuse(true)
            .withStartupTimeout(Duration.ofMinutes(5));

    static ElasticsearchContainer elasticsearchContainer = new ElasticsearchContainer(ELASTICSEARCH_IMAGE)
            .withEnv("discovery.type", "single-node")
            .withEnv("xpack.security.enabled", "false")
            .withEnv("ES_JAVA_OPTS", "-Xms512m -Xmx512m")
            .withReuse(true)
            .withStartupTimeout(Duration.ofMinutes(3));

    private DataSource dataSource;
    private OrderRepository orderRepository;
    private OrderService orderService;
    private OrderSearchService orderSearchService;
    private ElasticsearchClient elasticsearchClient;
    private OrderController orderController;
    private RestClient restClient;
    private HttpClient httpClient;
    private String serverBaseUrl;

    @BeforeAll
    void setUp() throws Exception {

        // Start containers manually (required when not using @Container annotation)
        oracleContainer.start();
        elasticsearchContainer.start();

        // Setup Oracle DataSource
        dataSource = createDataSource();
        orderRepository = new OrderRepository(dataSource);
        orderRepository.initializeSchema();
        orderService = new OrderService(orderRepository);

        // Setup Elasticsearch client
        elasticsearchClient = createElasticsearchClient();
        orderSearchService = new OrderSearchService(elasticsearchClient);
        createOrdersIndex();

        // Setup HTTP Controller
        int serverPort = 8181;
        orderController = new OrderController(orderService, orderSearchService);
        orderController.start("localhost", serverPort);
        serverBaseUrl = "http://localhost:" + serverPort;

        // Setup HTTP client
        httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();

        // Wait for server to be ready
        waitForServerReady();
    }

    @AfterAll
    void tearDown() {
        if (orderController != null) {
            orderController.stop();
        }
        if (restClient != null) {
            try {
                restClient.close();
            } catch (IOException e) {
                // Ignore
            }
        }
        if (dataSource instanceof HikariDataSource hikariDataSource) {
            hikariDataSource.close();
        }
    }

    private DataSource createDataSource() {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(oracleContainer.getJdbcUrl());
        config.setUsername(oracleContainer.getUsername());
        config.setPassword(oracleContainer.getPassword());
        config.setDriverClassName("oracle.jdbc.OracleDriver");
        config.setMaximumPoolSize(5);
        config.setMinimumIdle(1);
        config.setConnectionTimeout(30000);
        return new HikariDataSource(config);
    }

    private ElasticsearchClient createElasticsearchClient() {
        restClient = RestClient.builder(
                new HttpHost(
                        elasticsearchContainer.getHost(),
                        elasticsearchContainer.getMappedPort(9200),
                        "http"
                )
        ).build();

        ElasticsearchTransport transport = new RestClientTransport(
                restClient, new JacksonJsonpMapper()
        );

        return new ElasticsearchClient(transport);
    }

    private void createOrdersIndex() {
        try {
            elasticsearchClient.indices().create(c -> c
                    .index("orders")
                    .mappings(m -> m
                            .properties("id", p -> p.text(t -> t))
                            .properties("customerId", p -> p.text(t -> t))
                            .properties("productId", p -> p.text(t -> t))
                            .properties("quantity", p -> p.integer(i -> i))
                            .properties("totalAmount", p -> p.double_(d -> d))
                            .properties("state", p -> p.keyword(k -> k))
                            .properties("createdAt", p -> p.date(d -> d))
                            .properties("updatedAt", p -> p.date(d -> d))
                    )
            );
        } catch (Exception e) {
            // Index may already exist
        }
    }

    private void waitForServerReady() throws InterruptedException {
        int maxRetries = 10;
        for (int i = 0; i < maxRetries; i++) {
            try {
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create(serverBaseUrl + "/orders"))
                        .GET()
                        .build();
                httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                return;
            } catch (Exception e) {
                TimeUnit.MILLISECONDS.sleep(500);
            }
        }
    }

    @Test
    @org.junit.jupiter.api.Order(1)
    @DisplayName("Test Oracle container is running")
    void testOracleContainerIsRunning() {
        assertThat(oracleContainer.isRunning()).isTrue();
        assertThat(oracleContainer.getJdbcUrl()).isNotEmpty();
    }

    @Test
    @org.junit.jupiter.api.Order(2)
    @DisplayName("Test Elasticsearch container is running")
    void testElasticsearchContainerIsRunning() {
        assertThat(elasticsearchContainer.isRunning()).isTrue();
        assertThat(elasticsearchContainer.getHttpHostAddress()).isNotEmpty();
    }

    @Test
    @org.junit.jupiter.api.Order(3)
    @DisplayName("Create order via HTTP API")
    void testCreateOrderViaHttpApi() throws IOException, InterruptedException {
        String orderJson = """
                {
                    "customerId": "CUST-001",
                    "productId": "PROD-001",
                    "quantity": 5,
                    "totalAmount": 149.99
                }
                """;

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(serverBaseUrl + "/orders"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(orderJson))
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(response.body()).contains("CUST-001");
        assertThat(response.body()).contains("PROD-001");
        assertThat(response.body()).contains("CREATED");

        // Extract order ID for verification
        String createdOrderId = extractOrderId(response.body());
        assertThat(createdOrderId).isNotEmpty();
    }

    @Test
    @org.junit.jupiter.api.Order(4)
    @DisplayName("Create order directly via service layer")
    void testCreateOrderViaService() throws SQLException {
        Order order = orderService.createOrder("CUST-002", "PROD-002", 3, 89.99);

        assertThat(order).isNotNull();
        assertThat(order.getId()).isNotEmpty();
        assertThat(order.getCustomerId()).isEqualTo("CUST-002");
        assertThat(order.getProductId()).isEqualTo("PROD-002");
        assertThat(order.getQuantity()).isEqualTo(3);
        assertThat(order.getTotalAmount()).isEqualTo(89.99);
        assertThat(order.getState()).isEqualTo(OrderState.CREATED);
    }

    @Test
    @org.junit.jupiter.api.Order(5)
    @DisplayName("Get order by ID via HTTP API")
    void testGetOrderByIdViaHttpApi() throws IOException, InterruptedException, SQLException {
        // First create an order to get
        Order order = orderService.createOrder("CUST-GET", "PROD-GET", 1, 25.00);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(serverBaseUrl + "/orders/" + order.getId()))
                .GET()
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("CUST-GET");
        assertThat(response.body()).contains("PROD-GET");
    }

    @Test
    @org.junit.jupiter.api.Order(6)
    @DisplayName("Get all orders via HTTP API")
    void testGetAllOrdersViaHttpApi() throws IOException, InterruptedException, SQLException {
        // Create a known order to ensure at least one exists
        Order order = orderService.createOrder("CUST-ALL", "PROD-ALL", 2, 50.00);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(serverBaseUrl + "/orders"))
                .GET()
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);

        String body = response.body();
        assertThat(body).startsWith("[");
        assertThat(body).endsWith("]");

        // Parse JSON array and verify contents
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        mapper.registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule());
        List<Order> orders = mapper.readValue(body,
                mapper.getTypeFactory().constructCollectionType(List.class, Order.class));

        assertThat(orders).isNotEmpty();
        assertThat(orders.size()).isGreaterThanOrEqualTo(1);

        // Verify the created order is in the list
        Optional<Order> foundOrder = orders.stream()
                .filter(o -> o.getId().equals(order.getId()))
                .findFirst();
        assertThat(foundOrder).isPresent();
        assertThat(foundOrder.get().getCustomerId()).isEqualTo("CUST-ALL");
        assertThat(foundOrder.get().getProductId()).isEqualTo("PROD-ALL");
        assertThat(foundOrder.get().getQuantity()).isEqualTo(2);
        assertThat(foundOrder.get().getTotalAmount()).isEqualTo(50.00);
    }

    @Test
    @org.junit.jupiter.api.Order(7)
    @DisplayName("Cancel order via service layer")
    void testCancelOrderViaService() throws SQLException {
        Order order = orderService.createOrder("CUST-CANCEL", "PROD-CANCEL", 1, 15.00);

        boolean cancelled = orderService.cancelOrder(order.getId());

        assertThat(cancelled).isTrue();

        Optional<Order> cancelledOrder = orderService.getOrder(order.getId());
        assertThat(cancelledOrder).isPresent();
        assertThat(cancelledOrder.get().getState()).isEqualTo(OrderState.CANCELLED);
    }

    @Test
    @org.junit.jupiter.api.Order(8)
    @DisplayName("Cancel order via HTTP API")
    void testCancelOrderViaHttpApi() throws IOException, InterruptedException, SQLException {
        Order order = orderService.createOrder("CUST-HTTP-CANCEL", "PROD-HTTP-CAN", 2, 40.00);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(serverBaseUrl + "/orders/" + order.getId() + "/cancel"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("success");
    }


    @Test
    @org.junit.jupiter.api.Order(9)
    @DisplayName("Test index and search order in Elasticsearch")
    void testElasticsearchIndexAndSearch() throws IOException, InterruptedException, SQLException {
        // Create an order
        Order order = orderService.createOrder("CUST-SEARCH", "PROD-SEARCH", 5, 75.00);

        // Index the order in Elasticsearch
        orderSearchService.indexOrder(order);

        // Wait for Elasticsearch to index
        TimeUnit.SECONDS.sleep(1);

        // Search by state
        List<Order> results = orderSearchService.searchByState(OrderState.CREATED);

        assertThat(results).isNotEmpty();
        assertThat(results.stream().anyMatch(o -> o.getCustomerId().contains("CUST-SEARCH"))).isTrue();
    }

    @Test
    @org.junit.jupiter.api.Order(10)
    @DisplayName("Test get non-existent order returns 404")
    void testGetNonExistentOrderReturns404() throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(serverBaseUrl + "/orders/non-existent-id"))
                .GET()
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(404);
    }

    @Test
    @org.junit.jupiter.api.Order(11)
    @DisplayName("Test repository findAll returns orders")
    void testRepositoryFindAll() throws SQLException {
        List<Order> orders = orderRepository.findAll();
        assertThat(orders).isNotEmpty();
    }

    @Test
    @org.junit.jupiter.api.Order(12)
    @DisplayName("Test repository findById returns correct order")
    void testRepositoryFindById() throws SQLException {
        Order order = orderService.createOrder("CUST-FIND", "PROD-FIND", 1, 10.00);

        Optional<Order> found = orderRepository.findById(order.getId());

        assertThat(found).isPresent();
        assertThat(found.get().getCustomerId()).isEqualTo("CUST-FIND");
    }

    private String extractOrderId(String json) {
        // Simple extraction - assumes "id":"<value>" format
        int idIndex = json.indexOf("\"id\"");
        if (idIndex == -1) return "";

        int colonIndex = json.indexOf(":", idIndex);
        int startQuote = json.indexOf("\"", colonIndex + 1);
        int endQuote = json.indexOf("\"", startQuote + 1);

        return json.substring(startQuote + 1, endQuote);
    }
}

