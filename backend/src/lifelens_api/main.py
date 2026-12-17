import logging

from fastapi import FastAPI

from lifelens_api import __version__
from lifelens_api.api.health import router as health_router
from lifelens_api.config import Settings, get_settings
from lifelens_api.logging_config import configure_logging

logger = logging.getLogger("lifelens_api")


def create_app(settings: Settings | None = None) -> FastAPI:
    settings = settings or get_settings()
    configure_logging(settings.log_level)

    is_production = settings.environment == "production"
    app = FastAPI(
        title="LifeLens API",
        version=__version__,
        # Interactive docs are a development aid; not exposed in production.
        docs_url=None if is_production else "/docs",
        redoc_url=None,
        openapi_url=None if is_production else "/openapi.json",
    )
    app.state.settings = settings
    app.include_router(health_router)
    logger.info("LifeLens API %s started (environment=%s)", __version__, settings.environment)
    return app


app = create_app()
