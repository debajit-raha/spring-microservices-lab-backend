# Discovery Service (Eureka)

Run from the repository root so the Maven wrapper and parent POM resolve:

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 21)   # macOS; use JDK 21
./mvnw -B clean verify
./mvnw -pl discovery-service spring-boot:run
```

Open http://localhost:8761. The Eureka server does not register with itself
(`eureka.client.register-with-eureka=false`), so an empty registry is normal
until the other services start.
