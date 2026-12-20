# syntax=docker/dockerfile:1
# One Dockerfile for every server module:  --build-arg MODULE=user-service
#
# The build stage does not use MODULE, so it is identical for all services: the first image runs
# Maven once for the whole project and every other service reuses that cached layer.
FROM docker.io/library/maven:3.10-amazoncorretto-25 AS build
WORKDIR /src
# poms first: dependency downloads are cached until a pom changes
COPY pom.xml .
COPY common/pom.xml common/
COPY exchange-simulator/pom.xml exchange-simulator/
COPY ingest-service/pom.xml ingest-service/
COPY market-data-service/pom.xml market-data-service/
COPY user-service/pom.xml user-service/
COPY stream-gateway/pom.xml stream-gateway/
COPY api-gateway/pom.xml api-gateway/
COPY load-tester/pom.xml load-tester/
RUN --mount=type=cache,target=/root/.m2 mvn -B -q dependency:go-offline -DexcludeArtifactIds=common || true
COPY . .
RUN --mount=type=cache,target=/root/.m2 mvn -B -q package -DskipTests

FROM docker.io/library/eclipse-temurin:25-jre-noble
ARG MODULE
WORKDIR /app
COPY --from=build /src/${MODULE}/target/${MODULE}.jar app.jar
ENV LOG_DIR=/logs \
    JAVA_OPTS="-XX:MaxRAMPercentage=50 -XX:+UseSerialGC -XX:MaxMetaspaceSize=128m -XX:ReservedCodeCacheSize=64m -XX:MaxDirectMemorySize=64m -Xss512k --enable-native-access=ALL-UNNAMED --sun-misc-unsafe-memory-access=allow"
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
