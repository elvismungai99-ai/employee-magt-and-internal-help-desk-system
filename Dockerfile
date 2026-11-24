# Stage 1: Build JAR with Maven from repository root (Java 21 LTS)
FROM eclipse-temurin:21-jdk-alpine AS builder
WORKDIR /workspace

COPY backend/mvnw backend/
COPY backend/.mvn backend/.mvn
COPY backend/pom.xml backend/
WORKDIR /workspace/backend
RUN chmod +x mvnw && ./mvnw -B dependency:go-offline

COPY backend/src src
RUN ./mvnw -B clean package -DskipTests

# Stage 2: Minimal Hardened Runtime Image (Java 21 LTS)
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

RUN addgroup -S appgroup && adduser -S appuser -G appgroup \
    && mkdir -p /app/uploads/leave /app/uploads/tickets \
    && chown -R appuser:appgroup /app

COPY --from=builder --chown=appuser:appgroup /workspace/backend/target/*.jar app.jar
USER appuser

ENV PORT=8080
ENV JAVA_OPTS="-Xms64m -Xmx256m -XX:MaxMetaspaceSize=180m -XX:+UseSerialGC -Xss256k"
EXPOSE 8080 10000

HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
  CMD sh -c 'wget -q --spider http://127.0.0.1:${PORT:-8080}/actuator/health || exit 1'

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -Dserver.port=${PORT:-8080} -Djava.security.egd=file:/dev/./urandom -jar app.jar"]
