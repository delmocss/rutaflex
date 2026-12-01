# Se construye desde la raiz del repositorio: docker build -f route-api/Dockerfile .
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
COPY common-events/pom.xml common-events/
COPY route-api/pom.xml route-api/
COPY optimizer-service/pom.xml optimizer-service/
COPY e2e-tests/pom.xml e2e-tests/
RUN mvn -B -q -pl route-api -am dependency:go-offline
COPY common-events common-events
COPY route-api route-api
RUN mvn -B -q -pl route-api -am package -DskipTests

FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 app
USER app
COPY --from=build /src/route-api/target/route-api-*-exec.jar /app/app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=70", "-jar", "/app/app.jar"]
