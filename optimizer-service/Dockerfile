# Se construye desde la raiz del repositorio: docker build -f optimizer-service/Dockerfile .
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
COPY common-events/pom.xml common-events/
COPY route-api/pom.xml route-api/
COPY optimizer-service/pom.xml optimizer-service/
COPY e2e-tests/pom.xml e2e-tests/
RUN mvn -B -q -pl optimizer-service -am dependency:go-offline
COPY common-events common-events
COPY optimizer-service optimizer-service
RUN mvn -B -q -pl optimizer-service -am package -DskipTests

FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 app
USER app
COPY --from=build /src/optimizer-service/target/optimizer-service-*-exec.jar /app/app.jar
EXPOSE 8081
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=70", "-jar", "/app/app.jar"]
