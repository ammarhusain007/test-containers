package containers.e2e;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.json.jackson.JacksonJsonpMapper;
import co.elastic.clients.transport.ElasticsearchTransport;
import co.elastic.clients.transport.rest_client.RestClientTransport;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import containers.model.Order;
import org.apache.http.HttpHost;
import org.elasticsearch.client.RestClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.elasticsearch.ElasticsearchContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.oracle.OracleContainer;
import org.testcontainers.utility.DockerImageName;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-End Integration Tests using a pre-built Docker image.
 *
 * This variant uses a pre-built Docker image from a registry.
 * This is useful for:
 * - CI/CD pipelines where the image is built separately
 * - Testing published images
 * - Faster test execution (no build step)
 *
 * To use this test:
 * 1. Build the Docker image: docker build -t order-management-app:latest .
 * 2. Or pull from registry: docker pull your-registry/order-management-app:latest
 * 3. Set the image name via environment variable or update the constant below
 *
 * Environment variable: APP_DOCKER_IMAGE (default: test-containers:1.0)
 * System property: app.image.name (used by Maven failsafe plugin)
 */
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class OrderManagementE2EBlackboxTest {

    // Configure via system property (Maven), environment variable, or use default
    private static final String APP_IMAGE = System.getProperty("app.image.name",
            System.getenv().getOrDefault("APP_DOCKER_IMAGE", "test-containers:1.0"));

    private static final DockerImageName ELASTICSEARCH_IMAGE =
            DockerImageName.parse("docker.elastic.co/elasticsearch/elasticsearch:8.17.0");
    private static final DockerImageName ORACLE_IMAGE =
            DockerImageName.parse("gvenzl/oracle-free:23-slim-faststart");

    // Shared network for all containers
    private static final Network network = Network.newNetwork();

    @Container
    static OracleContainer oracleContainer = new OracleContainer(ORACLE_IMAGE)
            .withCreateContainerCmdModifier(cmd -> cmd.withName("e2e-bb-oracle-db"))
            .withDatabaseName("testdb")
            .withUsername("testuser")
            .withPassword("testpass")
            .withNetwork(network)
            .withNetworkAliases("oracle-db")
            .withStartupTimeout(Duration.ofMinutes(5));

    @Container
    static ElasticsearchContainer elasticsearchContainer = new ElasticsearchContainer(ELASTICSEARCH_IMAGE)
            .withCreateContainerCmdModifier(cmd -> cmd.withName("e2e-bb-elasticsearch"))
            .withEnv("discovery.type", "single-node")
            .withEnv("xpack.security.enabled", "false")
            .withEnv("ES_JAVA_OPTS", "-Xms512m -Xmx512m")
            .withNetwork(network)
            .withNetworkAliases("elasticsearch")
            .withStartupTimeout(Duration.ofMinutes(3));

    // Application container - using pre-built image
    @Container
    static GenericContainer<?> applicationContainer = new GenericContainer<>(DockerImageName.parse(APP_IMAGE))
            .withCreateContainerCmdModifier(cmd -> cmd.withName("e2e-bb-test-container-app"))
            .withExposedPorts(8080)
            .withNetwork(network)
            .withNetworkAliases("app")
            .dependsOn(oracleContainer, elasticsearchContainer)
            .withEnv("SERVER_HOST", "0.0.0.0")
            .withEnv("SERVER_PORT", "8080")
            .withEnv("DB_URL", "jdbc:oracle:thin:@//oracle-db:1521/testdb")
            .withEnv("DB_USERNAME", "testuser")
            .withEnv("DB_PASSWORD", "testpass")
            .withEnv("ELASTICSEARCH_HOST", "elasticsearch")
            .withEnv("ELASTICSEARCH_PORT", "9200")
            .waitingFor(Wait.forHttp("/orders")
                    .forPort(8080)
                    .forStatusCode(200)
                    .withStartupTimeout(Duration.ofMinutes(2)));

    private HttpClient httpClient;
    private String applicationBaseUrl;
    private ElasticsearchClient elasticsearchClient;
    private RestClient restClient;
    private ObjectMapper objectMapper;

    @BeforeAll
    void setUp() throws Exception {
        httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();

        applicationBaseUrl = String.format("http://%s:%d",
                applicationContainer.getHost(),
                applicationContainer.getMappedPort(8080));

        elasticsearchClient = createElasticsearchClient();
        createOrdersIndex();

        objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());

        waitForApplicationReady();
    }

    @AfterAll
    void tearDown() {
        if (restClient != null) {
            try {
                restClient.close();
            } catch (IOException e) {
                // Ignore
            }
        }
        network.close();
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

    private void waitForApplicationReady() throws InterruptedException {
        int maxRetries = 30;
        for (int i = 0; i < maxRetries; i++) {
            try {
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create(applicationBaseUrl + "/orders"))
                        .GET()
                        .build();
                HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() == 200) {
                    return;
                }
            } catch (Exception e) {
                // Continue waiting
            }
            TimeUnit.SECONDS.sleep(2);
        }
        throw new RuntimeException("Application did not become ready in time");
    }

    @Test
    @org.junit.jupiter.api.Order(1)
    @DisplayName("Test all containers are running")
    void testContainersAreRunning() {
        assertThat(oracleContainer.isRunning()).isTrue();
        assertThat(elasticsearchContainer.isRunning()).isTrue();
        assertThat(applicationContainer.isRunning()).isTrue();
    }

    @Test
    @org.junit.jupiter.api.Order(2)
    @DisplayName("Create and get order via HTTP API")
    void testCreateAndGetOrder() throws IOException, InterruptedException {
        String orderJson = """
                {
                    "customerId": "CUST-PREBUILT-001",
                    "productId": "PROD-PREBUILT-001",
                    "quantity": 3,
                    "totalAmount": 99.99
                }
                """;

        HttpRequest createRequest = HttpRequest.newBuilder()
                .uri(URI.create(applicationBaseUrl + "/orders"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(orderJson))
                .build();

        HttpResponse<String> createResponse = httpClient.send(createRequest, HttpResponse.BodyHandlers.ofString());

        assertThat(createResponse.statusCode()).isEqualTo(201);
        String orderId = extractOrderId(createResponse.body());

        // Get the order
        HttpRequest getRequest = HttpRequest.newBuilder()
                .uri(URI.create(applicationBaseUrl + "/orders/" + orderId))
                .GET()
                .build();

        HttpResponse<String> getResponse = httpClient.send(getRequest, HttpResponse.BodyHandlers.ofString());

        assertThat(getResponse.statusCode()).isEqualTo(200);
        assertThat(getResponse.body()).contains("CUST-PREBUILT-001");
    }

    @Test
    @org.junit.jupiter.api.Order(3)
    @DisplayName("Get all orders via HTTP API")
    void testGetAllOrders() throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(applicationBaseUrl + "/orders"))
                .GET()
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        List<Order> orders = objectMapper.readValue(response.body(),
                objectMapper.getTypeFactory().constructCollectionType(List.class, Order.class));

        assertThat(orders).isNotEmpty();
    }

    @Test
    @org.junit.jupiter.api.Order(4)
    @DisplayName("Cancel order via HTTP API")
    void testCancelOrder() throws IOException, InterruptedException {
        // Create an order
        String orderJson = """
                {
                    "customerId": "CUST-CANCEL-PREBUILT",
                    "productId": "PROD-CANCEL-PREBUILT",
                    "quantity": 1,
                    "totalAmount": 20.00
                }
                """;

        HttpRequest createRequest = HttpRequest.newBuilder()
                .uri(URI.create(applicationBaseUrl + "/orders"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(orderJson))
                .build();

        HttpResponse<String> createResponse = httpClient.send(createRequest, HttpResponse.BodyHandlers.ofString());
        String orderId = extractOrderId(createResponse.body());

        // Cancel the order
        HttpRequest cancelRequest = HttpRequest.newBuilder()
                .uri(URI.create(applicationBaseUrl + "/orders/" + orderId + "/cancel"))
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();

        HttpResponse<String> cancelResponse = httpClient.send(cancelRequest, HttpResponse.BodyHandlers.ofString());

        assertThat(cancelResponse.statusCode()).isEqualTo(200);
    }

    private String extractOrderId(String json) {
        int idIndex = json.indexOf("\"id\"");
        if (idIndex == -1) return "";

        int colonIndex = json.indexOf(":", idIndex);
        int startQuote = json.indexOf("\"", colonIndex + 1);
        int endQuote = json.indexOf("\"", startQuote + 1);

        return json.substring(startQuote + 1, endQuote);
    }
}

