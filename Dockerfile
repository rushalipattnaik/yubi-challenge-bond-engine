FROM eclipse-temurin:17-jdk

WORKDIR /app

COPY src ./src
COPY data ./data
COPY .env.example ./

# Compile at build time with javac only (no Maven, no downloads).
RUN mkdir out \
 && find src -name '*.java' > out/sources.txt \
 && javac --release 17 -encoding UTF-8 -d out @out/sources.txt

RUN useradd --create-home --shell /usr/sbin/nologin app && chown -R app:app /app
USER app

# Runs: tests -> sample portfolio -> 50,000-bond benchmark -> summary (no network needed)
CMD ["java", "-cp", "out", "com.yubi.bond.Main"]
