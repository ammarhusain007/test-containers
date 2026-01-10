# Build stage
FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /app
COPY pom.xml .
COPY src ./src
RUN mvn clean package -DskipTests

# Runtime stage
FROM eclipse-temurin:25-jre
WORKDIR /app

# Copy the built JAR and dependencies
COPY --from=build /app/target/test-containers-1.0.jar app.jar
COPY --from=build /app/target/dependency/ ./lib/

# Expose the application port
EXPOSE 8080

# Health check
HEALTHCHECK --interval=10s --timeout=5s --start-period=30s --retries=3 \
    CMD curl -f http://localhost:8080/orders || exit 1

# Run the application with dependencies on classpath
ENTRYPOINT ["java", "-cp", "app.jar:lib/*", "containers.Application"]

