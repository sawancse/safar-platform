import logging
import os

from fastapi import FastAPI, Request
from fastapi.responses import JSONResponse
from redis.exceptions import RedisError

from assistant.api import BUSY, router as assistant_router

# Without this the usage lines (tokens = cost) never reach the container log.
logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s %(message)s")
for noisy in ("httpx", "httpx2", "anthropic"):
    logging.getLogger(noisy).setLevel(logging.WARNING)   # they log every URL, including what customers search for

app = FastAPI(title="Safar AI Service", version="2.1.0")
app.include_router(assistant_router)

# The older tools return fixed formulas and sample data, not AI or real market figures (a made-up
# "market average", "Sample Property 1" leads). Never switch them on for real hosts.
if os.getenv("AI_DEMO_TOOLS", "false").lower() == "true":
    from services import calendar_optimizer, dynamic_pricing, listing_generator, scout, smart_messaging

    for tool in (scout, listing_generator, dynamic_pricing, smart_messaging, calendar_optimizer):
        app.include_router(tool.router)


@app.exception_handler(RedisError)
async def store_down(_: Request, e: RedisError) -> JSONResponse:
    logging.getLogger("assistant").error("assistant: Redis failed: %s", type(e).__name__)
    return JSONResponse({"detail": BUSY}, status_code=503)


@app.get("/health")
def health():
    return {"status": "ok", "service": "ai-service"}
