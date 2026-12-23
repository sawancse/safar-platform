# One image recipe for every Java service, used by docker-compose.mac.yml.
# The JAR is built first on the Mac (scripts/mac/deploy.sh); the build context is
# services/<name>/target. The per-service Dockerfiles are still used by CI.
FROM eclipse-temurin:25-jre
RUN apt-get update && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && useradd --system --create-home safar \
    && mkdir -p /app/uploads /app/pic && chown -R safar /app
WORKDIR /app
USER safar
COPY *-SNAPSHOT.jar app.jar
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=50.0", "-XX:+ExitOnOutOfMemoryError", "-jar", "app.jar"]
