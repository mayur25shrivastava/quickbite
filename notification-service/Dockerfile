# Build from the repository root:  docker build -f notification-service/Dockerfile -t quickbite/notification-service .
# (docker-compose does this for you; see docker-compose.yml)

FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
# The whole repo is copied (.dockerignore keeps target/, .git, node_modules out) because Maven needs every module's
# pom.xml to load the multi-module build, and the service needs its sibling modules' sources.
COPY . .
# -am also builds the modules this service depends on. Tests run separately (mvn verify), not during the image build.
RUN mvn -B -q -pl notification-service -am -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --no-create-home appuser
COPY --from=build /build/notification-service/target/notification-service-*.jar app.jar
USER appuser
EXPOSE 8086
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
