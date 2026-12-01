FROM eclipse-temurin:21-jdk-alpine AS builder
WORKDIR /workspace
COPY mvnw pom.xml ./
COPY .mvn .mvn
COPY common-core/pom.xml common-core/
COPY api-gateway/pom.xml api-gateway/
COPY auth-service/pom.xml auth-service/
COPY event-service/pom.xml event-service/
COPY reservation-service/pom.xml reservation-service/
RUN ./mvnw dependency:go-offline -B

COPY common-core/src common-core/src
COPY api-gateway/src api-gateway/src
COPY auth-service/src auth-service/src
COPY event-service/src event-service/src
COPY reservation-service/src reservation-service/src

ARG MODULE_NAME
RUN ./mvnw clean package -pl ${MODULE_NAME} -am -DskipTests -B

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S app && adduser -S app -G app
ARG MODULE_NAME
COPY --from=builder /workspace/${MODULE_NAME}/target/*.jar app.jar
USER app
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
