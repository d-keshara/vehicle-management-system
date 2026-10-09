# How Render builds and runs the backend. Two stages:
#   1. "build": a throwaway image with Maven + JDK 17 compiles the code into one .jar
#   2. "run":   a small image with only Java 17 runs that .jar
# The final image doesn't carry Maven or the source code, so it is smaller.

# ---- Stage 1: build ----
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app
# Download dependencies first (this layer is cached until pom.xml changes)
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B package -DskipTests

# ---- Stage 2: run ----
FROM eclipse-temurin:17-jre
WORKDIR /app
# The workshop runs on Sri Lanka time (the server would otherwise be on UTC)
ENV TZ=Asia/Colombo
COPY --from=build /app/target/*.jar app.jar
# Render's free server has 512 MB: let Java use at most 75% of it
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+UseSerialGC -Xss512k"
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
