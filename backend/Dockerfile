# ---- build ------------------------------------------------------------------------------------------------
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
RUN mvn -B -q dependency:go-offline -DskipTests || true
COPY src ./src
RUN mvn -B -q package -DskipTests

# ---- run --------------------------------------------------------------------------------------------------
# A JDK (not a JRE): the dashboard compiles and builds the repositories it analyses with Maven.
FROM eclipse-temurin:21-jdk
ARG INSTALL_SNYK=true
RUN apt-get update \
 && apt-get install -y --no-install-recommends git curl ca-certificates \
 && rm -rf /var/lib/apt/lists/*
# Maven for the analysed repositories, and JDK 17 for older ones (JDK 21 is the image's own).
COPY --from=build /usr/share/maven /opt/maven
COPY --from=eclipse-temurin:17-jdk /opt/java/openjdk /opt/jdk17
# Snyk CLI (standalone binary) to scan imported repositories. Sign in with SNYK_TOKEN.
RUN if [ "$INSTALL_SNYK" = "true" ]; then \
      arch=$(uname -m); bin=snyk-linux; [ "$arch" = "aarch64" ] && bin=snyk-linux-arm64; \
      curl -fsSL "https://static.snyk.io/cli/latest/$bin" -o /usr/local/bin/snyk && chmod +x /usr/local/bin/snyk; \
    fi

ENV MAVEN_CMD=/opt/maven/bin/mvn \
    VERIFY_JDK_HOMES=/opt/jdk17,/opt/java/openjdk \
    VERIFY_WORK_DIR=/work \
    REPOS_ROOT=/repos \
    ARTIFACT_CACHE=/cache/artifacts \
    SNYK_CMD=/usr/local/bin/snyk \
    GIT_CMD=git \
    DATA_SEED=/seed/snyk-dashboard-data.zip \
    CORS_ORIGINS=http://localhost:3000 \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60"

WORKDIR /app
COPY --from=build /src/target/snyk-rewrite-dashboard-*.jar app.jar
RUN mkdir -p /repos /work /cache /seed /root/.m2
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=5s --start-period=60s --retries=10 \
  CMD curl -fs http://localhost:8080/actuator/health || exit 1
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
