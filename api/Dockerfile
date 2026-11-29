# Build context: the repository root.  docker build -f api/Dockerfile .
FROM eclipse-temurin:21-jdk@sha256:8ad118b146aa92da815b576441acd6b42b38236797ad0b6edc8c200b85bb0734 AS build
WORKDIR /src/api
COPY api/gradlew ./
COPY api/gradle gradle
# Fetches the Gradle distribution in a layer of its own, so a source change does not download it again.
RUN ./gradlew --no-daemon --version
COPY api/settings.gradle api/build.gradle api/gradle.properties ./
COPY api/src src
RUN ./gradlew --no-daemon quarkusBuild -x test

# Pinned by digest (a manifest list). To move the pin, read what the tag resolves to now in the "Print the
# digest of the api runtime base image" step of the images job (.github/workflows/deploy.yml), review it,
# and replace the digest here.
FROM registry.access.redhat.com/ubi9/openjdk-21-runtime:1.23@sha256:14e5af876865b25abdc15c137dd30e68b3394aaee18e26bd1777036a52a907c5
ENV LANGUAGE='en_US:en'
# Four layers, so a code change does not re-copy the libraries.
COPY --from=build --chown=185 /src/api/build/quarkus-app/lib/ /deployments/lib/
COPY --from=build --chown=185 /src/api/build/quarkus-app/*.jar /deployments/
COPY --from=build --chown=185 /src/api/build/quarkus-app/app/ /deployments/app/
COPY --from=build --chown=185 /src/api/build/quarkus-app/quarkus/ /deployments/quarkus/
EXPOSE 8080
# Only /tmp needs to be writable (an emptyDir).
USER 185
ENV JAVA_OPTS_APPEND="-Dquarkus.http.host=0.0.0.0 -Djava.util.logging.manager=org.jboss.logmanager.LogManager" \
    JAVA_APP_JAR="/deployments/quarkus-run.jar"
ENTRYPOINT ["/opt/jboss/container/java/run/run-java.sh"]
