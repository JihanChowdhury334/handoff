# Builds the server and the simulator. Pick one with --target.
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY . .
RUN --mount=type=cache,target=/root/.m2 mvn -B -q package -DskipTests

FROM eclipse-temurin:21-jre-alpine AS runtime
RUN adduser -D app
USER app
WORKDIR /app

FROM runtime AS sim
COPY --from=build /src/sim/target/handoff-sim.jar app.jar
ENTRYPOINT ["java", "-Xmx192m", "-jar", "app.jar"]

FROM runtime AS server
COPY --from=build /src/server/target/handoff-server.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=60", "-jar", "app.jar"]
