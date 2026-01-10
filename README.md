# Order Management System with CDC

A comprehensive order management system built with Java 25 that demonstrates Change Data Capture (CDC) using Debezium, Oracle Database, and Elasticsearch integration.

For E2E testing & test-containers setup, refer to the [test-containers README](./test-containers/README.md).

## Architecture Overview

```
┌─────────────┐      ┌──────────────┐      ┌─────────────┐
│   HTTP      │ ───> │   Order      │ ───> │   Oracle    │
│   Client    │      │   Service    │      │   Database  │
└─────────────┘      └──────────────┘      └──────┬──────┘
                            │                      │
                            │                      │ CDC Events
                            │                      ↓
                            │              ┌──────────────┐
                            │              │  Debezium    │
                            │              │  Embedded    │
                            │              └──────┬───────┘
                            │                     │
                            │ Search Query        │ Index
                            ↓                     ↓
                     ┌──────────────────────────────┐
                     │      Elasticsearch          │
                     └──────────────────────────────┘
```

## Features

- **Order State Management**: Orders transition through states: Created → Paid → Confirmed → Shipped → Closed
- **Order Cancellation**: Orders can be cancelled at any state (except Closed/Cancelled)
- **CDC Integration**: Real-time change data capture from Oracle to Elasticsearch
- **Search Functionality**: Search orders by state, or customer ID via Elasticsearch
- **No Framework**: Pure Java implementation without Spring or other frameworks
- **RESTful API**: Undertow-based HTTP server for order operations

## Technology Stack

- **Java 25**
- **Oracle Database** (JDBC)
- **HikariCP** (Connection Pooling)
- **Debezium Embedded** (CDC)
- **Elasticsearch 8.x** (Search)
- **Undertow** (HTTP Server)
- **Gson** (JSON Processing)
- **Log4j2** (Logging)

## Prerequisites

1. Java 25 or higher
2. Maven 3.x
3. Oracle Database 19c or higher (with LogMiner enabled for CDC)
4. Elasticsearch 8.x running on localhost:9200
5. Oracle user with necessary CDC permissions

## Database Setup

Refer `enable-archivelog.sql` and `setup-oracle-complete.sql` for enabling LogMiner and setting up the `ORDERS` table.

## Configuration

Update `src/main/resources/application.properties`:

## Build and Run

### Quick Build (Skip Tests)
```bash
# Build the project without running tests
mvn clean package -DskipTests
```

### Full Build with 5-Step Pipeline

The project uses a comprehensive build pipeline:

| Step | Phase                 | Description                                      |
|------|-----------------------|--------------------------------------------------|
| 1    | `compile`             | Compile source code                              |
| 2    | `test`                | Execute unit tests (excludes e2e tests)          |
| 3    | `test`                | Execute E2E tests with Testcontainers            |
| 4    | `pre-integration-test`| Build Docker image (`test-containers:1.0`)       |
| 5    | `integration-test`    | Execute E2E tests on the built Docker image      |

```bash
# Run complete build pipeline with all tests
mvn clean verify

# Run up to unit tests only
mvn clean test -Dtest=!**/e2e/**

# Run up to E2E tests (without image tests)
mvn clean test

# Build Docker image and run image tests
mvn clean verify
```

### Run the Application

```bash
# Run using Maven
mvn exec:java -Dexec.mainClass="containers.Application"

# Or run the JAR directly (after build)
java -cp "target/test-containers-1.0.jar;target/dependency/*" containers.Application
```



## How It Works

### Order Lifecycle

1. **Create**: Order is created with state `CREATED`
2. **Pay**: Transition to `PAID` after payment
3. **Confirm**: Transition to `CONFIRMED` after order confirmation
4. **Ship**: Transition to `SHIPPED` when order is shipped
5. **Close**: Transition to `CLOSED` when delivered
6. **Cancel**: Can be `CANCELLED` at any point before closure

### CDC Flow

1. Order is created/updated in Oracle Database
2. Oracle LogMiner captures the change
3. Debezium Embedded reads the change event
4. Change is processed and transformed into Order object
5. Order is indexed in Elasticsearch
6. Search queries hit Elasticsearch instead of Oracle

## Testing

### Test Types

The project includes two types of E2E tests:

1. **OrderManagementE2EWhiteBoxTest** - Tests the application services directly with Testcontainers
   - Runs in `test` phase
   - Uses Oracle and Elasticsearch containers
   - Tests service layer, repository, and HTTP API (**WhiteBox**)

2. **OrderManagementE2EBlackboxTest** - Tests the packaged Docker image
   - Runs in `integration-test` phase (after Docker image is built)
   - Uses the built `test-containers:1.0` image
   - Tests the complete containerized application (**BlackBox**)

### Running Tests

```bash
# Run all tests (unit + E2E + image tests)
mvn clean verify

# Run only unit tests
mvn clean test -Dtest=!**/e2e/**

# Run E2E tests (excludes image tests)
mvn clean test

# Run image tests only (requires Docker image to exist)
mvn failsafe:integration-test -Dit.test=OrderManagementE2EBlackboxTest
```

### Example Test Flow

```bash
# 1. Create an order
curl -X POST http://localhost:8080/orders \
  -H "Content-Type: application/json" \
  -d '{
    "customerId": "CUST001",
    "productId": "PROD001",
    "quantity": 2,
    "totalAmount": 99.99
  }'

# Save the returned order ID

# 2. Update order state to PAID
curl -X PUT http://localhost:8080/orders/{orderId}/state \
  -H "Content-Type: application/json" \
  -d '{"state": "PAID"}'

# 3. Update to CONFIRMED
curl -X PUT http://localhost:8080/orders/{orderId}/state \
  -H "Content-Type: application/json" \
  -d '{"state": "CONFIRMED"}'

# 4. Update to SHIPPED
curl -X PUT http://localhost:8080/orders/{orderId}/state \
  -H "Content-Type: application/json" \
  -d '{"state": "SHIPPED"}'

# 5. Update to CLOSED
curl -X PUT http://localhost:8080/orders/{orderId}/state \
  -H "Content-Type: application/json" \
  -d '{"state": "CLOSED"}'

# 6. Search for paid orders (wait a few seconds for CDC to index)
curl http://localhost:8080/orders/search?state=CLOSED
```

## Project Structure

```
src/main/java/containers/
├── Application.java                    # Main application entry point
├── model/
│   ├── Order.java                      # Order entity
│   └── OrderState.java                 # Order state enum
├── repository/
│   ├── DataSourceProvider.java         # HikariCP DataSource
│   └── OrderRepository.java            # Order data access
├── service/
│   └── OrderService.java               # Business logic
├── controller/
│   ├── OrderController.java            # HTTP endpoints
│   └── LocalDateTimeAdapter.java       # Gson adapter
├── elasticsearch/
│   ├── ElasticsearchClientProvider.java # ES client
│   └── OrderSearchService.java         # Search operations
└── cdc/
    └── DebeziumCDCConsumer.java        # CDC event consumer
```