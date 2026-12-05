# One command:  make run   (compile -> tests -> sample portfolio -> 50k-bond benchmark -> summary)
# Requires only a JDK 17+ (javac, java). Windows without make: use  .\run.ps1
ARGS ?=

.PHONY: run build test bench docker-build docker-run clean

run:
	@./run.sh $(ARGS)

build:
	@rm -rf out && mkdir -p out && find src tests -name '*.java' > out/sources.txt && javac --release 17 -encoding UTF-8 -Xlint:all -d out @out/sources.txt

test: build
	@java -cp out com.yubi.bond.testkit.TestRunner

bench: build
	@java -cp out com.yubi.bond.Main --skip-tests

docker-build:
	docker build -t yubi-bond-engine-java .

docker-run:
	docker run --rm yubi-bond-engine-java

clean:
	rm -rf out bin
