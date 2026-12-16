#!/usr/bin/env bash
# Works from any checkout (Windows Git Bash or macOS). Override JVM flags with SAFAR_JVM_OPTS.
SAFAR_HOME="${SAFAR_HOME:-$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)}"
ENV_FILE="$SAFAR_HOME/.env"
if [ -f "$ENV_FILE" ]; then while IFS= read -r line; do line="${line%$'\r'}"; case "$line" in RAZORPAY_*=*|ENCRYPTION_*=*|JWT_SECRET=*|GOOGLE_PLACES_API_KEY=*) export "$line";; esac; done < "$ENV_FILE"; fi
cd "$SAFAR_HOME/services/services-service" && mvn spring-boot:run "-Dspring-boot.run.jvmArguments=${SAFAR_JVM_OPTS:--XX:+UseG1GC -XX:ParallelGCThreads=2 -Xms128m -Xmx128m}" > services-run.log 2>&1
