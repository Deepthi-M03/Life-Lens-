from fastapi import APIRouter, Request
from pydantic import BaseModel

from lifelens_api import __version__

router = APIRouter(tags=["health"])


class HealthResponse(BaseModel):
    status: str
    version: str
    environment: str


@router.get("/health", response_model=HealthResponse)
def health(request: Request) -> HealthResponse:
    return HealthResponse(
        status="ok",
        version=__version__,
        environment=request.app.state.settings.environment,
    )
