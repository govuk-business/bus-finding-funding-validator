# The funding validator as a container image. See "Run it in Docker" in
# README.md.
#
# Built in stages: the build stage compiles the Java, and the final images
# hold only the Java runtime and the validator. There are two final images from the
# same files:
#
#   web      the validator (the default)
#   release  the release step, which brings the database up to date and stops
#
# The base images are pinned to a digest. Dependabot keeps them up to date
# (see .github/dependabot.yml).

# Stage: compile the Java and build the jar
FROM eclipse-temurin:25-jdk-noble@sha256:e1a6ad3d4280bd8c0e501c240b51c85534caf2322a2ae9156fc64ed263f3892f AS build

WORKDIR /build

# Fetch Gradle first, so this layer is reused until the wrapper changes.
COPY gradlew ./
COPY gradle ./gradle
RUN ./gradlew --no-daemon --version

COPY settings.gradle build.gradle gradle.properties ./
COPY src/main ./src/main

ARG BUILD_NUMBER
RUN BUILD_NUMBER="${BUILD_NUMBER}" ./gradlew --no-daemon bootJar

# Split the jar into layers, so the libraries, which rarely change, are
# stored and downloaded separately from our own code.
RUN java -Djarmode=tools -jar build/libs/app.jar extract --layers --destination extracted

# Stage: what both final images share
FROM eclipse-temurin:25-jre-noble@sha256:22979b66470fe2b26bfe2716793388ddcc131cc6965772f1d0383c8154138fdd AS runtime

ARG BUILD_NUMBER
ARG GIT_REF
ARG GIT_BRANCH

# Every image must say what it was built from.
RUN test -n "$BUILD_NUMBER" || (echo "BUILD_NUMBER not set" && false)
RUN test -n "$GIT_REF" || (echo "GIT_REF not set" && false)
RUN test -n "$GIT_BRANCH" || (echo "GIT_BRANCH not set" && false)

ENV BUILD_NUMBER=${BUILD_NUMBER} \
    GIT_REF=${GIT_REF} \
    GIT_BRANCH=${GIT_BRANCH}

LABEL org.opencontainers.image.title="Funding validator" \
      org.opencontainers.image.source="https://github.com/govuk-business/bus-finding-funding-validator" \
      org.opencontainers.image.revision="${GIT_REF}" \
      org.opencontainers.image.licenses="MIT"

WORKDIR /app

# The files belong to root, and the validator runs as an unprivileged user (1000),
# so it cannot change its own code.
COPY --from=build /build/extracted/dependencies/ ./
COPY --from=build /build/extracted/spring-boot-loader/ ./
COPY --from=build /build/extracted/snapshot-dependencies/ ./
COPY --from=build /build/extracted/application/ ./

USER 1000

# Stage: the release step. Runs the database migrations, then stops.
FROM runtime AS release

CMD ["java", "-XX:+ExitOnOutOfMemoryError", "-jar", "app.jar", "--spring.profiles.active=release"]

# Stage: the validator. Last, so it is what a plain "docker build" makes.
FROM runtime AS web

EXPOSE 8080

# Uses up to three quarters of the container's memory, unless JAVA_TOOL_OPTIONS
# sets a limit, as it must on a platform whose limit Java cannot see.
CMD ["java", "-XX:+ExitOnOutOfMemoryError", "-XX:MaxRAMPercentage=75.0", "-jar", "app.jar"]
