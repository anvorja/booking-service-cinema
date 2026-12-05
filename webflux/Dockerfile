FROM eclipse-temurin:21-jre-alpine
COPY booking-webflux.jar app.jar
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"
ENTRYPOINT ["java", "-jar", "app.jar"]
