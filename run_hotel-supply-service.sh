ENV_FILE="/c/Users/Win-10/safar-platform/.env"
if [ -f "$ENV_FILE" ]; then while IFS= read -r line; do line="${line%$'\r'}"; case "$line" in RAZORPAY_*=*|JWT_SECRET=*|HOTELS_*=*|HOTEL_*=*|LITEAPI_*=*|TBO_HOTEL_*=*) export "$line";; esac; done < "$ENV_FILE"; fi
cd "/c/Users/Win-10/safar-platform/services/hotel-supply-service" && mvn spring-boot:run "-Dspring-boot.run.jvmArguments=-XX:+UseG1GC -XX:ParallelGCThreads=2 -Xms96m -Xmx160m" > hotel-run.log 2>&1
