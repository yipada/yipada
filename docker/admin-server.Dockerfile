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
FROM eclipse-temurin:25.0.2_10-jre-alpine

ARG GIT_SHA=unknown
ENV SENTRY_RELEASE=${GIT_SHA}

WORKDIR /app

# sbt-native-packager generates bash scripts
RUN apk add --no-cache bash

RUN addgroup -S yipada && adduser -S yipada -G yipada

COPY --from=builder /app/stage/admin-server/ .

# Extract logback.xml to a writable path so it can be edited at runtime.
# Logback's scan="true" will pick up changes within 30 seconds.
RUN mkdir -p conf && cp lib/*.admin-server*.jar /tmp/app.jar \
    && unzip -o /tmp/app.jar logback.xml -d conf/ \
    && rm /tmp/app.jar

RUN chown -R yipada:yipada /app
USER yipada

EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=3s --start-period=10s --retries=3 \
  CMD wget --no-verbose --tries=1 --spider http://localhost:8080/live || exit 1

ENV JAVA_OPTS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 -Dlogback.configurationFile=/app/conf/logback.xml"
ENTRYPOINT ["bin/admin-server"]
