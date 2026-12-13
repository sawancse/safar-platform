ENV_FILE="/c/Users/Win-10/safar-platform/.env"
if [ -f "$ENV_FILE" ]; then while IFS= read -r line; do line="${line%$'\r'}"; case "$line" in RAZORPAY_*=*|ENCRYPTION_*=*|JWT_SECRET=*|GOOGLE_PLACES_API_KEY=*) export "$line";; esac; done < "$ENV_FILE"; fi
cd "/c/Users/Win-10/safar-platform/services/services-service" && mvn spring-boot:run "-Dspring-boot.run.jvmArguments=-XX:+UseG1GC -XX:ParallelGCThreads=2 -Xms128m -Xmx128m" > services-run.log 2>&1
