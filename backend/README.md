# LifeLens backend

FastAPI service. In Milestone 1 it only exposes `/health`; it is the foundation for policy sync,
audit aggregation and the age-model evaluation pipeline (OpenCV) in later milestones.

Enforcement never depends on this service: the Android app enforces restrictions on-device and
works offline (see `docs/adr/0004-privacy-and-on-device-inference.md`).

## Run

```powershell
cd backend
uv sync                     # creates .venv with Python 3.12 and installs locked deps
uv run pytest               # tests
uv run ruff check .         # lint
uv run uvicorn lifelens_api.main:app --reload
```

Configuration comes from environment variables prefixed `LIFELENS_` (see `src/lifelens_api/config.py`).
