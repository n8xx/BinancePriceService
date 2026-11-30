# --- Build stage: compile and package the jar with the Maven wrapper ---
FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace

# Dependencies first: this layer is cached and only rebuilt when pom.xml changes
COPY mvnw pom.xml ./
COPY .mvn .mvn
RUN chmod +x mvnw && ./mvnw -B -q dependency:go-offline

COPY src src
# Tests are skipped here because they need Docker (Testcontainers); CI runs them on every PR
RUN ./mvnw -B -q package -DskipTests \
    && cp target/binance-price-service-*.jar app.jar

# --- Runtime stage: only a JRE and the jar ---
FROM eclipse-temurin:21-jre
WORKDIR /app

# Don't run as root
RUN groupadd --system app && useradd --system --gid app app
USER app

COPY --from=build /workspace/app.jar app.jar

EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
