#!/bin/sh
# Builds cost-estimator.jar with plain javac (Java 17 or newer, no other dependencies).
set -e
cd "$(dirname "$0")"
rm -rf build
mkdir -p build/classes
javac -encoding UTF-8 --release 17 -d build/classes $(find src/main/java -name '*.java')
jar --create --file cost-estimator.jar --main-class costestimator.Main -C build/classes .
echo "Built cost-estimator.jar"
