# Database

## On-device (Room, `android/core/database`)

Schema version 4 (Milestone 3, stage 6). The exported schema JSON for every version is in
`android/core/database/schemas/` and is committed.
There is **no destructive-migration fallback**: every schema change needs an explicit, tested
`Migration`, because silently losing `app_policy` would silently drop restrictions.

| Migration | Change | Tested |
|---|---|---|
| 1 → 2 | Adds `suspension_ledger` and `recovery_state`; existing tables untouched | `DatabaseMigrationTest` (builds a real v1 file from `1.json`, checks Room's v2 validation and data); real upgrade on the emulator kept all rows |
| 2 → 3 | Adds `hardening_ledger`; existing tables untouched | `DatabaseMigrationTest` (builds a real v2 file from `2.json`; checks Room's v3 validation, every v2 row, a 1 → 3 chain, and that the migration SQL equals `3.json`). Not yet run as a real upgrade on a device |
| 3 → 4 | `audit_log` gains `repeatCount` (default 1) and `lastTimestampMillis` (set to each row's own `timestampMillis`); no row is otherwise changed or deleted, other tables untouched | `DatabaseMigrationTest` (builds a real v3 file from `3.json` with rows in every table and a recovery in progress; checks Room's v4 validation, every row and id, `PRAGMA integrity_check`, that opening trims nothing, the first inserts afterwards, that Room refuses a v3 file without this migration, and that `3.json` plus this SQL equals `4.json`); `MigrationDeviceTest` on the phone's own SQLite; real upgrades on the emulator ([Recovery runbook](RecoveryRunbook.md#audit-retention-milestone-3-stage-6-2026-12-19)) |

API 29 ships SQLite 3.22, which has no `UPSERT`: DAO code uses `INSERT OR IGNORE` + `UPDATE`.

### `app_policy`

| Column | Type | Notes |
|---|---|---|
| `packageName` | TEXT PK | |
| `restricted` | INTEGER (bool) | Written only after the OS confirmed the suspension |
| `minimumAgeGroup` | TEXT NULL | Reserved for Milestone 5 (age-group rules) |
| `updatedAtMillis` | INTEGER | |

### `audit_log`

Kept short without ever deleting a security entry (Milestone 3, stage 6, `AuditRetention`,
schema v4). Index on `timestampMillis`.

Every insert (`AuditLogDao.insert`) runs in one transaction. Entries fall into two groups:

| Group | Entries | Kept |
|---|---|---|
| Security and recovery | Every `RECOVERY` entry (including wrong PIN or code), `HARDEN`, `UNHARDEN`, and any entry with outcome `AUTH_REQUIRED` or `RECOVERY_IN_PROGRESS` | **All; never deleted** |
| Routine | Everything else | Newest 1000 |

* **Repeated refusals share one row.** A refused attempt (outcome `NOT_AUTHORIZED`,
  `AUTH_REQUIRED` or `RECOVERY_IN_PROGRESS`) identical to an earlier refusal in action, package,
  outcome and detail adds 1 to that row's `repeatCount` and sets its `lastTimestampMillis`
  instead of adding a row. Only refusals since the last other security entry are matched, so a
  recovery start or a protection change still separates the attempts before it from those after
  it. The audit screen shows "N times in total, last at …". This is what stops a flood: hours of
  tapping "Lift restrictions…" during a PIN lockout, or a locked switch, stay a handful of rows
  (JVM test: 10,100 refused attempts → 5 rows).
* The security group still grows with real events: each recovery start, resume or result and
  each protection change (these need the parent's secret or a recovery already started), plus
  one row per distinct refusal after each of them. There is no cap on it.
* Routine trimming is by `id` (write order), not `timestampMillis`, so changing the phone's clock
  can't decide which entries survive. The audit screen lists by latest activity.
* Recovery treats any app named in a `SUSPEND`, `RECONCILE` or `BLOCK_UNINSTALL` entry as possibly
  restricted. Before such a routine entry is deleted, its app is added to `suspension_ledger`, so
  trimming never shrinks the set of apps recovery lifts. Once recovery has completed this step is
  skipped.
* The SQL uses only plain subqueries, because API 29 ships SQLite 3.22, which has no window
  functions or `UPSERT`. It was run on the phone's own SQLite by `AuditRetentionDeviceTest` and
  `MigrationDeviceTest`.

| Column | Type | Notes |
|---|---|---|
| `id` | INTEGER PK autoincrement | |
| `timestampMillis` | INTEGER | |
| `action` | TEXT | `SUSPEND`, `UNSUSPEND`, `BLOCK_UNINSTALL`, `UNBLOCK_UNINSTALL` (M3), `HARDEN`, `UNHARDEN` (M3 stage 4, detail = the item key, `packageName` null), `RECONCILE` (detail `uninstall block` when it re-added a block, or the hardening item key when it re-applied one), `RECOVERY` |
| `packageName` | TEXT NULL | |
| `outcome` | TEXT | `APPLIED`, `REJECTED`, `NOT_DEVICE_OWNER`, `FAILED`, `AUTH_REQUIRED`, `RECOVERY_IN_PROGRESS`; for `RECOVERY`: `NOT_AUTHORIZED`, `STARTED`, `RESUMED`, `APPS_STILL_RESTRICTED`, `OWNER_NOT_REMOVED`, `COMPLETED` |
| `detail` | TEXT NULL | Rejection reason or error message |
| `repeatCount` | INTEGER, default 1 (v4) | How many identical refusals in a row this entry stands for |
| `lastTimestampMillis` | INTEGER, default 0 (v4) | Time of the latest of them; equals `timestampMillis` for a single entry (the migration sets it so) |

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
