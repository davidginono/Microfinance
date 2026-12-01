# syntax=docker/dockerfile:1.7

# Small-host container defaults with Postgres on the same host.
# Default image is linux/amd64. Capacity requires workload measurements.
# The JVM assumes a ~1.15g cgroup (see docker-compose.prod.yml).
# For an ARM host: docker build --platform linux/arm64 -t sacco-lms .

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

# Use the same Jasper compiler and tag libraries as the running application.
# Keep libraries on a regular classpath so subsequent JSPs can also load them directly.
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B dependency:copy -Dartifact=org.apache.ant:ant:1.10.15 -DoutputDirectory=/tmp/jsp-tools \
    && mkdir -p /distribution/src/main/webapp \
    && cd /distribution \
    && jar xf /workspace/target/ROOT.war WEB-INF/classes WEB-INF/lib WEB-INF/lib-provided \
    && cp -R /workspace/src/main/webapp/. src/main/webapp/ \
    && java -cp '/tmp/jsp-tools/*:WEB-INF/classes:WEB-INF/lib/*:WEB-INF/lib-provided/*' \
       org.apache.jasper.JspC -uriroot src/main/webapp -compile -die1 -p com.sacco.jsp -c LoginPage \
       -d WEB-INF/classes WEB-INF/jsp/login.jsp \
    && test -f WEB-INF/classes/com/sacco/jsp/WEB_002dINF/jsp/LoginPage.class \
    && rm WEB-INF/classes/com/sacco/jsp/WEB_002dINF/jsp/LoginPage.java

FROM eclipse-temurin:25-jre-alpine AS final

WORKDIR /app

RUN apk add --no-cache ca-certificates fontconfig libstdc++ tzdata ttf-dejavu wget \
    && addgroup -S app \
    && adduser -S -G app app

ENV TZ=Africa/Nairobi \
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

COPY --from=build /distribution/ /app/

USER app

EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=90s --retries=3 \
    CMD wget -q -O - http://127.0.0.1:8080/actuator/health | grep -q '"status":"UP"' || exit 1

ENTRYPOINT ["java", "-cp", "WEB-INF/classes:WEB-INF/lib/*:WEB-INF/lib-provided/*", "com.sacco.mvp.MicrofinanceApplication"]
