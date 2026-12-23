FROM maven:3-eclipse-temurin-21-alpine AS build
WORKDIR /app
COPY pom.xml .
COPY src ./src
RUN mvn clean package -DskipTests

# A Java runtime with only the modules a Spring Boot service uses.
FROM maven:3-eclipse-temurin-21-alpine AS runtime
RUN jlink --add-modules java.se,jdk.unsupported,jdk.crypto.ec,jdk.management,jdk.naming.dns,jdk.zipfs \
      --strip-java-debug-attributes --no-header-files --no-man-pages --compress=zip-6 --output /jre

# Run stage
FROM alpine:3.22
WORKDIR /app
COPY --from=runtime /jre /opt/java
ENV PATH="/opt/java/bin:$PATH"
COPY --from=build /app/target/*.jar app.jar
# Size the heap from the container's memory limit (Railway plans vary); override via JAVA_OPTS.
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75.0"
EXPOSE 8080
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
