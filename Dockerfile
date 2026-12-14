# syntax=docker/dockerfile:1
FROM node:22-alpine AS web-build
WORKDIR /build
COPY web/package.json web/package-lock.json ./
RUN --mount=type=cache,id=rento-npm,target=/root/.npm npm ci --no-audit --no-fund
COPY web/index.html web/tsconfig.json web/vite.config.ts web/eslint.config.js ./
COPY web/src/ ./src/
COPY web/public/ ./public/
COPY docs/rento.openapi.yaml /docs/
RUN npm run api:check && npm run lint && npm run build

FROM maven:3.10.2-eclipse-temurin-25-alpine AS backend-build
WORKDIR /build
COPY backend/pom.xml ./
COPY backend/config/checkstyle.xml ./config/checkstyle.xml
COPY backend/src/ ./src/
RUN --mount=type=cache,id=rento-maven,target=/root/.m2,sharing=locked \
    mvn -B -ntp package && \
    java -Djarmode=tools -jar target/rento-0.0.1-SNAPSHOT.jar extract --layers --destination /layers

FROM eclipse-temurin:25-jre-alpine AS runtime
WORKDIR /app
COPY --from=backend-build /layers/dependencies/ ./
COPY --from=backend-build /layers/spring-boot-loader/ ./
COPY --from=backend-build /layers/snapshot-dependencies/ ./
COPY --from=backend-build /layers/application/ ./
COPY --from=web-build /build/dist/ ./public/
ENV SERVER_ADDRESS=0.0.0.0 \
    SPRING_WEB_RESOURCES_STATIC_LOCATIONS=file:/app/public/
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "rento-0.0.1-SNAPSHOT.jar"]
