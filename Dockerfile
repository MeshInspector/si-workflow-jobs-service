FROM gradle:8.13-jdk21 AS builder
WORKDIR /app

# copy everything except what .dockerignore excludes
COPY . .

RUN chmod +x ./gradlew

# Build optimized JIT jar
RUN ./gradlew optimizedJitJarAll --no-daemon

FROM eclipse-temurin:21-jre
WORKDIR /app

COPY --from=builder /app/build/libs/workflow-jobs-service-1.0.0-all-optimized.jar app.jar

ADD https://download.newrelic.com/newrelic/java-agent/newrelic-agent/current/newrelic-agent.jar /newrelic/newrelic.jar
COPY newrelic/newrelic.yml /newrelic/newrelic.yml

ENV NEW_RELIC_APPLICATION_LOGGING_ENABLED=true
ENV NEW_RELIC_APPLICATION_LOGGING_FORWARDING_ENABLED=true
ENV NEW_RELIC_LOG_FILE_NAME=STDOUT
ENV NEW_RELIC_LOG_LEVEL=warn

# glibc allows up to 8 malloc arenas per core; fragmentation across them inflates JVM native memory (RSS) in small containers
ENV MALLOC_ARENA_MAX=2

COPY entrypoint.sh /app/entrypoint.sh
RUN chmod +x /app/entrypoint.sh

EXPOSE 8080
ENTRYPOINT ["/app/entrypoint.sh"]
