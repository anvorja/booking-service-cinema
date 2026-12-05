FROM eclipse-temurin:21-jdk-alpine AS build
WORKDIR /workspace
COPY . .
RUN ./gradlew --no-daemon -q :app-service:bootJar

FROM eclipse-temurin:21-jre-alpine
# Parches de seguridad de Alpine (openssl, busybox) que la imagen base aún no trae.
RUN apk upgrade --no-cache
WORKDIR /opt/booking
COPY --from=build /workspace/applications/app-service/build/libs/booking-service.jar app.jar
RUN adduser -D appuser
USER appuser
EXPOSE 8004
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"
HEALTHCHECK --interval=30s --timeout=5s --start-period=30s --retries=3 \
    CMD wget -qO- http://localhost:8004/health > /dev/null
ENTRYPOINT ["java", "-jar", "app.jar"]
