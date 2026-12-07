# syntax=docker/dockerfile:1.7

# Small-host container defaults with Postgres on the same host.
# Default image is linux/amd64. Capacity requires workload measurements.
# The JVM assumes a ~1.15g cgroup (see docker-compose.prod.yml).
# For an ARM host: docker build --platform linux/arm64 -t sacco-lms .

ARG RENDER=false

FROM node:22-alpine AS styles
WORKDIR /workspace
COPY package.json package-lock.json ./
RUN npm ci --ignore-scripts
COPY tailwind.config.js ./
COPY src ./src
RUN npm run tailwind:build

FROM maven:3.9.11-eclipse-temurin-25 AS build

WORKDIR /workspace

COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -Dmaven.test.skip=true dependency:go-offline

COPY src ./src
COPY --from=styles /workspace/src/main/resources/static/css/tailwind.css ./src/main/resources/static/css/tailwind.css
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -Dmaven.test.skip=true package

FROM build AS render-auth-pages

# Compile authentication JSPs during the Render build while retaining the WAR document root.
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B dependency:copy -Dartifact=org.apache.ant:ant:1.10.15 -DoutputDirectory=/tmp/jsp-tools \
    && mkdir /distribution \
    && cd /distribution \
    && jar xf /workspace/target/ROOT.war WEB-INF \
    && java -cp '/tmp/jsp-tools/*:WEB-INF/classes:WEB-INF/lib/*:WEB-INF/lib-provided/*' \
       org.apache.jasper.JspC -uriroot . -compile -die1 -p com.sacco.jsp \
       -d WEB-INF/classes WEB-INF/jsp/login.jsp WEB-INF/jsp/auth/admin-setup.jsp \
    && test -f WEB-INF/classes/com/sacco/jsp/WEB_002dINF/jsp/login_jsp.class \
    && test -f WEB-INF/classes/com/sacco/jsp/WEB_002dINF/jsp/auth/admin_002dsetup_jsp.class \
    && rm WEB-INF/classes/com/sacco/jsp/WEB_002dINF/jsp/login_jsp.java \
          WEB-INF/classes/com/sacco/jsp/WEB_002dINF/jsp/auth/admin_002dsetup_jsp.java

FROM eclipse-temurin:25-jdk-alpine AS runtime

RUN jlink \
    --add-modules java.base,java.compiler,java.desktop,java.instrument,java.logging,java.management,java.naming,java.net.http,java.prefs,java.rmi,java.scripting,java.security.jgss,java.security.sasl,java.sql,java.xml,jdk.charsets,jdk.crypto.ec,jdk.localedata,jdk.management,jdk.unsupported,jdk.zipfs \
    --strip-debug \
    --no-header-files \
    --no-man-pages \
    --compress=zip-6 \
    --output /opt/java/jre

FROM alpine:3.22 AS app-base

WORKDIR /app

RUN apk add --no-cache ca-certificates fontconfig libstdc++ tzdata ttf-dejavu wget \
    && addgroup -S app \
    && adduser -S -G app app

ENV JAVA_HOME=/opt/java/openjdk \
    PATH="/opt/java/openjdk/bin:${PATH}" \
    TZ=Africa/Nairobi \
    SPRING_PROFILES_ACTIVE=prod \
    SERVER_PORT=8080 \
    JAVA_TOOL_OPTIONS="-XX:+UseSerialGC -XX:MaxRAMPercentage=55.0 -XX:InitialRAMPercentage=10.0 -XX:MaxMetaspaceSize=160m -XX:ReservedCodeCacheSize=48m -XX:MaxDirectMemorySize=48m -Xss512k -XX:+ExitOnOutOfMemoryError -Djava.security.egd=file:/dev/./urandom" \
    SERVER_FORWARD_HEADERS_STRATEGY=native \
    SERVER_TOMCAT_THREADS_MAX=24 \
    SERVER_TOMCAT_THREADS_MIN_SPARE=2 \
    SERVER_TOMCAT_MAX_CONNECTIONS=50 \
    SERVER_TOMCAT_ACCEPT_COUNT=20 \
    SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE=8 \
    SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE=1 \
    SPRING_DEVTOOLS_RESTART_ENABLED=false \
    SPRING_DEVTOOLS_LIVERELOAD_ENABLED=false \
    SERVER_SERVLET_JSP_DEVELOPMENT=false \
    SPRING_WEB_RESOURCES_CACHE_PERIOD=365d \
    APP_REPORTS_MAX_CONCURRENT_EXPORTS=1

COPY --from=runtime /opt/java/jre /opt/java/openjdk

USER app

EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=90s --retries=3 \
    CMD wget -q -O - http://127.0.0.1:8080/actuator/health | grep -q '"status":"UP"' || exit 1

FROM app-base AS render-false

COPY --from=build --chown=app:app /workspace/target/ROOT.war /app/ROOT.war
ENTRYPOINT ["java", "-jar", "/app/ROOT.war"]

FROM app-base AS render-true

COPY --from=render-auth-pages --chown=app:app /distribution/ /app/
ENTRYPOINT ["java", "-cp", "WEB-INF/classes:WEB-INF/lib/*:WEB-INF/lib-provided/*", "com.sacco.mvp.MicrofinanceApplication"]

FROM render-${RENDER} AS final
