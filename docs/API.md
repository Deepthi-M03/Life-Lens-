# Backend API

The FastAPI service in `backend/` has **one endpoint today**. The Android app does not call it: the
app has no `INTERNET` permission, and enforcement never depends on the network
([ADR-0004](adr/0004-privacy-and-on-device-inference.md)).

## `GET /health`

Liveness check.

```json
{ "status": "ok", "version": "<package version>", "environment": "development" }
```

| Field | Values |
|---|---|
| `status` | Always `ok` when the service answers |
| `version` | `lifelens_api.__version__` |
| `environment` | `development`, `test` or `production` (`LIFELENS_ENVIRONMENT`) |

Tested by `backend/tests/test_health.py` (pytest) in CI.

Interactive docs (`/docs`, `/openapi.json`) are served only outside `production`.

## Configuration

| Variable | Default | Values |
|---|---|---|
| `LIFELENS_ENVIRONMENT` | `development` | `development`, `test`, `production` |
| `LIFELENS_LOG_LEVEL` | `INFO` | `DEBUG`, `INFO`, `WARNING`, `ERROR` |

## Planned (Milestone 6)

Policy sync and audit aggregation. Rules already decided: no images, face data or per-person age
estimates are ever sent; there is no authentication design yet, and none of this will be built
before one is written and reviewed.
