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

EXPOSE 8080

# Render free = 512MB: leave room for Chromium (it needs ~200-300MB outside the JVM heap).
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=45"

CMD ["java", "-jar", "target/youtube-video-finder-1.0.0.jar"]
