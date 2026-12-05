FROM eclipse-temurin:17-jdk@sha256:eclipse-temurin@sha256:0a05b81b23c4695bbf6bfcd057feb642db27709891e77b97eedfd564800b4ffe

WORKDIR /app

COPY src ./src
COPY tests ./tests
COPY data ./data
COPY .env.example ./

# Compile at build time with javac only (no Maven, no downloads).
RUN mkdir out \
 && find src tests -name '*.java' > out/sources.txt \
 && javac --release 17 -encoding UTF-8 -d out @out/sources.txt

RUN useradd --create-home --shell /usr/sbin/nologin app && chown -R app:app /app
USER app

# Default run (no arguments): tests -> sample portfolio -> 50,000-bond benchmark -> summary (no network needed)
ENTRYPOINT ["java", "-cp", "out", "com.yubi.bond.Main"]
