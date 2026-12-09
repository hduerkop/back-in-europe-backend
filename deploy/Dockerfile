FROM eclipse-temurin:25-jre
WORKDIR /app
COPY backend.jar /app/backend.jar
USER 10001:10001
EXPOSE 8787
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=70", "-jar", "/app/backend.jar"]
