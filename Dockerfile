# Java 21 + Maven + Chromium dependencies.
# Keep Maven in the image because Playwright CLI is used to install Chromium.
FROM maven:3.9.9-eclipse-temurin-21

# Playwright's bundled Node.js driver needs libatomic, which this base image lacks.
RUN apt-get update \
    && apt-get install -y --no-install-recommends libatomic1 \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app

COPY pom.xml .
RUN mvn -B dependency:go-offline

COPY src ./src

RUN mvn -B clean package -DskipTests

# Install Chromium and the Linux libraries required by Playwright.
RUN mvn -B exec:java \
    -Dexec.mainClass=com.microsoft.playwright.CLI \
    -Dexec.args="install --with-deps chromium"

# Chromium is installed above. Without this, Playwright.create() downloads
# Chromium + Firefox + WebKit again at runtime, which can exhaust the 512MB instance.
ENV PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1

EXPOSE 8080

# Render free = 512MB: leave room for Chromium (it needs ~200-300MB outside the JVM heap).
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=45 -XX:+UseSerialGC -Xss512k"

CMD ["java", "-jar", "target/youtube-video-finder-1.0.0.jar"]
