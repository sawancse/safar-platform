#!/usr/bin/env bash
# Works from any checkout (Windows Git Bash or macOS). Override JVM flags with SAFAR_JVM_OPTS.
SAFAR_HOME="${SAFAR_HOME:-$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)}"
ENV_FILE="$SAFAR_HOME/.env"
if [ -f "$ENV_FILE" ]; then while IFS= read -r line; do line="${line%$'\r'}"; case "$line" in RAZORPAY_*=*|JWT_SECRET=*|HOTELS_*=*|HOTEL_*=*|LITEAPI_*=*|TBO_HOTEL_*=*) export "$line";; esac; done < "$ENV_FILE"; fi
cd "$SAFAR_HOME/services/hotel-supply-service" && mvn spring-boot:run "-Dspring-boot.run.jvmArguments=${SAFAR_JVM_OPTS:--XX:+UseG1GC -XX:ParallelGCThreads=2 -Xms96m -Xmx160m}" > hotel-run.log 2>&1
