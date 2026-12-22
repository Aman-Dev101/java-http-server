FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
COPY src ./src
RUN mvn -B -q clean package -DskipTests

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/target/classes ./classes
COPY public ./public
USER 1000
EXPOSE 8080
ENTRYPOINT ["java", "-cp", "classes", "io.github.amandev101.httpserver.Main"]