# Recovery on poor connections

## Staff experience

Keep a single request-bound spinner in the affected region. After three seconds the shared live region in `workspace-network.js` asks staff to keep the page open. The words appear beside the spinner, or just outside a busy button to preserve its label. A short fade and slide respects reduced motion. A browser offline event takes priority. This works after the shell has arrived. A browser cannot display application feedback before it receives the first document and scripts.

Safe workspace reads wait for connectivity and stop when superseded. The initial request and at most two further attempts use increasing delays with jitter on transport failure or HTTP 502, 503 or 504. Respect server retry instructions, explicit cancellations and the caller's deadline. Never opt an operation with side effects into `workspaceRead:true`. Exports, session actions, opening notifications, creating resources and reserving numbers are examples. A failed body read or an exhausted retry budget uses the owning component's recovery UI.

## Commands

Same-origin workspace POST forms use the existing action, encoding, submitter and CSRF fields. The shared shell preserves the original form and file inputs during a connection failure. Existing validation recovery remains available through `data-workspace-submit="recover"`. Supported JSON commands use `workspaceCommand:true` for loan review, disbursement batches and receipt editing and processing. Passwords, OTP, logout, language changes, previews, validation requests and explicit native navigation retain their own handlers. Never queue writes for reconnection.

1. If already offline, keep the form open and ask for an explicit submission later. Do not start a command.
2. Assign one random UUID to a dispatched attempt. Preserve all existing domain request keys, versions, claims and service checks. Disable duplicate activation while pending. The live document retains fields and files. Only opaque outstanding references are added to the current history entry for recovery after reload.
3. On a transport error, timeout or broken response, check the same reference using a CSRF-protected POST to `/workspace/submissions/check`. A check never calls the original handler. Check again on reconnect if interrupted. A pending response gets bounded checks with backoff. Show the reference and Check again when the result remains uncertain.
4. A confirmed request was accepted. Verify the actual record or job status before proceeding. A batch can still be running. Only a definitively unreceived request permits a fresh explicit attempt. Never infer payment, approval, settlement or a failed posting from transport status.

## Server and rollout

Deploy Flyway migration V226 with the backend and refresh static assets together. Back up the database first. All nodes serving participating commands must enforce the same admission check against the same database before enabling checks in clients. An older node that ignores the header cannot be protected by this protocol.

The primary key in `workspace_submission_receipt` admits one handler for an ID. A separate short transaction commits admission before dispatch. A check that arrives first reserves the ID as NOT_RECEIVED. Any late upload with that ID receives HTTP 409. Status is scoped by a digest of the authenticated staff identity, session, institution, branch and claims. A different scope receives no result. No payload, credentials, file contents or response bodies are stored in receipts.

Only audited success redirects and explicitly accepted JSON responses confirm a request. A rendered validation page or an unrecognized result stays unconfirmed. A process failure between business commit and acknowledgement may leave a pending receipt. Check the authorized business record and audit trail in that case. Never remove or reset a pending entry to force another submission. Receipt rows are retained to prevent late replay. Monitor growth and plan retention together with the system's replay window.

The admission reference complements business idempotency. Separate user actions with new keys, raw native requests and other devices need the owning service's uniqueness and transaction safeguards. A forced close, expired session, device failure or full reload can discard unsaved inputs. Save a server draft where available. Never put client data or files in browser storage.

## Verification

Run `node --test src/test/js/workspace-network.test.cjs` and the navigation and component suites. Run `SubmissionTrackingTest` and `SubmissionPostgresTest` with `SUBMISSION_TEST_JDBC` pointing to a disposable localhost database and `PGUSER` and `PGPASSWORD` supplied securely. The PostgreSQL test uses a separate temporary schema. Run the relevant voucher and posting tests in their own isolated databases.

In a fresh browser, interrupt a workspace load, reconnect and delay the next read past eight seconds. Verify localized feedback, cancellation and removal after completion. Interrupt a draft before arrival, send its delayed original and verify rejection. Then let a new draft commit, drop the reply, check the reference and replay the same request. Verify one record in the database. Check partial permissions and session loss separately. No denial should offer to retry a command.

### Local verification on 15 December 2026

The JavaScript suite passed 600 tests. The selected Java suites passed 222 tests, including PostgreSQL admission races and 77 voucher database tests. Java 25 and PostgreSQL 17 ran against isolated databases. The disposable copy of the voucher test used the scratch database password from the environment in place of the fixture's empty password. All JSPs precompiled successfully.

Headless Chrome exercised English and Kiswahili with synthetic staff data. At 375 pixels wide the workspace resumed after reconnect, showed both delayed messages and cleared them. A forbidden destination returned one 403 with no retry. Across two dropped replies and one ordinary submission, the database held three confirmed requests and three receipt drafts. Both delayed originals were rejected. Reloading the Kiswahili page checked the same reference and a repeated click sent no new command. Browser tests created drafts only. They did not move money or simulate a full server crash.
