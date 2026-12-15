FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
COPY api api
COPY src src
RUN mvn -B -DskipTests package
# The compose healthcheck relies on curl being present in this base image.
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/target/emlinha-*.jar app.jar
USER 10001
ENTRYPOINT ["java","-jar","app.jar"]
