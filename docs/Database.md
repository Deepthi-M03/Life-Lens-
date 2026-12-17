# Database

## On-device (Room, `android/core/database`)

Schema version 1. The exported schema JSON is in `android/core/database/schemas/` and is committed.
There is **no destructive-migration fallback**: every schema change needs an explicit, tested
`Migration`, because silently losing `app_policy` would silently drop restrictions.

### `app_policy`

| Column | Type | Notes |
|---|---|---|
| `packageName` | TEXT PK | |
| `restricted` | INTEGER (bool) | Written only after the OS confirmed the suspension |
| `minimumAgeGroup` | TEXT NULL | Reserved for Milestone 4 |
| `updatedAtMillis` | INTEGER | |

### `audit_log`

Append-only. Index on `timestampMillis`.

| Column | Type | Notes |
|---|---|---|
| `id` | INTEGER PK autoincrement | |
| `timestampMillis` | INTEGER | |
| `action` | TEXT | `SUSPEND`, `UNSUSPEND`, `RECONCILE` |
| `packageName` | TEXT NULL | |
| `outcome` | TEXT | `APPLIED`, `REJECTED`, `NOT_DEVICE_OWNER`, `FAILED` |
| `detail` | TEXT NULL | Rejection reason or error message |

**Never stored:** images, face crops, embeddings, or age estimates linked to a person.

## Backend

None in Milestone 1. SQLite for development and PostgreSQL for production are planned with
policy sync (Milestone 5).
