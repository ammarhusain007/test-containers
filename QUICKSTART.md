# Quick Start Guide - Order Management System

## Prerequisites

1. **Java 25** - Download from [Oracle](https://www.oracle.com/java/technologies/downloads/)
2. **Maven 3.x** - Download from [Apache Maven](https://maven.apache.org/download.cgi)
3. **Docker Desktop** (for running Oracle and Elasticsearch)

## Step 1: Start Infrastructure

Start Oracle Database and Elasticsearch using Docker Compose:

```powershell
docker-compose up -d
```

Wait for services to be healthy (approximately 2-3 minutes):

```powershell
docker-compose ps
```

## Step 2: Check Oracle Database

Connect to Oracle as SYSDBA:

```powershell
docker exec -it oracle-db sqlplus sys/OraclePassword123@localhost:1521/XE as sysdba
```

## Step 3: Verify Elasticsearch

Check Elasticsearch is running:

```powershell
curl http://localhost:9200
```

You should see Elasticsearch cluster information.

## Step 4: Update Configuration

Edit `src/main/resources/application.properties` if needed:

```properties
# Update these if your setup differs
db.url=jdbc:oracle:thin:@//localhost:1521/XEPDB1
db.username=orderuser
db.password=orderpass

elasticsearch.host=localhost
elasticsearch.port=9200
```

## Step 5: Build the Project

```powershell
# Quick build (skip tests)
mvn clean package -DskipTests

# Full build with all tests
mvn clean verify
```

### Build Pipeline Steps

When running `mvn verify`, the following steps execute:

1. **Compile** - Compile source code
2. **Unit Tests** - Run unit tests (excludes e2e)
3. **E2E Tests** - Run Testcontainers E2E tests
4. **Package** - Create JAR and copy dependencies
5. **Docker Build** - Build `test-containers:1.0` image
6. **Image Tests** - Run E2E tests on Docker image

## Step 6: Run the Application

```powershell
mvn exec:java -Dexec.mainClass="containers.Application"
```

Or run the JAR directly (Windows):

```powershell
java -cp "target/test-containers-1.0.jar;target/dependency/*" containers.Application
```

Or run via Docker (after build):

```powershell
docker run -p 8080:8080 `
  -e DB_URL=jdbc:oracle:thin:@//host.docker.internal:1521/XEPDB1 `
  -e DB_USERNAME=orderuser `
  -e DB_PASSWORD=orderpass `
  -e ELASTICSEARCH_HOST=host.docker.internal `
  -e ELASTICSEARCH_PORT=9200 `
  test-containers:1.0
```

You should see:

```
Order Management System started successfully on localhost:8080
Press Ctrl+C to shutdown
```

## Step 7: Test the API

### Manual curl Commands

Create an order:

```bash
curl -X POST http://localhost:8080/orders \
  -H "Content-Type: application/json" \
  -d '{
    "customerId": "CUST001",
    "productId": "PROD001",
    "quantity": 5,
    "totalAmount": 199.99
  }'
```

Update order state:

```bash
# Save the order ID from the previous response
curl -X PUT http://localhost:8080/orders/{ORDER_ID}/state \
  -H "Content-Type: application/json" \
  -d '{"state": "PAID"}'
```

Search orders (wait a few seconds for CDC to sync):

```bash
curl http://localhost:8080/orders/search?state=PAID
```

## Step 8: Monitor the Flow

1. **Create/Update Order** → Saved to Oracle Database
2. **Oracle LogMiner** → Captures change events
3. **Debezium** → Reads CDC events from Oracle
4. **Elasticsearch** → Indexed for search
5. **Search API** → Queries Elasticsearch (not Oracle)

Check application logs to see:
- Order saved messages
- CDC event processing
- Elasticsearch indexing

## Troubleshooting

### Oracle Connection Issues

```powershell
# Check Oracle is running
docker logs oracle-db

# Test connection
sqlplus orderuser/orderpass@localhost:1521/XE
```

### Elasticsearch Issues

```powershell
# Check Elasticsearch
curl http://localhost:9200/_cluster/health

# Check if orders index exists
curl http://localhost:9200/orders
```

### CDC Not Working

1. Verify supplemental logging is enabled
2. Check Debezium permissions
3. Review application logs for errors
4. Ensure table name matches configuration

### Application Won't Start

```powershell
# Clean and rebuild
mvn clean install

# Check Java version
java -version

# Should show Java 25
```

## Cleanup

Stop and remove containers:

```powershell
docker-compose down -v
```

## Architecture Diagram

```
Client
  │
  ↓
[HTTP API] ←→ [Order Service] ←→ [Oracle DB]
  │                                    │
  │                                    ↓
  │                            [LogMiner CDC]
  │                                    │
  │                                    ↓
  │                              [Debezium]
  │                                    │
  ↓                                    ↓
[Search API] ←─────────────────→ [Elasticsearch]
```