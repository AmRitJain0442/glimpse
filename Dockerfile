# Glimpse in a browser: the same assistant engine as the Android app, on port 3000.
#   docker compose up --build        then open http://localhost:3000
# No keys needed to start. Optional: GEMINI_API_KEY (see .env.example).

# 1. The public landing site (web/), served at /about/.
FROM node:22-alpine AS site
WORKDIR /src
COPY brand ./brand
COPY web/package.json web/package-lock.json ./web/
RUN cd web && npm ci --no-audit --no-fund
COPY web ./web
RUN cd web && npm run build

# 2. The server: the JVM core modules plus :server. Android modules are skipped (no SDK needed).
FROM eclipse-temurin:21-jdk AS server
WORKDIR /src
ENV GLIMPSE_JVM_ONLY=1
COPY gradlew settings.gradle.kts build.gradle.kts gradle.properties ./
COPY gradle ./gradle
# Windows checkouts can turn gradlew's line endings into CRLF; Docker Desktop may also be tight on memory.
RUN sed -i 's/\r$//' gradlew && chmod +x gradlew \
 && sed -i 's/-Xmx3g/-Xmx1536m/' gradle.properties \
 && ./gradlew --no-daemon --version
COPY core ./core
COPY server ./server
RUN ./gradlew --no-daemon :server:installDist -x test

# 3. Runtime: a JRE, the server, and the landing site.
FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --create-home glimpse
COPY --from=server /src/server/build/install/glimpse-server /app
COPY --from=site /src/web/dist /app/site
# Some jars arrive from the Gradle cache readable by root only; the server runs as "glimpse".
RUN chmod -R a+rX /app
ENV PORT=3000 \
    GLIMPSE_SITE_DIR=/app/site \
    JAVA_OPTS="-Xmx512m"
EXPOSE 3000
USER glimpse
CMD ["/app/bin/glimpse-server"]
