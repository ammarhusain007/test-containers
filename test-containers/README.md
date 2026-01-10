# Testcontainers E2E Testing Guide

This guide provides comprehensive documentation for running End-to-End (E2E) integration tests using [Testcontainers](https://www.testcontainers.org/) for the Order Management System.

## Table of Contents

- [Overview](#overview)
- [Prerequisites](#prerequisites)
- [Dependencies](#dependencies)
- [Test Architecture](#test-architecture)
- [Container Configuration](#container-configuration)
- [Running Tests](#running-tests)
- [Test Cases](#test-cases)
- [Troubleshooting](#troubleshooting)

---

## Overview

The E2E tests use Testcontainers to spin up real instances of:
- **Oracle Database** (gvenzl/oracle-free:23-slim-faststart)
- **Elasticsearch** (docker.elastic.co/elasticsearch/elasticsearch:8.17.0)

This ensures tests run against production-like environments without requiring pre-configured external services.

### Two Test Variants

| Test Class                       | Purpose                                        | Maven Phase        |
|----------------------------------|------------------------------------------------|--------------------|
| `OrderManagementE2EWhiteBoxTest` | Tests services directly with Testcontainers    | `test`             |
| `OrderManagementE2EBlackboxTest` | Tests the built Docker image                   | `integration-test` |

### Architecture: Source Code Tests

```
┌─────────────────────────────────────────────────────────────┐
│                    Test Environment                          │
├─────────────────────────────────────────────────────────────┤
│  ┌──────────────┐    ┌─────────────────┐    ┌────────────┐ │
│  │   JUnit 5    │───>│  OrderService   │───>│  Oracle    │ │
│  │   Tests      │    │  OrderController│    │  Container │ │
│  └──────────────┘    └─────────────────┘    └────────────┘ │
│         │                    │                              │
│         │                    ↓                              │
│         │            ┌─────────────────┐                    │
│         └───────────>│  Elasticsearch  │                    │
│                      │  Container      │                    │
│                      └─────────────────┘                    │
└─────────────────────────────────────────────────────────────┘
```

### Architecture: Docker Image Tests

```
┌─────────────────────────────────────────────────────────────┐
│                    Test Environment                          │
├─────────────────────────────────────────────────────────────┤
│  ┌──────────────┐    ┌─────────────────┐    ┌────────────┐ │
│  │   JUnit 5    │───>│  Application    │───>│  Oracle    │ │
│  │   Tests      │    │  Container      │    │  Container │ │
│  │   (HTTP)     │    │  (test-        │    └────────────┘ │
│  └──────────────┘    │   containers:1.0)│                  │
│                      └────────┬────────┘                   │
│                               │                             │
│                               ↓                             │
│                      ┌─────────────────┐                    │
│                      │  Elasticsearch  │                    │
│                      │  Container      │                    │
│                      └─────────────────┘                    │
│                                                             │
│                      [Shared Docker Network]                │
└─────────────────────────────────────────────────────────────┘
```

---

## Prerequisites

### Required Software

| Software       | Version   | Purpose                          |
|----------------|-----------|----------------------------------|
| Java           | 25+       | Runtime environment              |
| Maven          | 3.x       | Build and dependency management  |
| Docker         | 20.10+    | Container runtime                |
| Docker Compose | 2.x       | Optional: manual container setup |

### Docker Configuration

Ensure Docker Desktop (Windows/Mac) or Docker Engine (Linux) is running with sufficient resources:

| Resource | Minimum | Recommended |
|----------|---------|-------------|
| Memory   | 4GB     | 8GB         |
| CPUs     | 2       | 4           |
| Disk     | 20GB    | 50GB        |

### Tested Environment

This project has been tested and verified on the following setup:

| Component        | Version / Details                      |
|------------------|----------------------------------------|
| **OS**           | Windows 11 Pro (64-bit)                |
| **Docker**       | Docker Desktop 4.55.x with WSL2 backend |
| **WSL**          | WSL 2 (Windows Subsystem for Linux)    |
| **Docker Engine**| 29.1.x                                 |

#### Docker Desktop Configuration (Windows)

1. **Enable WSL2 Backend:**
   - Docker Desktop → Settings → General → "Use WSL 2 based engine" ✓

2. **Resource Allocation:**
   - Settings → Resources → WSL Integration → Enable for your distro
   - Allocate at least 4GB RAM and 2 CPUs to WSL2

3. **Verify Installation:**
   ```powershell
   # Check Docker version
   docker --version

   # Verify Docker is running
   docker info

   # Test container execution
   docker run hello-world
   ```

> **Note:** On macOS, use Docker Desktop with the default virtualization. On Linux, use Docker Engine installed natively.

---

## Dependencies

The following Testcontainers dependencies are required in `pom.xml`:

```xml
<!-- Testcontainers Core -->
<dependency>
    <groupId>org.testcontainers</groupId>
    <artifactId>testcontainers</artifactId>
    <version>1.21.4</version>
    <scope>test</scope>
</dependency>

<!-- JUnit 5 Integration -->
<dependency>
    <groupId>org.testcontainers</groupId>
    <artifactId>junit-jupiter</artifactId>
    <version>1.21.4</version>
    <scope>test</scope>
</dependency>

<!-- Oracle Database Container -->
<dependency>
    <groupId>org.testcontainers</groupId>
    <artifactId>oracle-free</artifactId>
    <version>1.21.4</version>
    <scope>test</scope>
</dependency>

<!-- Elasticsearch Container -->
<dependency>
    <groupId>org.testcontainers</groupId>
    <artifactId>elasticsearch</artifactId>
    <version>1.21.4</version>
    <scope>test</scope>
</dependency>

<!-- Testing Frameworks -->
<dependency>
    <groupId>org.junit.jupiter</groupId>
    <artifactId>junit-jupiter</artifactId>
    <version>5.11.4</version>
    <scope>test</scope>
</dependency>

<dependency>
    <groupId>org.assertj</groupId>
    <artifactId>assertj-core</artifactId>
    <version>3.27.3</version>
    <scope>test</scope>
</dependency>
```

### Maven Plugins for Build Pipeline

The following plugins are configured in `pom.xml` to support the test pipeline:

```xml
<!-- Unit Tests + E2E Tests on Source Code -->
<plugin>
    <groupId>org.apache.maven.plugins</groupId>
    <artifactId>maven-surefire-plugin</artifactId>
    <version>3.5.2</version>
    <!-- Runs unit tests and OrderManagementE2ETest in 'test' phase -->
</plugin>

<!-- E2E Tests on Docker Image -->
<plugin>
    <groupId>org.apache.maven.plugins</groupId>
    <artifactId>maven-failsafe-plugin</artifactId>
    <version>3.5.2</version>
    <!-- Runs OrderManagementPrebuiltImageE2ETest in 'integration-test' phase -->
</plugin>

<!-- Docker Image Build -->
<plugin>
    <groupId>io.fabric8</groupId>
    <artifactId>docker-maven-plugin</artifactId>
    <version>0.45.1</version>
    <!-- Builds test-containers:1.0 image in 'pre-integration-test' phase -->
</plugin>
```

---

## Test Architecture

### Test Class Structure

```java
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class OrderManagementE2ETest {
    
    @Container
    static OracleContainer oracleContainer = new OracleContainer(...)
            .withStartupTimeout(Duration.ofMinutes(5));

    @Container
    static ElasticsearchContainer elasticsearchContainer = new ElasticsearchContainer(...)
            .withStartupTimeout(Duration.ofMinutes(3));
    
    // Test methods...
}
```

### Key Annotations

| Annotation                          | Purpose                                         |
|-------------------------------------|-------------------------------------------------|
| `@Testcontainers`                   | Enables Testcontainers JUnit 5 extension        |
| `@Container`                        | Marks container fields for lifecycle management |
| `@TestInstance(PER_CLASS)`          | Share container instances across all tests      |
| `@TestMethodOrder(OrderAnnotation)` | Execute tests in defined order                  |

---

## Container Configuration

### Oracle Container

```java
private static final DockerImageName ORACLE_IMAGE =
        DockerImageName.parse("gvenzl/oracle-free:23-slim-faststart");

@Container
static OracleContainer oracleContainer = new OracleContainer(ORACLE_IMAGE)
        .withDatabaseName("testdb")
        .withUsername("testuser")
        .withPassword("testpass")
        .withStartupTimeout(Duration.ofMinutes(5));
```

**Configuration Options:**

| Option                | Description                           | Default     |
|-----------------------|---------------------------------------|-------------|
| `withDatabaseName()`  | Sets the PDB name                     | `test`      |
| `withUsername()`      | Application user                      | `test`      |
| `withPassword()`      | User password                         | `test`      |
| `withStartupTimeout()`| Max wait time for container readiness | 60 seconds  |

### Elasticsearch Container

```java
private static final DockerImageName ELASTICSEARCH_IMAGE =
        DockerImageName.parse("docker.elastic.co/elasticsearch/elasticsearch:8.17.0");

@Container
static ElasticsearchContainer elasticsearchContainer = new ElasticsearchContainer(ELASTICSEARCH_IMAGE)
        .withEnv("discovery.type", "single-node")
        .withEnv("xpack.security.enabled", "false")
        .withEnv("ES_JAVA_OPTS", "-Xms512m -Xmx512m")
        .withStartupTimeout(Duration.ofMinutes(3));
```

**Environment Variables:**

| Variable                    | Value           | Purpose                        |
|-----------------------------|-----------------|--------------------------------|
| `discovery.type`            | `single-node`   | Run as single-node cluster     |
| `xpack.security.enabled`    | `false`         | Disable security for testing   |
| `ES_JAVA_OPTS`              | `-Xms512m -Xmx512m` | Memory allocation          |

---

## Running Tests

### Build Pipeline Overview

The project uses a 5-step Maven build pipeline:

| Step | Maven Phase           | Plugin              | Description                                    |
|------|-----------------------|---------------------|------------------------------------------------|
| 1    | `compile`             | compiler            | Compile source code                            |
| 2    | `test`                | surefire            | Execute unit tests (excludes `**/e2e/**`)      |
| 3    | `test`                | surefire            | Execute `OrderManagementE2ETest`               |
| 4    | `pre-integration-test`| docker-maven        | Build Docker image (`test-containers:1.0`)     |
| 5    | `integration-test`    | failsafe            | Execute `OrderManagementPrebuiltImageE2ETest`  |

### Using Maven

```bash
# Run complete build pipeline (all 5 steps)
mvn clean verify

# Run only unit tests (step 2)
mvn test -Dtest=!**/e2e/**

# Run E2E tests on source code (steps 2-3)
mvn test

# Build Docker image only (steps 1-4, skip image tests)
mvn pre-integration-test

# Run image tests only (requires image to exist)
mvn failsafe:integration-test -Dit.test=OrderManagementPrebuiltImageE2ETest

# Run specific test class
mvn test -Dtest=OrderManagementE2ETest

# Run with verbose output
mvn test -X

# Skip all tests during build
mvn package -DskipTests
```

### Test Classes

| Test Class                             | Phase              | Description                                    |
|----------------------------------------|--------------------|------------------------------------------------|
| `OrderManagementE2ETest`               | `test`             | E2E tests using services with Testcontainers   |
| `OrderManagementPrebuiltImageE2ETest`  | `integration-test` | E2E tests on built Docker image                |

### Docker Image Testing

The `OrderManagementPrebuiltImageE2ETest` class tests the application as a Docker container:

- Uses the image built by `docker-maven-plugin` (`test-containers:1.0`)
- Configurable via system property: `-Dapp.image.name=your-image:tag`
- Configurable via environment variable: `APP_DOCKER_IMAGE=your-image:tag`

```bash
# Test with custom image
mvn failsafe:integration-test -Dapp.image.name=my-custom-image:latest
```

### Using IDE

1. **IntelliJ IDEA**: Right-click on test class → Run 'OrderManagementE2ETest'
2. **VS Code**: Use Test Explorer or click run button above test methods
3. **Eclipse**: Right-click → Run As → JUnit Test

### Expected Output

```
Tests run: 12, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: ~102s
```

---

## Test Cases

### OrderManagementE2ETest (Source Code Tests)

| Order | Test Name                                | Description                              |
|-------|------------------------------------------|------------------------------------------|
| 1     | `testOracleContainerIsRunning`           | Verify Oracle container startup          |
| 2     | `testElasticsearchContainerIsRunning`    | Verify Elasticsearch container startup   |
| 3     | `testCreateOrderViaHttpApi`              | Create order via REST API                |
| 4     | `testCreateOrderViaService`              | Create order via service layer           |
| 5     | `testGetOrderByIdViaHttpApi`             | Retrieve order by ID via REST API        |
| 6     | `testGetAllOrdersViaHttpApi`             | List all orders via REST API             |
| 7     | `testCancelOrderViaService`              | Cancel order via service layer           |
| 8     | `testCancelOrderViaHttpApi`              | Cancel order via REST API                |
| 9     | `testElasticsearchIndexAndSearch`        | Index and search orders in Elasticsearch |
| 10    | `testGetNonExistentOrderReturns404`      | Verify 404 for missing order             |
| 11    | `testRepositoryFindAll`                  | Test repository findAll method           |
| 12    | `testRepositoryFindById`                 | Test repository findById method          |

### OrderManagementPrebuiltImageE2ETest (Docker Image Tests)

These tests run against the built Docker image (`test-containers:1.0`):

| Order | Test Name                                | Description                              |
|-------|------------------------------------------|------------------------------------------|
| 1     | `testContainersAreRunning`               | Verify all containers are running        |
| 2     | `testApplicationHealthEndpoint`          | Test application HTTP health             |
| 3     | `testCreateOrderViaContainerizedApp`     | Create order via containerized app       |
| 4     | `testSearchOrdersViaContainerizedApp`    | Search orders in containerized app       |

---

## Troubleshooting

### Common Issues and Solutions

#### 1. Docker Not Running

**Symptoms:**
```
Could not find a valid Docker environment
org.testcontainers.dockerclient.DockerClientConfigUtils
```

**Solutions:**
- Start Docker Desktop (Windows/Mac) or Docker daemon (Linux)
- Verify Docker is running: `docker ps`
- On Windows, ensure WSL2 is properly configured
- Check Docker Desktop settings for resource allocation

```bash
# Verify Docker is running
docker info

# Test container pull
docker pull gvenzl/oracle-free:23-slim-faststart
```

---

#### 2. Container Startup Timeout

**Symptoms:**
```
Container startup failed: gvenzl/oracle-free:23-slim-faststart
org.testcontainers.containers.ContainerLaunchException: Timed out waiting for container port to open
```

**Solutions:**

1. **Increase timeout in test configuration:**
```java
.withStartupTimeout(Duration.ofMinutes(10))
```

2. **Check system resources:**
```bash
# Windows (PowerShell)
docker stats --no-stream

# Increase Docker memory allocation in Docker Desktop settings
```

3. **Pull images beforehand:**
```bash
docker pull gvenzl/oracle-free:23-slim-faststart
docker pull docker.elastic.co/elasticsearch/elasticsearch:8.17.0
```

4. **Check disk space:**
```bash
docker system df
docker system prune -a  # Clean unused images/containers
```

---

#### 3. Port Conflicts

**Symptoms:**
```
Bind for 0.0.0.0:8181 failed: port is already allocated
```

**Solutions:**
- Testcontainers uses random ports by default for containers
- Check if another instance is running: `docker ps`
- Stop conflicting containers: `docker stop <container_id>`
- For the HTTP server port (8181), modify the test:

```java
// Use available port
int serverPort = findAvailablePort();
orderController.start("localhost", serverPort);
```

---

#### 4. Oracle Container Memory Issues

**Symptoms:**
```
ORA-04031: unable to allocate memory
Container exited with code 137 (OOM killed)
```

**Solutions:**

1. **Increase Docker memory:**
   - Docker Desktop → Settings → Resources → Memory → Set to 8GB+

2. **Use slim Oracle image:**
```java
DockerImageName.parse("gvenzl/oracle-free:23-slim-faststart")
```

3. **Adjust JVM settings for Elasticsearch:**
```java
.withEnv("ES_JAVA_OPTS", "-Xms256m -Xmx512m")
```

---

#### 5. Elasticsearch Connection Refused

**Symptoms:**
```
java.net.ConnectException: Connection refused
ElasticsearchException: Connection reset by peer
```

**Solutions:**

1. **Wait for container readiness:**
```java
.withStartupTimeout(Duration.ofMinutes(5))
```

2. **Verify security is disabled:**
```java
.withEnv("xpack.security.enabled", "false")
```

3. **Use correct port mapping:**
```java
elasticsearchContainer.getMappedPort(9200)  // Not hardcoded 9200
```

4. **Check container logs:**
```bash
docker logs <elasticsearch_container_id>
```

---

#### 6. Database Connection Issues

**Symptoms:**
```
java.sql.SQLException: ORA-01017: invalid username/password
ORA-12514: TNS:listener does not currently know of service requested
```

**Solutions:**

1. **Use container-provided credentials:**
```java
config.setJdbcUrl(oracleContainer.getJdbcUrl());
config.setUsername(oracleContainer.getUsername());
config.setPassword(oracleContainer.getPassword());
```

2. **Verify container is ready:**
```java
assertThat(oracleContainer.isRunning()).isTrue();
```

3. **Check Oracle driver dependency:**
```xml
<dependency>
    <groupId>com.oracle.database.jdbc</groupId>
    <artifactId>ojdbc11</artifactId>
    <version>23.26.0.0.0</version>
</dependency>
```

---

#### 7. Slow Test Execution

**Symptoms:**
- Tests take more than 5 minutes
- First run is extremely slow

**Solutions:**

1. **Reuse containers across test runs:**
```properties
# In ~/.testcontainers.properties
testcontainers.reuse.enable=true
```

```java
@Container
static OracleContainer oracleContainer = new OracleContainer(ORACLE_IMAGE)
        .withReuse(true);
```

2. **Use parallel test execution:**
```xml
<plugin>
    <groupId>org.apache.maven.plugins</groupId>
    <artifactId>maven-surefire-plugin</artifactId>
    <configuration>
        <parallel>methods</parallel>
        <threadCount>4</threadCount>
    </configuration>
</plugin>
```

3. **Pre-pull images:**
```bash
docker pull gvenzl/oracle-free:23-slim-faststart
docker pull docker.elastic.co/elasticsearch/elasticsearch:8.17.0
```

---

#### 8. Windows-Specific Issues

**Symptoms:**
```
Cannot connect to the Docker daemon at unix:///var/run/docker.sock
npipe:////./pipe/docker_engine - Access denied
```

**Solutions:**

1. **Enable WSL2 backend in Docker Desktop:**
   - Settings → General → Use WSL 2 based engine ✓

2. **Run as Administrator (if required)**

3. **Expose daemon on TCP (advanced):**
   - Settings → General → Expose daemon on tcp://localhost:2375

4. **Set environment variable:**
```powershell
$env:DOCKER_HOST = "npipe:////./pipe/docker_engine"
```

5. **Check Hyper-V is enabled:**
```powershell
Enable-WindowsOptionalFeature -Online -FeatureName Microsoft-Hyper-V -All
```

---

#### 9. Image Pull Failures

**Symptoms:**
```
Unable to pull image: docker.elastic.co/elasticsearch/elasticsearch:8.17.0
manifest unknown: manifest unknown
```

**Solutions:**

1. **Verify image name and tag:**
```bash
docker search gvenzl/oracle-free
docker pull gvenzl/oracle-free:23-slim-faststart
```

2. **Check network/proxy settings:**
```bash
# Set proxy if behind corporate firewall
docker login
```

3. **Use alternative registry:**
```java
DockerImageName.parse("docker.io/gvenzl/oracle-free:23-slim-faststart")
```

---

### Debug Mode

Enable Testcontainers debug logging:

```xml
<!-- log4j2-test.xml -->
<Logger name="org.testcontainers" level="DEBUG" />
<Logger name="com.github.dockerjava" level="DEBUG" />
```

Or via system property:
```bash
mvn test -Dorg.slf4j.simpleLogger.log.org.testcontainers=debug
```

