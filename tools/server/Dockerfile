# Online mode game server (patch 192; replaces the hello test). Build context: the repository root. On Render: Runtime = Docker, Dockerfile Path = ./tools/server/Dockerfile.
# It does not compile anything: GitHub Actions ("Build server" workflow) builds server.zip and publishes it as the release "server-latest"; this file downloads it.
# After a new server build: trigger a deploy on Render with "clear cache", so this download is done again.
FROM eclipse-temurin:17-jdk AS build
WORKDIR /app
ADD https://github.com/gurshansingh07955-stack/Accessible-Cricket-Simulator/releases/download/server-latest/server.zip server.zip
RUN jar xf server.zip && rm server.zip

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /app/lib ./lib
COPY --from=build /app/build_info.txt ./build_info.txt
ENV PORT=10000
EXPOSE 10000
# Small, quick-starting settings for a machine with 512 MB and a fraction of a CPU.
CMD ["java", "-Xmx300m", "-Xss1m", "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", "-cp", "lib/*", "com.cricketsim.server.ServerKt"]
