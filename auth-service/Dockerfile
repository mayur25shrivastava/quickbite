# Build from the repository root:  docker build -f auth-service/Dockerfile -t quickbite/auth-service .
# (docker-compose does this for you; see docker-compose.yml)

FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
# The whole repo is copied (.dockerignore keeps target/, .git, node_modules out) because Maven needs every module's
# pom.xml to load the multi-module build, and the service needs its sibling modules' sources.
COPY . .
# -am also builds the modules this service depends on. Tests run separately (mvn verify), not during the image build.
RUN mvn -B -q -pl auth-service -am -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --no-create-home appuser
COPY --from=build /build/auth-service/target/auth-service-*.jar app.jar
USER appuser
EXPOSE 8081
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
