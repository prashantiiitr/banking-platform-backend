# syntax=docker/dockerfile:1
FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY . .
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp package -DskipTests
ARG SERVICE
RUN test -n "$SERVICE" && cp services/$SERVICE/target/$SERVICE-0.1.0-SNAPSHOT.jar /app.jar
FROM eclipse-temurin:21.0.8_9-jre-alpine
RUN addgroup -S banking && adduser -S banking -G banking
WORKDIR /app
COPY --from=build --chown=banking:banking /app.jar app.jar
USER banking
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=65 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
