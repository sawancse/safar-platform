#!/usr/bin/env bash
# Works from any checkout (Windows Git Bash or macOS). Override JVM flags with SAFAR_JVM_OPTS.
SAFAR_HOME="${SAFAR_HOME:-$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)}"
ENV_FILE="$SAFAR_HOME/.env"
if [ -f "$ENV_FILE" ]; then while IFS= read -r line; do line="${line%$'\r'}"; case "$line" in MAIL_USERNAME=*|MAIL_PASSWORD=*|NOTIFICATION_FROM_EMAIL=*) export "$line";; MAIL_HOST=*) export "SPRING_MAIL_HOST=${line#MAIL_HOST=}";; MAIL_PORT=*) export "SPRING_MAIL_PORT=${line#MAIL_PORT=}";; esac; done < "$ENV_FILE"; unset SPRING_MAIL_PASSWORD SPRING_MAIL_USERNAME; fi
cd "$SAFAR_HOME/services/notification-service" && mvn clean spring-boot:run "-Dspring-boot.run.jvmArguments=${SAFAR_JVM_OPTS:--XX:+UseG1GC -XX:ParallelGCThreads=2 -Xms128m -Xmx128m}"
