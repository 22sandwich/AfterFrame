FROM eclipse-temurin:21-jdk-jammy@sha256:d8f38a1b0dd10ea48bfdd161614157d29ef6154ca86371446dcd54cadcda8faf AS build
WORKDIR /build
COPY .mvn .mvn
COPY mvnw pom.xml ./
COPY src/main src/main
RUN sh ./mvnw -B -ntp -Dmaven.test.skip=true package

FROM eclipse-temurin:21-jre-jammy@sha256:a1f290685211bdddc1bae17d9de360807e6e2c21db84111d9420416786905e9c
WORKDIR /app
COPY --from=build /build/target/afterframe-backend-0.0.1-SNAPSHOT.jar app.jar
USER 65532:65532
ENV SERVER_ADDRESS=::
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
