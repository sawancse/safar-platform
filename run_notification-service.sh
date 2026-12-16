ENV_FILE="/c/Users/Win-10/safar-platform/.env"
if [ -f "$ENV_FILE" ]; then while IFS= read -r line; do line="${line%$'\r'}"; case "$line" in MAIL_USERNAME=*|MAIL_PASSWORD=*|NOTIFICATION_FROM_EMAIL=*) export "$line";; MAIL_HOST=*) export "SPRING_MAIL_HOST=${line#MAIL_HOST=}";; MAIL_PORT=*) export "SPRING_MAIL_PORT=${line#MAIL_PORT=}";; esac; done < "$ENV_FILE"; unset SPRING_MAIL_PASSWORD SPRING_MAIL_USERNAME; fi
cd "/c/Users/Win-10/safar-platform/services/notification-service" && mvn clean spring-boot:run "-Dspring-boot.run.jvmArguments=-XX:+UseG1GC -XX:ParallelGCThreads=2 -Xms128m -Xmx128m"
