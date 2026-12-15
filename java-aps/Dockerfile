FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace

COPY pom.xml ./
RUN mvn -B -ntp -DskipTests dependency:go-offline

COPY src ./src
RUN mvn -B -ntp -DskipTests package

FROM eclipse-temurin:21-jre-jammy
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --gid 10001 yimu \
    && useradd --uid 10001 --gid yimu --no-create-home --shell /usr/sbin/nologin yimu

WORKDIR /app
COPY --from=build --chown=10001:10001 /workspace/target/yimu-aps-*.jar /app/app.jar

ENV TZ=Asia/Shanghai
EXPOSE 8080
USER 10001:10001

ENTRYPOINT ["sh", "-c", "exec java ${JAVA_OPTS} -Duser.timezone=Asia/Shanghai -XX:MaxRAMPercentage=75.0 -jar /app/app.jar"]
