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

# Install only Chromium's lightweight headless shell (what headless mode uses)
# and the Linux libraries it needs.
RUN mvn -B exec:java \
    -Dexec.mainClass=com.microsoft.playwright.CLI \
    -Dexec.args="install --with-deps --only-shell chromium"

# Chromium is installed above. Without this, Playwright.create() downloads
# Chromium + Firefox + WebKit again at runtime, which can exhaust the 512MB instance.
ENV PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1

EXPOSE 8080

# Render free = 512MB: keep the JVM small (~200MB total) so Chromium gets the rest.
ENV JAVA_TOOL_OPTIONS="-Xmx128m -XX:MaxMetaspaceSize=96m -XX:ReservedCodeCacheSize=32m -XX:TieredStopAtLevel=1 -XX:+UseSerialGC -Xss512k"

CMD ["java", "-jar", "target/youtube-video-finder-1.0.0.jar"]
