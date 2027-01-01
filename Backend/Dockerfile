# Builds any of the services: docker build --build-arg SERVICE=job-service .
FROM eclipse-temurin:21-jdk-alpine AS build
ARG SERVICE
WORKDIR /app
COPY ${SERVICE}/.mvn .mvn
COPY ${SERVICE}/mvnw ${SERVICE}/pom.xml ./
RUN sh mvnw -B -q dependency:go-offline
COPY ${SERVICE}/src src
RUN sh mvnw -B -q package -Dmaven.test.skip=true && mv target/*-SNAPSHOT.jar app.jar

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S taskforge && adduser -S taskforge -G taskforge
USER taskforge
COPY --from=build /app/app.jar app.jar
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-jar", "app.jar"]
