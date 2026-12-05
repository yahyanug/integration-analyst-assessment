FROM eclipse-temurin:21-jdk-jammy AS build

WORKDIR /src

COPY gradlew build.gradle settings.gradle ./
COPY gradle/ gradle/
COPY api/ api/
COPY src/main/ src/main/

RUN --mount=type=cache,target=/root/.gradle \
    chmod +x gradlew && \
    ./gradlew --no-daemon bootJar


FROM eclipse-temurin:21-jre-jammy

WORKDIR /app

RUN apt-get update && \
    apt-get upgrade -y --no-install-recommends && \
    apt-get install -y --no-install-recommends curl && \
    rm -rf /var/lib/apt/lists/*

COPY --from=build \
    /src/build/libs/integration-analyst-assessment-0.0.1-SNAPSHOT.jar \
    /app/application.jar

USER 10001:10001

EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
    CMD curl -fsS --max-time 4 "http://127.0.0.1:${SERVER_PORT:-8080}/actuator/health/readiness" >/dev/null || exit 1

ENTRYPOINT ["java", "-jar", "/app/application.jar"]
