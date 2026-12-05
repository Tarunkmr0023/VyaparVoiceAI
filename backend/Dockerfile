# Multi-stage Dockerfile for VyaparVoice AI Backend (Cloud Run)
# Build from repository root: docker build -f backend/Dockerfile -t vyaparvoice-backend .

FROM maven:3.9.9-eclipse-temurin-21 AS build

WORKDIR /workspace

COPY backend/pom.xml ./pom.xml
COPY backend/src ./src

RUN mvn -B -DskipTests package && \
    cp target/vyaparvoice-backend-*.jar /tmp/app.jar

FROM eclipse-temurin:21-jre

RUN groupadd --system appuser && \
    useradd --system --gid appuser --no-create-home appuser

WORKDIR /app

COPY --from=build --chown=appuser:appuser /tmp/app.jar /app/app.jar

USER appuser

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
