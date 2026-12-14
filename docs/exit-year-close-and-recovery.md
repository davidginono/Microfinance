# Client exit, financial years and institution recovery

## Client exit

Assign Client exit permissions in User Access. Request permission also allows cancellation. Confirm permission allows staff to close a pending exit after clearance. Open Client details and choose **Client exit**. Use the existing loan, repayment, refund and collateral workflows to resolve each blocker. A correction that restores an obligation returns the client to **Exit requested** with a new history event. Branch scope controls the details shown for each blocker.

## Financial years

Open **Accounting Setup → Financial years**. Opening the first calendar year activates institution-wide posting-date protection. Open the next year before its first transaction. Staff can service existing loans in the new year while the previous year is being closed.

- In **Close settings**, staff choose the retained earnings posting account. In **Accounting Setup → Approval workflows → Year-end close**, authorized staff choose direct close or a reviewer for the open year. Existing years default to independent review. A new year inherits the previous year's settings when opened. Changes require an open year and a recorded reason. Configure is explicitly assigned.
- Each branch checks its physical bank statements against the existing Cash Book and General Ledger. Staff with Financial years View and Update confirm completion, enter the paper file reference and attach a signed PDF if their year’s Close settings require one. By default a paper reference is sufficient. The staff identity, time and posted bank activity covered by the confirmation are recorded. A subsequent bank posting affecting that branch's year-end balance requires a fresh confirmation, even if the net balance is unchanged. The close uses no bank-feed matching or bank-disbursement match counts.
- Review the generated closing journal for the assigned branch and choose **Process closing journal**. The journal clears posted income and expense movements into the selected equity account at 31 December, including a loss or break-even year. Existing classified closing entries are included when computing what remains. The normal journal and equity permissions and branch voucher approval policy apply. An approved voucher still needs posting according to that policy. The close requires cleared nominal accounts and completion of pending postings for every included branch.
- With independent review, an authorized preparer uses **Send for review**. A different authorized closer closes the reviewed figures or returns the year with a reason. Changes affecting the review require a new snapshot. With direct close, the staff member with Financial years Approve may close the open year immediately after the same branch and ledger checks. Both paths capture the institutional statements using the existing Financial reports View, Balance Sheet View and institution-wide report permissions. The year history retains the frozen trial balance, statement reference and audit decisions.
- **View next year's opening balances** on a closed year shows the balance-sheet accounts carried forward from the frozen ledger. No opening journal is posted. **Accounting Setup → Opening balances** is for the initial branch balances and their linked corrections. The latest closed year can be reopened with Financial years Reverse and a reason. Its previous review remains available.

## Platform recovery setup

Use the existing separate platform login. Assign the requested accounts the explicit `INSTITUTION_RECOVERY_VIEW`, `INSTITUTION_RECOVERY_BACKUP`, and `INSTITUTION_RECOVERY_RESTORE` claims through the deployment's controlled platform claim provisioning. Each command also requires View. Register these as ordinary `member_access_claims` rows for the identified platform accounts. Institution User Access can assign the client and financial-year claims.

The web application enables the commands with `APP_RECOVERY_ENABLED=true`. Launch the recovery worker as a separate process from the same built WAR. Its queue login needs SELECT and UPDATE on `institution_recovery_operation` and the SELECT access required for its active-platform-identity and explicit-claim checks on `members`, `member_staff_roles`, and `member_access_claims`. Grant no tenant-table write privileges to that login. The backup source login needs read access to the reviewed inventory, Flyway version, and `pg_control_system()`. Point it to the primary used by the web application so the file coordination locks share the same PostgreSQL server. Mount the same live upload and institution media roots read-only in the worker.

| Worker setting | Value |
| --- | --- |
| `APP_RECOVERY_ENABLED` | `true` |
| `APP_RECOVERY_QUEUE_URL`, `_USER`, `_PASSWORD` | Restricted queue connection |
| `APP_RECOVERY_SOURCE_URL`, `_USER`, `_PASSWORD` | Read-only live data connection |
| `APP_RECOVERY_TARGET_URL`, `_USER`, `_PASSWORD` | Maintenance connection to the dedicated recovery cluster with database creation access |
| `APP_RECOVERY_TARGET_SYSTEM_ID` | The recovery cluster identifier from `select system_identifier::text from pg_control_system()` |
| `APP_RECOVERY_TARGET_READER` | Optional separate read-only operator role on the isolated cluster |
| `APP_RECOVERY_TARGET_FILES_ROOT`, `APP_RECOVERY_WORK_ROOT`, `APP_RECOVERY_SCHEMA_ROOT` | Existing absolute private directories for recovery files, encrypted staging, and trusted schema archives |
| `APP_RECOVERY_PG_RESTORE` | Absolute executable path for the matching PostgreSQL client |
| `APP_RECOVERY_WRITE_STORE`, `APP_RECOVERY_WRITE_KEY` | Archive storage ID and encryption key ID |
| `APP_RECOVERY_KEYS_K1` | Base64-encoded, securely generated 32-byte master key when the key ID is `k1` |
| `APP_UPLOADS_FILES_ROOT`, `APP_SACCOS_FILES_ROOT` | Read-only copies or mounts of the paths used by the live app |

For a filesystem store with ID `disk`, set `APP_RECOVERY_STORES_DISK_TYPE=filesystem` and `APP_RECOVERY_STORES_DISK_ROOT` to an absolute, private durable mount outside live storage. For an object store with ID `object`, set `APP_RECOVERY_STORES_OBJECT_TYPE=s3` and supply `BUCKET`, `REGION`, and optionally `ENDPOINT` and `PREFIX` under `APP_RECOVERY_STORES_OBJECT_`. Give the worker an AWS SDK credential chain with access to that private prefix. Use HTTPS for off-host endpoints. Keep previous store and key IDs configured while their archives must remain readable. Keep the encryption keys and archives in separately protected storage.

Build the trusted schema archive from a clean, disposable database migrated with the same release. Run `pg_dump --format=custom --schema-only --no-owner --no-privileges` against that database, placing the file at `<schema-root>/<Flyway version>.dump`. Retain the release worker and schema archive for older format or schema versions. Capture uses the checked-in ownership and column inventory, and fails on schema drift.

From the exploded WAR directory, start the worker on Linux with:

```bash
java -cp 'WEB-INF/classes:WEB-INF/lib/*:WEB-INF/lib-provided/*' com.sacco.mvp.platform.recovery.service.RecoveryWorker
```

On Windows, use semicolons as class path separators. The worker polls the queue for manually requested operations and checks the requesting account's current platform claims before each attempt. A restored database is published after the trusted constraints load and the captured table, file and journal checks pass. The recovery reference names both the database and the isolated file directory, whose `uploads` and `institutions` children hold the recovered media. Failed targets stay private for operator inspection. A retry uses a new isolated target. Keep the worker separate from the production application datasource and its credentials.
