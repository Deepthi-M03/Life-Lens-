# Database

## On-device (Room, `android/core/database`)

Schema version 3 (Milestone 3, stage 4). Stage 6 (audit retention) needed no schema change, so
there is no v4 yet. The exported schema JSON for every version is in
`android/core/database/schemas/` and is committed.
There is **no destructive-migration fallback**: every schema change needs an explicit, tested
`Migration`, because silently losing `app_policy` would silently drop restrictions.

| Migration | Change | Tested |
|---|---|---|
| 1 → 2 | Adds `suspension_ledger` and `recovery_state`; existing tables untouched | `DatabaseMigrationTest` (builds a real v1 file from `1.json`, checks Room's v2 validation and data); real upgrade on the emulator kept all rows |
| 2 → 3 | Adds `hardening_ledger`; existing tables untouched | `DatabaseMigrationTest` (builds a real v2 file from `2.json`; checks Room's v3 validation, every v2 row, a 1 → 3 chain, and that the migration SQL equals `3.json`). Not yet run as a real upgrade on a device |

API 29 ships SQLite 3.22, which has no `UPSERT`: DAO code uses `INSERT OR IGNORE` + `UPDATE`.

### `app_policy`

| Column | Type | Notes |
|---|---|---|
| `packageName` | TEXT PK | |
| `restricted` | INTEGER (bool) | Written only after the OS confirmed the suspension |
| `minimumAgeGroup` | TEXT NULL | Reserved for Milestone 5 (age-group rules) |
| `updatedAtMillis` | INTEGER | |

### `audit_log`

Append-only and bounded (Milestone 3, stage 6, `AuditRetention`). Index on `timestampMillis`.

Every insert (`AuditLogDao.insert`) trims the log in the same transaction. There are two groups,
and each is trimmed on its own, so routine entries can never push out security entries:

| Group | Entries | Kept |
|---|---|---|
| Security and recovery | Every `RECOVERY` entry (including wrong PIN or code), `HARDEN`, `UNHARDEN`, and any entry with outcome `AUTH_REQUIRED` or `RECOVERY_IN_PROGRESS` | Newest 5000 |
| Routine | Everything else | Newest 1000 |

* "Newest" means by `id` (write order), not `timestampMillis`, so changing the phone's clock
  can't decide which entries survive.
* Recovery treats any app named in a `SUSPEND`, `RECONCILE` or `BLOCK_UNINSTALL` entry as possibly
  restricted. Before such an entry is deleted, its app is added to `suspension_ledger`, so trimming
  never shrinks the set of apps recovery lifts. Once recovery has completed this step is skipped.
* The SQL uses only plain subqueries, because API 29 ships SQLite 3.22, which has no window
  functions. It was checked on the phone's own SQLite by `AuditRetentionDeviceTest` on API 29
  (3.22.0) and API 35 (3.44.3).
* At most 6000 rows of a few short strings each, well under 1 MB.

| Column | Type | Notes |
|---|---|---|
| `id` | INTEGER PK autoincrement | |
| `timestampMillis` | INTEGER | |
| `action` | TEXT | `SUSPEND`, `UNSUSPEND`, `BLOCK_UNINSTALL`, `UNBLOCK_UNINSTALL` (M3), `HARDEN`, `UNHARDEN` (M3 stage 4, detail = the item key, `packageName` null), `RECONCILE` (detail `uninstall block` when it re-added a block, or the hardening item key when it re-applied one), `RECOVERY` |
| `packageName` | TEXT NULL | |
| `outcome` | TEXT | `APPLIED`, `REJECTED`, `NOT_DEVICE_OWNER`, `FAILED`, `AUTH_REQUIRED`, `RECOVERY_IN_PROGRESS`; for `RECOVERY`: `NOT_AUTHORIZED`, `STARTED`, `RESUMED`, `APPS_STILL_RESTRICTED`, `OWNER_NOT_REMOVED`, `COMPLETED` |
| `detail` | TEXT NULL | Rejection reason or error message |

### `suspension_ledger` (v2)

Every package LifeLens has tried to suspend, written **before** the OS call, so recovery can find
it even if the app died during the call. Cleared when recovery completes.

| Column | Type | Notes |
|---|---|---|
| `packageName` | TEXT PK | |
| `firstAttemptAtMillis` | INTEGER | Kept on later attempts |
| `lastAttemptAtMillis` | INTEGER | |

### `recovery_state` (v2)

At most one row (`id = 0`). While `phase = IN_PROGRESS`, nothing can be suspended and startup
reconcile is skipped.

| Column | Type | Notes |
|---|---|---|
| `id` | INTEGER PK | Always 0 |
| `phase` | TEXT | `IN_PROGRESS` or `COMPLETED`, stored by name; an unknown name fails loudly |
| `startedAtMillis`, `updatedAtMillis` | INTEGER | |
| `detail` | TEXT NULL | Short human-readable reason |

### `hardening_ledger` (v3)

One row per device-hardening item LifeLens has ever tried to turn on or off, written **before**
the OS call. Rows are never deleted; recovery sets `wanted = 0` on all of them (and turns off
every item, whether or not it has a row). Item keys: `no_add_user`, `no_safe_boot`,
`no_debugging_features`, `system_keyboards_only`, `system_accessibility_only`.

| Column | Type | Notes |
|---|---|---|
| `restriction` | TEXT PK | Item key (fixed string, not a class name) |
| `wanted` | INTEGER (bool) | The parent wants it on; reconcile re-applies it (release builds only) |
| `firstAttemptAtMillis` | INTEGER | Kept on later attempts |
| `updatedAtMillis` | INTEGER | |

Parent PIN data is **not** in this database: see [Privacy](Privacy.md).

**Never stored:** images, face crops, embeddings, or age estimates linked to a person.

## Backend

None in Milestone 1. SQLite for development and PostgreSQL for production are planned with
policy sync (Milestone 6).
