ARG SENTINEL_RUNTIME=eclipse-temurin:21-jre@sha256:29a28010cbba870b62ada5c495c258393aef8476c9ba886059de4901024bbd6b
FROM ${SENTINEL_RUNTIME}
WORKDIR /app
COPY --chown=10001:10001 target/nifty50-sentinel-0.1.0-SNAPSHOT.jar /app/sentinel.jar
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/sentinel.jar"]
