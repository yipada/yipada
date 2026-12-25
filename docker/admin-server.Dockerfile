# Stage 1: Build with sbt-native-packager
# Runs on the machine that builds: the output is the same for every platform.
# Keep this stage identical in admin-server.Dockerfile and api-server.Dockerfile, so that Docker runs it once.
FROM --platform=$BUILDPLATFORM sbtscala/scala-sbt:eclipse-temurin-21.0.8_9_1.12.0_3.3.7 AS builder
WORKDIR /app
COPY backend/project/build.properties backend/project/plugins.sbt backend/project/Dependencies.scala project/
COPY backend/build.sbt build.sbt
RUN sbt update
COPY backend/modules/ modules/
COPY backend/apps/ apps/
RUN BUILD_TIME=$(date -u +%Y-%m-%dT%H:%M:%SZ) sbt "admin-server/stage; api-server/stage" \
    && mkdir stage \
    && cp -r target/out/jvm/scala-*/admin-server/universal/stage stage/admin-server \
    && cp -r target/out/jvm/scala-*/api-server/universal/stage stage/api-server

# Stage 2: Runtime
FROM eclipse-temurin:25.0.5.1_2-jre-alpine

WORKDIR /app

# Security fixes that are newer than the base image, and bash for the scripts from sbt-native-packager
RUN apk upgrade --no-cache && apk add --no-cache bash

RUN addgroup -S yipada && adduser -S yipada -G yipada && chown yipada:yipada /app
USER yipada

COPY --from=builder --chown=yipada:yipada /app/stage/admin-server/ .

# Extract logback.xml to a writable path so it can be edited at runtime.
# Logback's scan="true" will pick up changes within 30 seconds.
RUN mkdir -p conf && unzip -o lib/*.admin-server*.jar logback.xml -d conf/

EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=3s --start-period=10s --retries=3 \
  CMD wget --no-verbose --tries=1 --spider http://localhost:8080/live || exit 1

ENV JAVA_OPTS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 -Dlogback.configurationFile=/app/conf/logback.xml"

# The release version. Last, because it changes for every release
ARG VERSION=dev
ENV YIPADA_VERSION=${VERSION} SENTRY_RELEASE=${VERSION}

ENTRYPOINT ["bin/admin-server"]
