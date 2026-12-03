# ============================================================
# Multi-stage Dockerfile for Learnzy Backend (Spring Boot / Java 21)
# Ready for Render, Railway, Fly.io, or any Docker host
# ============================================================

# Stage 1: Build executable Spring Boot JAR with Gradle
FROM eclipse-temurin:21-jdk-alpine AS builder
WORKDIR /workspace

# Copy Gradle wrapper & build scripts first for better Docker layer caching
COPY gradlew settings.gradle build.gradle ./
COPY gradle ./gradle

# Normalize CRLF (when developed on Windows) and ensure gradlew is executable
RUN sed -i 's/\r$//' gradlew && chmod +x gradlew

# Pre-download dependencies
RUN ./gradlew dependencies --no-daemon || true

# Copy application source and build fat JAR
COPY src ./src
RUN ./gradlew bootJar -x test --no-daemon \
    && mkdir -p /workspace/dist \
    && find build/libs -maxdepth 1 -type f -name '*.jar' ! -name '*-plain.jar' -exec cp {} /workspace/dist/app.jar \;

# Stage 2: Lightweight Java 21 JRE runtime
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

# Create non-root user for container security
RUN addgroup -S learnzy && adduser -S learnzy -G learnzy
COPY --from=builder /workspace/dist/app.jar /app/app.jar
RUN chown -R learnzy:learnzy /app
USER learnzy

# Render/Railway injects PORT automatically; default to 8081 locally
ENV PORT=8081
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75.0 -XX:+UseSerialGC -Xss256k -Dspring.jmx.enabled=false"
EXPOSE 8081

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar /app/app.jar"]
