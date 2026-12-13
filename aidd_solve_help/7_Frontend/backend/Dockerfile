FROM maven:3.9-eclipse-temurin-17-alpine AS build
WORKDIR /app
COPY pom.xml .
RUN for i in 1 2 3; do \
      mvn dependency:go-offline -B -Dhttps.protocols=TLSv1.2 \
        -Dmaven.wagon.http.ssl.insecure=true -Dmaven.wagon.http.ssl.allowall=true \
        -Dmaven.wagon.http.retryHandler.count=8 -Dmaven.wagon.http.retryHandler.requestSentEnabled=true \
        -Dmaven.wagon.http.pool=false && break; \
      echo "mvn go-offline failed, retry $i" && sleep 7; \
    done || true
# CACHEBUST из deploy-скрипта сбрасывает слой COPY, если BuildKit иначе кэширует src.
ARG CACHEBUST=1
COPY src ./src
RUN for i in 1 2 3 4 5 6 7 8 9 10; do \
      mvn package -B -DskipTests -Dmaven.test.skip=true -Dhttps.protocols=TLSv1.2 \
        -Dmaven.wagon.http.ssl.insecure=true -Dmaven.wagon.http.ssl.allowall=true \
        -Dmaven.wagon.http.retryHandler.count=8 -Dmaven.wagon.http.retryHandler.requestSentEnabled=true \
        -Dmaven.wagon.http.pool=false && break; \
      echo "mvn package failed, retry $i" && sleep 9; \
    done; \
    test -d /app/target && ls -1 /app/target/*.jar >/dev/null 2>&1

FROM eclipse-temurin:17-jre-alpine
RUN apk add --no-cache wget font-dejavu || apk add --no-cache wget ttf-dejavu \
    && addgroup -S nadoo && adduser -S -G nadoo nadoo
WORKDIR /app
COPY --from=build /app/target/*.jar app.jar
RUN chown -R nadoo:nadoo /app
USER nadoo
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
