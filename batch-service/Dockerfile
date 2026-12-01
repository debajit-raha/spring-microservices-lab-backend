FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
COPY target/*.jar app.jar
# Bake the sample CSV into the image so the batch job works on platforms where
# a host bind-mount is not available (Azure Container Apps). Docker Compose and
# kind still override this path with a volume/ConfigMap when configured.
COPY data /app/data
EXPOSE 8083
ENTRYPOINT ["java", "-jar", "app.jar"]
