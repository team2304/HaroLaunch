FROM maven:3.9-eclipse-temurin-21-alpine AS build
WORKDIR /workspace
COPY pom.xml .
COPY src ./src
RUN mvn -B -q -DskipTests package

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S harolaunch && adduser -S harolaunch -G harolaunch
COPY --from=build /workspace/target/harolaunch-0.1.0-SNAPSHOT.jar /app/harolaunch.jar
RUN mkdir -p /var/lib/harolaunch/projects && chown -R harolaunch:harolaunch /var/lib/harolaunch
USER harolaunch
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/harolaunch.jar"]
