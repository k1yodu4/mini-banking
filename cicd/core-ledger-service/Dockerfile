# Multi-Stage Dockerfile for core-ledger-service (Java 21)
# Build context: repository root (.)
FROM maven:3.9.9-eclipse-temurin-21-alpine AS builder
WORKDIR /workspace

COPY libs/common-core/pom.xml libs/common-core/pom.xml
COPY services/pom.xml services/pom.xml
COPY services/api-gateway/pom.xml services/api-gateway/pom.xml
COPY services/audit-service/pom.xml services/audit-service/pom.xml
COPY services/auth-service/pom.xml services/auth-service/pom.xml
COPY services/core-ledger-service/pom.xml services/core-ledger-service/pom.xml
COPY services/customer-service/pom.xml services/customer-service/pom.xml
COPY services/saving-service/pom.xml services/saving-service/pom.xml

COPY libs/common-core/src libs/common-core/src
COPY services/core-ledger-service/src services/core-ledger-service/src

RUN mvn -B -f services/pom.xml -pl core-ledger-service -am clean package -DskipTests \
    && cp services/core-ledger-service/target/core-ledger-service-*.jar /workspace/app.jar

FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S spring && adduser -S spring -G spring
WORKDIR /app
COPY --from=builder /workspace/app.jar /app/app.jar
USER spring:spring
ENV JAVA_OPTS="-XX:+UseContainerSupport -XX:+UseG1GC -XX:MaxGCPauseMillis=100 -XX:MaxRAMPercentage=70.0 -XX:InitialRAMPercentage=50.0 -Djava.security.egd=file:/dev/./urandom"
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
