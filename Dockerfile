FROM maven:3.9.11-eclipse-temurin-17 AS build
WORKDIR /workspace
COPY pom.xml ./
COPY .mvn .mvn
COPY src src
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp verify

FROM eclipse-temurin:17-jre-jammy AS runtime
RUN groupadd --gid 10001 app && useradd --uid 10001 --gid 10001 --create-home app \
    && mkdir -p /app /data && chown app:app /app /data
WORKDIR /app
COPY --from=build /workspace/target/tcp-probe-service.jar /app/app.jar
USER app
ENV DB_FILE=/data/probe
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=5s --start-period=30s --retries=3 \
    CMD ["java", "-jar", "/app/app.jar", "--check-health", "http://127.0.0.1:8080/health"]
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
