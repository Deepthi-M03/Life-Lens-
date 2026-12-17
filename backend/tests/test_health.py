from fastapi.testclient import TestClient

from lifelens_api import __version__
from lifelens_api.config import Settings
from lifelens_api.main import create_app


def test_health_reports_ok_and_version() -> None:
    client = TestClient(create_app(Settings(environment="test")))

    response = client.get("/health")

    assert response.status_code == 200
    assert response.json() == {"status": "ok", "version": __version__, "environment": "test"}


def test_docs_are_disabled_in_production() -> None:
    client = TestClient(create_app(Settings(environment="production")))

    assert client.get("/docs").status_code == 404
    assert client.get("/openapi.json").status_code == 404


def test_docs_are_available_in_development() -> None:
    client = TestClient(create_app(Settings(environment="development")))

    assert client.get("/docs").status_code == 200
