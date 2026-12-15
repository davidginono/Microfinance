# AGENTS.md

This file gives coding agents project-specific guidance for working in `Microfinance`.

## Project Overview

- Project: `Microfinance Loan Management System`
- Target: credit-policy-backed, non-deposit-taking microfinance in Tanzania Mainland.
- This is a staff-only accounting package with staff-recorded client details, loan applications and group loans. Borrowers have no login or workspace. The cutover and current approval flow are described in `docs/staff-only-accounting.md`.
- The conversion backlog and implementation gates live in `docs/microfinance-gap-checklist.md`.
- The accounting package and institution-specific report customization goal, dependency order, and acceptance gates live in `docs/accounting-report-builder-checklist.md`. Read it before accounting or report-builder work; checklist creation is not implementation completion.
- Stack:
  - Spring Boot 4.1.x (check `pom.xml` before choosing APIs)
  - Java 25
  - Spring MVC + JSP/JSTL
  - Spring Security
  - Spring Data JPA + Hibernate
  - PostgreSQL
  - Shared local CSS and Tailwind CSS in JSP pages
- Auth model:
  - Session-based authentication
  - Form login
  - CSRF enabled
  - Not JWT-based

## Microfinance Domain

- Use `Institution` for the tenant, `Branch` for its operating location, and `Client` for people applying for or receiving loans. Use `Mteja` and `Wateja` in Kiswahili.
- Preserve existing implementation identifiers unless a migration is explicitly requested:
  - `sacco_id` / `saccoId` = institution / tenant
  - `station_id` / `stationId` = branch
  - `Member` / `memberId` / `memberNo` = existing client or user record / ID / client number
  - `com.sacco.mvp`, existing routes, permission keys, and localization keys remain compatibility identifiers, not user-facing branding.
- Do not require savings, shares, membership contributions, or deposit loading before a loan application or guarantor approval.
- Assess borrowing using verified income and expenses, business or employment details, active debt, repayment history, affordability, guarantor capacity, documents, and collateral where the product requires it.
- Loan products control limits, interest, tenure, fees, repayment frequency, guarantors, documents, collateral, and the approval path. Do not hardcode one approval path for every product.
- Foresight integrations have been removed. Do not reintroduce their clients, configuration, endpoints, dependencies, or network-based savings checks.
- Local schedules and JSON financial snapshots are not proof of posted repayments. Do not present balances as ledger-backed until repayment posting and reconciliation exist.
- Separate verified information from client declarations and unavailable data. Never treat missing history or an unavailable integration as a clean credit record.
- Research and forum discussions inform product discovery; only verified official sources and the institution's approved policy establish compliance requirements. Recheck current Tanzanian requirements for changes to pricing, contracts, reporting, or recovery.

## Run And Build

- Development run:
  - `mvn spring-boot:run`
- Compile:
  - `mvn -DskipTests compile`
- Full test run:
  - `mvn test`
- Packaged run:
  - `mvn -DskipTests package`
  - For workspace timing checks, use the [extracted WAR layout](docs/workspace-navigation-loading.md#standalone-deployment) used by the container.

Default local URL:
- `http://localhost:8080`

## Key Application Areas

- Staff client and loan records:
  - `src/main/webapp/WEB-INF/jsp/onboarding`
  - `src/main/webapp/WEB-INF/jsp/accounting/loans`
- Admin pages:
  - `src/main/webapp/WEB-INF/jsp/admin`
- Group lending:
  - `src/main/webapp/WEB-INF/jsp/groups`
- Shared layout fragments:
  - `src/main/webapp/WEB-INF/jsp/fragments`

## Important Backend Files

- Security:
  - `src/main/java/com/sacco/mvp/config/SecurityConfig.java`
  - `src/main/java/com/sacco/mvp/security/AppUserDetailsService.java`
  - `src/main/java/com/sacco/mvp/security/AppUserPrincipal.java`
  - `src/main/java/com/sacco/mvp/security/AuthzService.java`
- Loan recording and approval:
  - `src/main/java/com/sacco/mvp/accounting/loans/service/LoanRecordingService.java`
  - `src/main/java/com/sacco/mvp/accounting/loans/service/LoanGroupApprovalService.java`
- Staff client recording:
  - `src/main/java/com/sacco/mvp/clients/onboarding/service/OnboardingService.java`
- Group signed papers:
  - `src/main/java/com/sacco/mvp/grouplending/service/SimpleGroupLoanService.java`
- Admin:
  - `src/main/java/com/sacco/mvp/web/AdminController.java`
  - `src/main/java/com/sacco/mvp/service/AdminService.java`

## Workflow Notes

- Loan workflow logic is sensitive. Do not change statuses or transitions casually.
- New applications use draft → recorded → configured user-group review → ready for disbursement / rejected. Personal group guarantees retain their explicit signed-evidence gate before review. Old status identifiers and decisions remain historical compatibility data.
- Preserve historical board decisions and guarantor liability evidence. New approvals use configured staff groups and distinct-person counts; do not restore the retired board, manager or borrower workspaces.
- Keep disbursement, repayment, arrears, default, restructuring, and settlement distinct. Do not mark a loan paid merely because its final due date passed or a top-up was approved.
- Monetary mutations need transactional consistency, idempotency, auditability, and concurrency protection. Corrections to posted financial records must preserve history rather than overwrite or delete it.

## Credit Calculation Rules

- Use `LoanAmortizationCalculator` for quotes and newly generated repayment estimates/schedules; do not add separate double-based financial formulas in controllers, JSPs, or presentation services.
- New quotes use `DECIMAL_PERIODIC_V1`. Preserve stored contracts and unversioned legacy period counts; do not reprice a disbursed loan by refreshing its product.
- Derive draft and submission financial snapshots on the server. Borrower-supplied snapshot JSON is not an authoritative rate, principal, repayment, interest, or policy result.
- Distinguish periodic instalments from monthly affordability amounts. Use the largest scheduled payment and normalize weekly payments consistently; retain exact final principal reconciliation.
- A passing declared cash-flow estimate is not verified creditworthiness. Missing or invalid repayment/cash-flow values must fail the required assessment; do not assume missing expenses or debt are zero.
- Disbursement must not silently change assessed repayment amounts, tenure, or frequency. Keep changed terms on an explicit reassessment/approval path.
- Read `docs/credit-estimate-increment.md` for conventions, compatibility, and open policy/underwriting gates.

## Security Notes

- The app uses Spring Security form login, not JWT.
- CSRF is enabled and used in JSP forms and AJAX requests.
- Role access is enforced in:
  - `SecurityConfig`
  - `@PreAuthorize`
  - `AuthzService`
- Do not weaken route or ownership checks without explicit instruction.
- Institution and branch scope must be enforced on the server for reads, writes, exports, receipts, and document downloads. Do not trust hidden form fields or UI filters as access control.
- Clients and guarantors have no system session. Authorized staff record and access their evidence within institution and branch scope.

### Permission notices for every workspace and action

- Every authenticated workspace and action must name the exact permissions the current user lacks. Cover direct URLs, sidebar and history navigation, tabs, dialogs, searches, async refreshes, forms, approvals, exports, print and downloads. Never show “The workspace could not be loaded” or offer a retry for a missing permission.
- Report missing claims at the server guard that enforces them. Use `MissingPermissionException` and the shared `WorkspaceDenial` response. List only missing permissions with the same localized feature and action labels used in User Access. Distinguish all required permissions, any one permission and alternative groups. Preserve live revocation checks. Never guess from a URL or exception text.
- Return HTTP 403 with the shared permission page for direct requests and `MISSING_PERMISSION` problem JSON for workspace requests. Keep the shell visible. Show one accessible, pale red, red-bordered alert with an error icon, bold “You need permissions” heading, the exact missing permissions and brief administrator guidance in English and Kiswahili. Place it below the breadcrumb or inside the affected form, dialog or region. Stop pending indicators and preserve entered values. Never replay a denied action.
- Keep identity, scope, ownership, workflow eligibility, CSRF, session expiry and technical errors distinct. Never disclose protected records or grant access to explain a denial.
- Verify authorized and denied requests end to end, including a partial permission set, revoked access, a direct link, a workspace transition, an in-place action and a form submission. Check both languages, narrow screens, keyboard access and recovery after a genuine load failure.

## Staff-only accounting mandate (2026-11-11)

- Assignable groups are Super Administrator, Loan Officer, General Manager, Finance Manager, Chief Accountant, ICT Manager, Credit Officer, Accounts Clerk, Customer Care and Accounts Clerk 2. Super Administrator uses the separate platform login. Group assignment and explicit operation claims are separate; never grant new financial or approval claims during migration.
- User-authorized exception (2026-11-17): administrator defaults (`ADMIN`, historical `MINOR_ADMIN`, and `ICT_MANAGER`) include `LOAN_PRODUCTS_CONFIGURE` and `ACCOUNTING_ACCOUNTS_UPDATE`. V166 backfills only these missing claims for existing active admins, preserving other assignments and later explicit revocations. This grants no posting, approval, custom-charge or cross-institution access and does not change the separate platform login.
- Clients remain scoped business records. Staff and client identities are mutually exclusive. Preserve the historical loan, repayment and audit references of clients whose staff access was retired. Do not create borrower credentials, registration, activation, acknowledgement, settings, application or guarantor self-service routes. Retired sessions must fail closed. `MEMBER`, old status/role identifiers and the constrained-false portal column exist only where stored data or frozen evidence requires compatibility.
- Staff use their current assigned institution and branch directly. Branch oversight uses request-local, read-only scope with an explicit claim and the existing resource view claims. Platform-delegated branch administration can assign staff to open branches of the same institution. Ignore old selection-session values and reject a stale principal after its live assignment changes.
- Customized loans are a loan type, not a user-created product. Their only advance configuration is the branch approval workflow. Staff enter each loan’s rate/amount, tenure, frequency and supported charges during recording; do not expose product creation, pricing, limits or other product settings for this type. The existing internal product reference remains only for loan/approval foreign-key compatibility.
- New loan approval plans are versioned by institution, branch and product. Freeze the plan and assessed terms on submission; check current staff permissions and group membership at each decision. Exclude the recorder, submitter, borrower, shared borrowers and authorized company representatives. One person may decide only once per review round.
- Manage each product’s branch approval steps and payout groups in Create/Edit Loan Product → Approval Workflow. Customised loans use the separate Customised loans setup. Eligibility and distinct-person checks still apply to each recorded loan.
- New group lending uses the simple staff-recorded joint contract in `docs/simple-group-loans.md`: one roster, leader, checked group account, signed agreement and parent loan balance. Record actual PDFs, named signers, dates, references and language through `SimpleGroupLoanService`. Never fabricate online openings, client OTPs or digital signatures. Old group-rule, borrowing-authority, cycle and coverage workspaces are retired. Preserve their historical evidence and funded monetary servicing only; legacy unfunded applications cannot proceed and may be explicitly withdrawn and recreated.
- Profile recording does not establish verification. Independent evidence checks and configured KYC gates remain mandatory. Employee numbers are recorded by authorized staff without granting client login access.
- Approval moves no money. Funding remains a separate authorized accounting transaction. Payment corrections may restore an already-funded loan's active status without creating a fresh loan approval or rewriting its contract.
- `V154__staff_only_accounting.sql` and `V155__staff_recorded_group_papers.sql` preserve client identities and financial/audit history. Apply deployment migrations with a verified backup; use isolated temporary databases for migration tests. See `docs/staff-only-accounting.md`.
- Deploy this removal from a clean build (`mvn clean verify`), so compiled copies of deleted controllers cannot survive in the package. Do not clean the output of an application that is currently running from that directory.

## Spring Boot Backend Skill

- Before every backend task, read and follow the project-local [`springboot-1k-rps-optimization` skill](.agents/skills/springboot-1k-rps-optimization/SKILL.md). This is mandatory for backend implementation, fixes, refactoring and review, including controllers, services, DTOs, repositories, models, database queries/migrations, transactions, authorization, concurrency and performance.
- Keep feature-first Controller → Service → Repository → Model responsibilities, with DTOs at request/view boundaries. Only the owning service layer may call persistence; enforce institution, branch and record scope there.
- Use bounded queries, exact decimal money, short transactions, explicit claims and tested idempotency/concurrency controls. Follow the skill's verification requirements for the affected work.
- Treat 1,000 requests/second as a measured workload target. Document the workload, environment, latency/error criteria and results before claiming that capacity; compilation or correctness tests are not throughput evidence.

## Project UI Skills

Before every UI task, read and follow both the project-local UI governance and UI style skills below. This is mandatory for UI implementation, fixes, restyling and review, including JSP, HTML, CSS, JavaScript, shared fragments and controller-backed page flows. Also read and follow the table skill whenever the task affects tables, registries, queues, reports or pagination:

- [`microfinance-ui-governance`](.agents/skills/microfinance-ui-governance/SKILL.md): page flows, navigation, lending information, localization, and financial-action states.
- [`microfinance-ui-style`](.agents/skills/microfinance-ui-style/SKILL.md): shared ERP shell, controls, forms, modals, and responsive presentation.
- [`microfinance-table-standard`](.agents/skills/microfinance-table-standard/SKILL.md): client registries, review queues, repayment records, collections, reports, and pagination.

Tasks that affect both backend and UI must follow both sets of requirements. Use these project-local skills rather than a global skill with the same name or an old SACCO-specific skill.

The root `SKILL.md` routes to these maintained instructions. These are the project-specific UI references for this repository; old SACCO-specific skills are not its domain or branding specification. Keep reusable shell patterns without importing SACCO savings, share, or membership assumptions.

## UI Conventions

### Loan configuration and receipt batches (2026-11-12)

- User update (2026-11-17): Edit Loan Product's Map to COA accounts tab shows account links only, with simple read-only charge-account values beside the principal/interest controls. Keep charge-policy references, timing, insurer details and the independently authorized charge setup form in Repayment & Charges. Charge setup errors must reveal that tab and retain entered values. Account display never activates charges or replaces missing policy/insurance evidence.
- Approval workflows owns penalty review groups. Loan application review stages and payout groups belong in loan product creation and editing, or Customised loans for ad hoc loans. Voucher approval keeps its own configuration.
- Receipt batch details render their scoped summary on the server, then refresh through the existing JSON editor. Keep compact shared table controls, contained row scrolling, a useful empty state, local retry errors and unframed bottom actions. Posting remains disabled until current batch state and existing permissions allow it. Do not alter receipt validation, approvals or posting to restyle the page.
- The shared shell mounts modal overlays on `document.body` before workspace initialization; receipt batch confirmation must resolve that mounted dialog. Repayment imports require funded, ledger-backed client loans in the current branch and an active asset posting account with Cash, Bank or Mobile Money purpose. Empty setup is not permission to broaden scope, reclassify accounts or invent loans; use isolated fixtures for import checks.

### Poor connections and duplicate submissions (2026-12-15)

- Follow [workspace network resilience](docs/workspace-network-resilience.md) for every workspace, form, dialog and background request. Use the existing request-bound spinner and shared English/Kiswahili live status after 3 and 8 seconds. Give immediate offline feedback and clear stale messages on completion, cancellation and navigation.
- Mark only reviewed, same-origin, side-effect-free fetches with `workspaceRead:true`. Cancel superseded reads. Never repeat a command, claim denial, export, number reservation or session action on a timer, reconnect or generic retry.
- Keep the active form, files, CSRF, submit button value, validation and existing business keys. Use shared tracked submission or `workspaceCommand:true` for supported JSON writes. Check a lost response using its original reference. An unknown result must block repetition and offer a status check. Only a definitive refusal before dispatch permits a fresh explicit attempt. Keep native authentication and logout available.
- Require transactional idempotency, authorization, audit and concurrency protection in the owning service for every financial change. A network receipt only acknowledges a request. It cannot prove settlement, posting or completion of a queued job. Never store form data, files, client information or credentials in browser storage.
- Test double activation, loss before arrival and after commit, delayed arrival, reconnect, an unavailable status service, permission loss, stale navigation, narrow screens and both languages. Assert the database effect count as well as the UI state.

### Workspace performance (2026-12-15)

- Treat speed as part of every workspace change. Target visible feedback in under 100 ms from activation, usable controls in under 500 ms on the first visit and under 300 ms on repeats, and the first authorized page of standard register data in under 1 second. Give reports immediate feedback and update the affected section progressively. These are targets to verify, never artificial delays or request timeouts.
- Test a cold packaged app and fresh browser, then navigate away and back in the same signed-in shell. Measure click to visible feedback, controls ready and data ready separately. Include a narrow viewport, keyboard activation, slow and failed requests, permission denial and rapid navigation. For shared changes cover accounts and versions, transactions, clients, loans, vouchers, dashboards and reports. Record the environment, fixture size, sample counts, errors, results and missed targets. Separate simulated browser tests from server measurements. See [workspace performance](docs/workspace-navigation-loading.md#performance-checks).
- Profile slow server work, SQL, JSP rendering, duplicate or sequential asset requests and browser initialization before optimizing. Keep packaged JSP precompilation, reuse versioned shared code with fresh page bindings and avoid blocking navigation on optional data. Keep all authorization, session, CSRF, institution, branch, workflow and audit checks live. Never cache or prefetch protected workspace HTML, financial records or form values to meet a timing target.

### Workspace rendering and branding (2026-10-21)

- Use the classic AWS navy top bar (`#232f3e`) and white text-led sidebar, with blue active links and no legacy dark/orange submenu selection. The Microfinance wordmark ends in a tick; the supplier mark uses a transparent SVG without a dark background or dark dot. Institution names come from the scoped registry, never a shared hardcoded tenant name.
- On initial loads and workspace transitions, show one 40px near-black spinner at the top left of a blank workspace canvas. Keep the connected header and sidebar visible. Reveal real pages once their styles and controls are ready. Use request-bound spinners inside pending values, lookups, tables, reports and dashboard sections. Avoid skeletons, unfinished controls and duplicate toolbars.
- Shared UI initialization uses `WorkspaceNavigation.onReady`, independently of unrelated image/frame/window-load completion. Keep shared styles connected, prepare destination styles before replacing content, and preserve native financial forms, CSRF, permissions, edited values and local error recovery. Apply this contract across all shared-shell workspaces.
- Financial statements use the title Reports Preview and bottom-right Save Draft action. Tab requests replace only the report section, with its own spinner; preserve the workspace, tab bar, view settings and action forms, updating their selected-report context after success.
- Remove superseded UI at its source instead of retaining hidden layouts, duplicate theme declarations or obsolete component handlers behind newer overrides. Check JSP, JavaScript, Java-generated markup and dynamic asset/class references before deletion; retain live compatibility identifiers, browser fallbacks and current request-owned components.

### Versioned chart of accounts (2026-10-18)

- Account creation, metadata edits, deactivation and reactivation use account versions with institution-wide automatic or independent approval configuration. Save draft retains an incomplete proposal; Save version validates and either approves/applies it automatically or freezes it for a different authorized reviewer. The current account remains effective until approval. This supersedes older direct-only COA guidance.
- Preserve submitted snapshots, reasons, real reviewer decisions and permanent audit events. New configuration/review claims require explicit assignment. Account codes, classification, balance type, purpose and hierarchy retain their existing immutability protections. Existing account baselines do not establish historical approval; old journal lines without version evidence remain unchanged. See `docs/account-version-approvals.md`.

### Role-based voucher rules and clean UI (2026-10-23)

- The new voucher rule model supersedes the older configuration: branch/type/individual-or-batch amount rules, ordered roles with distinct-person approval counts, immediate routing of complete new vouchers, and automatic posting or maker posting after final approval. New rules apply immediately to new requests; pending requests keep their recorded revision. Preserve historical approvals, scope, explicit claims, specialized loan safeguards, transactional posting and linked reversals. See `docs/voucher-approval-workspaces.md`.
- All future UI work must use short, familiar English/Kiswahili labels and simple forms. Omit routine explanations, subtitles, repeated headings and duplicate words. Keep pages clean while retaining accessible names, essential financial facts, required disclosures, errors and recovery actions. Follow the maintained project UI skills.

### Configurable voucher approvals (2026-10-18)

- The user's newer instruction enables approval for **individual ordinary receipt/payment/journal vouchers and batches according to branch configuration**. This supersedes the no-approval restriction below only for configured scopes. Preserve direct posting when individual approval is disabled and preserve specialized loan receipt/repayment safeguards. All workspaces and actions require explicit claims; do not grant them automatically. See `docs/voucher-approval-workspaces.md`.

### Loan and portfolio report Excel export (2026-11-08)

- The user authorizes Excel (.xlsx) for Disbursed Loans Audit, Expected Repayments, Loan Repayment Transactions, Loan Portfolio, Portfolio at Risk, Portfolio Detail Analysis, and the loan portfolio risk/ageing workspace. Keep the same filters, recorded cutoff, explicit FINANCIAL_REPORTS_VIEW / LOAN_REPORTS_VIEW / FINANCIAL_REPORTS_EXPORT claims and branch scope. Institution-wide risk exports require FINANCIAL_REPORTS_INSTITUTION and contain aggregates only. Keep exports bounded, read-only and audited. Preserve unknown figures, signed corrections and exact money. This exception does not enable CSV or Excel for vouchers, cashbook or daily collections.

### Payroll schedule Excel export (2026-10-21)

- The user authorizes employer-ready Excel exports of frozen payroll deduction schedules alongside PDF/print. Preserve the frozen snapshot, institution/branch scope and explicit payroll VIEW/EXPORT claims. Exporting never posts repayments or records employer results. This exception does not enable Excel/CSV for vouchers or other operational reports. See `docs/payroll-deductions.md`.

### Core accounting mandate (2026-10-08)

- Receipt vouchers, payment vouchers and journal vouchers support multiple transactions and accountant **direct posting**. Do not add submission, verification, maker/checker, approval or release-gate steps to these core workflows or fabricate approval evidence. Server-side accounting validation, scope, closed-period protection, audit, idempotency and linked reversals remain mandatory.
- Core vouchers and existing operational reports remain **PDF and print only**. The user's 2026-10-15 financial-statement mandate specifically enables PDF/print and Excel for the new statement workspace, its notes, trial balances and ledger drill-downs. Details controls appear only in screen previews, never in either export. This exception does not enable CSV, legacy non-PDF artifacts or Excel for vouchers/other reports; imports remain separate from exports.
- Ordinary core vouchers use ordinary posting accounts and cannot bypass loan controls. The receipt form's explicit Loan repayment purpose delegates to `LoanRecordingService` and `LoanRepaymentLedgerService`; its immutable receipt envelope groups their postings without creating another journal. Preserve due-date allocations, transactional all-row posting, scope and independent linked corrections. See `docs/unified-receipt-vouchers.md`. Existing lending approvals and historical specialized accounting records retain their own safeguards.
- Permanent UI architecture references: [Cloudscape create](https://cloudscape.design/patterns/resource-management/create/), [table view](https://cloudscape.design/patterns/resource-management/view/table-view/), and [details](https://cloudscape.design/patterns/resource-management/details/). Apply their behavior using the existing JSP/shared ERP shell; these references do not authorize a React/framework migration.
- Use separate receipt, payment and journal registers; bounded server-side filters/pagination, single-row selection, disabled selection-dependent toolbar actions, independent Create, focused full-page multi-transaction creation, and record-specific details with PDF/print. Clear selection on query, sort, page or history restoration; no row Actions column.
- The feature architecture and limitations are recorded in `docs/core-accounting-vouchers.md`. This mandate supersedes earlier checklist approval gates for core vouchers only; it does not declare the complete accounting/report-builder backlog finished.

- Shared shell styling lives primarily in:
  - `src/main/webapp/WEB-INF/jsp/fragments/header.jspf`
  - `src/main/webapp/WEB-INF/jsp/fragments/sidebar.jspf`
- Treat the sidebar as the only global navigation for staff workspaces.
- Do not add duplicate navigation actions inside page bodies for destinations that already exist in the sidebar.
- Keep dashboard routes focused on summary cards and high-level KPIs. Do not place registry tables, cross-workspace listings, or alternate route launchers on dashboards unless explicitly requested.
- Keep portfolio views and registry views separate when both exist:
  - `Institutions` should remain a focused portfolio/workspace view
  - `Institution Registry` should be its own sidebar destination and view
- Keep visual changes consistent with the current ERP-style staff layout. Rebranding does not authorize a framework migration or a wholesale visual redesign.
- Staff client forms use the shared `onboarding/profile-editor.jspf`, `profile-fields.jspf` and `profile-actions.jspf` with `client-profile-wizard.js`. Keep identity edit permissions, consent and document access scoped. Staff creation and editing save recorded revisions. Preserve historical drafts and never store profile values in browser storage.
- Staff with the scoped client onboarding claims create or save client profiles directly. A staff save records the profile with optional attachments and no review submission. Independent verification and lending KYC gates use their existing evidence. Preserve earlier client-submitted revisions and staff checks in history.
- Keep panel-header and toolbar action buttons compact by default. Do not stretch actions such as Restore Default Permissions to full width unless a specific mobile form flow explicitly calls for it.
- Workspace table values align with their column headings at the left leading edge, especially Debit/Credit and amounts; do not right-align amounts across wide columns. Retain tabular numerals, precision and contained horizontal scrolling. Standalone PDF/print financial layouts are separate.
- Resource table IDs/codes link directly to their existing authorized details destination using the shared blue `resource-table-id-link` style. These native navigation links do not require checkbox selection; selection still controls toolbar commands. Keep missing or unauthorized destinations as plain text and preserve the no-row-action-button rule. See the project table skill.
- Use one shared modal language across the app. Default to the shared modal shell with calm white surfaces, modest system-aligned corner radii, thin grey borders, light shadows, right-aligned footer actions, and a simple top-right close icon.
- Reduce short-term memory overload:
  - keep page-header explanations brief
  - keep card-header helper text brief or omit it when the title already explains the section
  - avoid stacking multiple instructional sentences when one short line is enough
- Use informal, very simple English ("baby English") for user-facing names and labels on pages, menus, buttons, fields, columns and statuses. Use short, everyday words such as `Client type` and `Save changes`. Match that simplicity in Kiswahili. Keep the tone respectful, retain required financial terms and disclosures, and keep internal codes out of labels unless needed.
- Show principal, due interest, fees, arrears, and total outstanding separately. Do not label the sum of future scheduled payments as today's settlement amount.
- Use `TZS` for monetary context and distinguish transaction dates from instalment due dates. Keep approved rates and their time basis visible where clients make lending decisions.
- Use the existing English/Kiswahili message bundles; do not hardcode English-only labels or invent untranslated regulatory disclosures. The default-language and digital-lending release requirements are tracked in the conversion backlog.
- Keep mandated pricing, consent, guarantor liability, error, and complaint information even when reducing helper copy.
- Preserve responsiveness across:
  - small mobile screens
  - tablets
  - laptops
  - ultra-wide screens
- If changing modal behavior, ensure overlays are appended to `document.body` and cover the full viewport.

## Editing Rules

- Prefer minimal, targeted changes.
- Removal requests require removal at the source, including code made unused by the change: page templates, route handlers, navigation links, form branches, JavaScript listeners, CSS, imports, assets, labels and obsolete tests. Do not retain an equivalent hidden, disabled, renamed or unreachable implementation. Search static and dynamic references, remove only the affected feature's orphans, and verify the surviving flow. Preserve live shared dependencies, authorization, audit history and financial records; retain compatibility behavior only when it is still required and explain that requirement.
- After completing and verifying a user-requested change, automatically create a local Git commit unless the user explicitly asks not to commit.
  - stage only files changed for the current request; never include unrelated or pre-existing worktree changes
  - use a concise commit message that describes the completed change
  - do not amend an existing commit and do not push unless the user explicitly requests it
  - if the current change cannot be separated safely from unrelated edits, leave it uncommitted and clearly report why
- Always consider RESPONSIVENESS FOR MOBILE DEVICES.
- Reuse existing services and controller flows instead of duplicating logic.
- Avoid changing database structure unless explicitly required.
- Avoid changing seeded business rules unless explicitly requested.
- Use `Loan ID` and the current recorded/submitted/ready/rejected labels for new loans. Older manager, board and guarantor status labels describe historical records only.
- The institution is the tenant boundary; branch scope is the default workspace boundary for branch-bound roles:
  - filter workflows, registries, reports, client lists, incidents, and loan listings by institution and the selected branch
  - `LoanApplication.stationId` is the first-class branch reference for loan workflow, reporting, archive, queue, and loan-document visibility paths; prefer it over rebuilding scope from the applicant record
  - if a record lacks a first-class branch reference, call that out clearly before widening access
  - institution-wide risk aggregation needs explicit authorization and minimal returned information; it does not authorize cross-branch registry access

## Testing Checklist

After workflow or UI changes, validate as applicable:

- Staff records:
  - `/finance/clients/onboarding`
  - `/finance/loan-records`
  - Create/Edit Loan Product → Approval Workflow, Customised loans, and Approval workflows → Late loan penalties
  - record-specific staff review, group agreement and loan-history routes
- Admin:
  - `/admin/dashboard`
  - `/admin/users`
  - `/admin/settings-controls`
- Group approvals:
  - ordered distinct-person decisions, frozen revisions, rejection and resubmission
  - retired borrower sessions denied and removed routes absent
- Accountant and disbursement:
  - validate the affected queues and record-specific actions when those areas change

Also check:
- login still works
- logout still works
- sidebar/mobile nav still works
- notification and profile dropdowns still behave correctly
- no horizontal overflow appears on common screen sizes
- responsiveness for mobile devices
- institution/branch isolation and client ownership on affected routes
- for financial changes: partial payments, rounding, duplicate submissions, reversals, concurrent posting, backdated payments, early settlement, and reconciliation

## Practical Guidance For Agents

- If the user asks about authentication, answer in terms of session-based Spring Security unless the code has been changed.
- For current approval statuses, inspect `LoanGroupApprovalService` and `LoanRecordingService`. `LoanWorkflowService` retains staff draft handling only.
- If the user asks about a page layout issue, inspect shared fragments before editing individual JSPs.
- If a modal is visually broken, check whether it is trapped inside the page shell instead of being attached to `document.body`.
- For repayment or balance work, start with `LoanRepaymentLedgerService` and `docs/repayment-ledger-increment.md`, then inspect `RepaymentScheduleService`, `LoanPresentationService`, and `LoanAnalyticsService`.
- `V41__local_repayment_ledger.sql` opens no legacy balances. New ordinary disbursements initialize their ledger within the disbursement transaction. Legacy and top-up loans require separately verified opening/settlement work.
- Repayment history, allocations, and journal entries are append-only. Corrections use linked reversals by a different authorized staff member. Never bypass their database protections or assign repayment claims automatically.
- Do not delete ledger-backed loans, institutions, or referenced accounts. Deactivate access instead; repayment audit events are excluded from routine operational cleanup pending an approved financial-record lifecycle.
- The user's 2026-10-19 instruction permits verified TZS repayments of arbitrary positive amounts up to remaining principal, interest due and supported outstanding charges. Preserve due-interest/charge priority, then allocate excess to future principal. Full early repayment records future-interest exclusions separately through V79, without changing contractual interest or recording excluded interest as cash; linked independent reversals restore them. Overpayments/unapplied credit, new fees and channel reconciliation remain separate capabilities. See `docs/repayment-ledger-increment.md`.
- For affordability or guarantor changes, inspect `EligibilityService` and `LoanQualificationPolicyService` before modifying application or review pages.

## Safe Defaults

- Assume business logic should remain unchanged unless the user explicitly asks for a workflow change.
- Assume responsiveness matters for every UI change.
- Assume user-facing IDs and labels should remain readable and domain-friendly.
- Assume production changes must preserve a path toward at least 1,000 requests per second:
  - never add unbounded `findAll()` or institution-wide list loading on request paths
  - prefer institution/branch-scoped `Pageable`, `count`, `exists`, `top`, and aggregate queries
  - keep loan submit and review transactions short, indexed, and free of avoidable external or file work
  - avoid hot-row locks where a small allocation block, queue, or async worker preserves correctness
  - keep outbox/report/notification work batchable and configurable
- This performance target is an architectural constraint, not a verified throughput claim.
