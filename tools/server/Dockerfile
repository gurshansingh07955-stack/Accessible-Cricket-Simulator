# Online mode, host test (patch 190). Build context: the repository root. On Render: Runtime = Docker, Dockerfile Path = ./tools/server/Dockerfile.
FROM eclipse-temurin:17-jdk AS build
WORKDIR /src
COPY tools/server/Hello.java .
RUN javac Hello.java

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /src/Hello*.class ./
ENV PORT=10000
EXPOSE 10000
# Small, quick-starting settings for a machine with 512 MB and a fraction of a CPU.
CMD ["java", "-Xmx300m", "-Xss512k", "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", "-cp", ".", "Hello"]
