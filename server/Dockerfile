# syntax=docker/dockerfile:1
# One Dockerfile for every server module: docker build --build-arg MODULE=user-service ./server
FROM maven:3.10-amazoncorretto-25 AS build
ARG MODULE
WORKDIR /src
COPY . .
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -q -pl ${MODULE} -am package -DskipTests

FROM eclipse-temurin:25-jre-noble
ARG MODULE
WORKDIR /app
COPY --from=build /src/${MODULE}/target/${MODULE}.jar app.jar
ENV LOG_DIR=/logs \
    JAVA_OPTS="-XX:MaxRAMPercentage=75 --enable-native-access=ALL-UNNAMED --sun-misc-unsafe-memory-access=allow"
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
