# ShelfTap server image. CI builds the jar (./gradlew :server:bootJar) and copies it here as shelftap-server.jar.
FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 shelftap
COPY shelftap-server.jar /app/app.jar
USER shelftap
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
