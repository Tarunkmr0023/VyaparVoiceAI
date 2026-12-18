# Multi-stage Dockerfile for VyaparVoice AI Backend (Render / Cloud Run)
# Build from repository root: docker build -f backend/Dockerfile -t vyaparvoice-backend .
# Pass --build-arg MAVEN_PROFILES=cloudsql when targeting GCP Cloud SQL socket factory.

FROM maven:3.9.9-eclipse-temurin-21 AS build

ARG MAVEN_PROFILES=""

WORKDIR /workspace

COPY backend/pom.xml ./pom.xml
COPY backend/src ./src

RUN if [ -n "$MAVEN_PROFILES" ]; then \
      mvn -B -DskipTests -P"$MAVEN_PROFILES" package; \
    else \
      mvn -B -DskipTests package; \
    fi && \
    cp target/vyaparvoice-backend-*.jar /tmp/app.jar && \
    java -Djarmode=tools -jar /tmp/app.jar extract --destination /tmp/extracted

FROM eclipse-temurin:21-jre

RUN groupadd --system appuser && \
    useradd --system --gid appuser --no-create-home appuser

WORKDIR /app

COPY --from=build --chown=appuser:appuser /tmp/extracted /app

ENV SPRING_PROFILES_ACTIVE="prod"
ENV JAVA_TOOL_OPTIONS="-XX:+UseSerialGC -Xms32m -Xmx208m -XX:MaxMetaspaceSize=128m -XX:ReservedCodeCacheSize=48m -XX:TieredStopAtLevel=1 -Xss512k -XX:MaxDirectMemorySize=32m"

USER appuser

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
