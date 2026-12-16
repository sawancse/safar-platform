#!/usr/bin/env bash
# Works from any checkout (Windows Git Bash or macOS). Override JVM flags with SAFAR_JVM_OPTS.
SAFAR_HOME="${SAFAR_HOME:-$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)}"
cd "$SAFAR_HOME/services/listing-service" && mvn clean spring-boot:run "-Dspring-boot.run.jvmArguments=${SAFAR_JVM_OPTS:--XX:+UseG1GC -XX:ParallelGCThreads=2 -Xms128m -Xmx128m}"
