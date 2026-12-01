# Individual voucher maker access (2026-11-30)

Staff with View and Create for a voucher type can send their own individual receipt, payment, or journal voucher into the branch's configured approval workflow. They can open its status and post it after final approval within their current institution and branch. Create is the existing voucher-type posting permission. Automatic posting for individual vouchers uses the same current maker permissions. The approval register, draft saving and editing, supporting documents, batch commands, and approval decisions use their own permissions.

# Role-based voucher approval rules (2026-10-23)

This user-authorized replacement supersedes the configuration and routing described in the historical sections below. It applies to ordinary receipt, payment and journal vouchers. Specialized loan receipts and loan collection batches retain their existing ledger safeguards.

## Rules

Configuration remains under Vouchers, with explicit VOUCHER_RULE_VIEW/CONFIGURE access and institution/branch scope. Each voucher type has up to 20 rules. Each rule chooses One voucher or Batch, an inclusive From amount and exclusive Below amount (blank means no upper limit), one to ten ordered role steps, one to ten distinct approvals per step (50 total), and Post now or Maker posts after approval. No seeded thresholds, automatic approvals, force-approval option, named-person picker or permission grants are introduced. Staff roles are the institution's existing assignable roles, not new authority bundles.

Rules cannot overlap within the same voucher type and level. Gaps fail closed when an amount is submitted. Amounts come from server-resolved posting plans: the complete voucher total, or the sum of every voucher total in a batch, including journal batches. A balanced journal counts one side only. A level with no rules retains the existing unconfigured/direct-posting boundary; a configured level cannot bypass its rules. Batch creation is offered only when batch rules exist.

Saving activates a new immutable policy revision immediately. Complete ordinary voucher creation validates and routes in the same transaction; no separate initiation is needed. Save draft leaves incomplete work editable. Ordinary voucher registers offer Create batch; its maker adds/corrects vouchers and sends the whole batch from its details. Batches contain one voucher type, up to 50 vouchers and 2,500 transaction rows. Existing editor routes cannot append unknown item IDs. Only the owning maker can add/remove unposted batch items, and removal retains an audit event. Sending freezes all contents and the selected rule, role steps, amounts, posting option and policy revision. Corrections/withdrawal/resubmission start a new round using the current rules; posted history remains immutable.

## Decisions and posting

The Receipts, Payments and Journals registers include approved individual vouchers awaiting posting and show posting failures. These rows use the approval number and open the approval record for authorized staff. After posting, the register shows the issued voucher once and accepts the original approval number in searches for staff who can view that approval. PDF and print use the issued voucher. Unposted batches are managed in Voucher Approvals.

When the maker selects an eligible individual voucher, **Actions → Post** opens its posting confirmation. The maker needs View and Create for that voucher type. Batch posting continues to require the workspace's View and Post permissions.

VIEW permits only the scoped queue and authorized voucher types. Approval also requires the current step's role, explicit VOUCHER_APPROVAL_APPROVE and current active staff access. Rejection additionally requires VOUCHER_APPROVAL_REJECT. The maker cannot approve, and a person can approve only once per round across all steps. A role step advances only after its required distinct approvals; later roles cannot approve early. Configuration and routing check staff capacity, including cross-role overlap, using bounded candidate queries and batched effective claims. Submission excludes the maker from that capacity check. Missing/revoked staffing blocks routing; it never skips a step.

Pending and already-approved requests keep their recorded policy revision after new rules are saved. Posting checks the archived revision, immutable plan, current accounts, period, maker's current permissions and scope. Maker posts permits only that maker's explicit Post action. Post now queues durable automatic work after final approval, attempts immediately after browser approval, and scans at most ten ready rows every five seconds for crash recovery. Automatic posting acts on the maker's instruction with that maker's freshly resolved permissions; it grants no posting authority to approvers. Final approval commits independently of posting. Failure leaves Approved with Posting failed and permits an authorized maker retry; it does not create a new approval round. Stable keys, locked envelopes and transactional all-row posting prevent duplicate/partial journals. Disabled or moved makers produce a visible failure rather than cross-branch posting. Approval alone never represents a payment or bank release.

## Upgrade and UI

V89 adds posting-choice/rule-model snapshots, decision-step evidence and a bounded automatic-posting index. Old rules and decisions stay in immutable history. Legacy active rules cannot route new requests until an authorized user saves replacement role rules. Previously initiated/approved requests retain their historical route; no historical approvals are fabricated. All claims must already be assigned explicitly.

The replacement UI uses short English/Kiswahili labels, one simple rule form, numbered role rows and compact actions. The old IF/THEN table, approver dialog, two-stage controls, force option and saved-rule test panel are removed. The approval queue has three quick filters; history is collapsed. The maintained UI skills now require minimal text, no routine explanations/subtitles and clean, accessible mobile layouts for all future UI work.

The access matrix groups voucher workspace and decision permissions in one Voucher approvals row. Voucher approval rules is a separate row with its own View and Configure permissions. Supporting-document permissions retain their own row. All action claims and existing assignments remain separate; this presentation does not grant permission, change role defaults or relax voucher-type access checks.

## Verification (2026-10-23)

- Production compilation and the final focused run passed 62 checks: 35 PostgreSQL voucher/workflow checks, 22 MVC/CSRF/binding checks, four finance workspace security checks and one Jasper check compiling all six affected JSPs. The six JSPs compiled again after the final confirmation markup change. PostgreSQL 18 applied all 110 migrations through V89 on a disposable loopback database. Tests cover all ordinary voucher types, exact boundaries, scope, quorum, distinct people across roles, concurrent decisions/posting, old snapshots, immutable submitted contents, changed rules, incomplete batches, creator-only posting, automatic posting, revoked maker permissions, atomic rollback and retry.
- The broader voucher-class run also exposed the existing `loanProductAccountChoicesAndValidationAcceptPostingAccountsOnly` assertion: it still expected a loan-purpose Posting account to be excluded after V88's unified Posting account change. That method was excluded from the 2026-10-23 focused run. The assertion was corrected on 2026-10-30; see the follow-up below. This is not a full-suite success claim.
- Real controller/service browser checks on loopback port 8087 used only synthetic staff and disposable data. Verified staff login/logout, saving role rules, adding/removing steps, adding a batch rule, creating a batch from the journal register, choosing accounts, saving a voucher, sending the batch, immediate reviewer queue visibility, selection-dependent Approve, the exact amount in confirmation, and an independent manager decision. The resulting batch was Approved and Not posted, with no Post action for the reviewer. Browser financial posting was not performed; automatic and creator posting were tested against PostgreSQL.
- Configuration containment passed at 360, 768, 1366 and 1920 CSS pixels. Mobile navigation opened and closed; final desktop/mobile screenshots are under ignored `target/approval-rules-*.png`. Browser checks found and corrected duplicate counts/headings and excess spacing. No approval-page JavaScript errors were observed; the shared Lucide bundle reported its existing missing `x` icon warning, and notification hydration was unavailable in the synthetic fixture. English/Kiswahili labels, both maintained UI skills, JavaScript syntax, UTF-8 JSP sources and Git whitespace checks were verified.
- The app started successfully with Java 25 and Spring Boot 4.1.0 against the disposable database. Operational institution rules/permissions, full-suite tests, exports and throughput were not changed or certified. Restart/load V89 before configuring replacement rules. The local commit for this increment is titled `Replace voucher approval rules with role-based workflows`.

This increment does not complete the broader accounting/report-builder backlog or establish measured throughput.

## Posting-account regression follow-up (2026-10-30)

The documented `loanProductAccountChoicesAndValidationAcceptPostingAccountsOnly` failure
was reproduced on disposable PostgreSQL. Its `control` fixture is a `POSTING` account
with purpose `LOAN_PRINCIPAL`, so excluding it from product-account choices contradicted
[the V88 contract](unified-posting-account-type.md). The existing repository correctly
accepts active `POSTING` and compatible legacy `CONTROL` accounts within the institution;
no implementation or applied migration needed changing.

The corrected test accepts principal, interest receivable, fee receivable and allowance
Posting accounts in both unfiltered and selected choices. It rejects groups, inactive,
missing and foreign accounts. The same loan-purpose accounts still require a loan source
and are rejected by ordinary receipt, payment and journal posting; mapping eligibility
does not grant permission to bypass the loan workflow. The separate V88 compatibility
check retains legacy account kinds, version snapshots and journal history.

Verification passed with Java 25 and disposable PostgreSQL 17.9 databases: **45 checks,
zero failures/errors/skips** — all 37 `VoucherPostgresTest` methods (including the formerly
excluded method), six `LoanProductAccountServiceTest` methods, one
`PostingAccountCompatibilityPostgresTest` and one `LoanProductAccountMigrationTest`.
Production and test compilation passed. After the final assertion-only refinement, the
changed test was recompiled with `javac --release 25 -parameters -proc:none` against the
test classpath, then all four classes ran through:

```text
mvn -Dtest=VoucherPostgresTest,PostingAccountCompatibilityPostgresTest,LoanProductAccountMigrationTest,LoanProductAccountServiceTest surefire:test
```

The three existing environment gates pointed only to disposable loopback databases;
the migration databases were recreated before the final run. Operational accounts,
balances, permissions, production implementation and V88 were not changed by this fix.
This is a focused correctness result, not a full-suite or throughput claim.

---

# Historical implementation (superseded configuration)

# Configurable voucher approvals

The user-requested 2026-10-18 increment enables approval for individual ordinary receipt, payment and journal vouchers and for batches, independently per branch and voucher type. This supersedes the earlier prohibition on core approval steps **only where configuration enables them**. Unconfigured individual vouchers retain direct posting. Specialized loan repayment receipts and the existing loan collection batch worker retain their established ledger controls; they cannot enter this ordinary-voucher workspace.

## Screens and access

- `/finance/approval`: branch-scoped status tiles and a bounded, sortable register. Validation, approval and posting are independent columns. Select one row to open its details.
- Record details: permitted actions, approval route, field warning links, evidence and the latest 100 audit events. Approval never implies a posted journal.
- Voucher editor: dense editable lines, warning-to-field focus, scoped account lookup and read-only inspection for reviewers. Save returns to its parent; validation and submission operate on the complete workspace.
- `/finance/approval/configuration`: independent individual/batch switches, non-overlapping inclusive-minimum/exclusive-maximum TZS ranges, explicit automatic approval or up to two approver groups, and a saved-rule amount test. Journal batches use their largest voucher total; receipt/payment batches use the batch total. Gaps fail closed with a missing-rule error.

New claims appear in the existing access matrix. None are automatically granted. Workspace view/create/update/validate/post, initiate/withdraw/hold/approve/reject/force/senior approval, configuration view/configure, and document view/create are independent. Voucher-type view and creation claims still apply. Every command rechecks current claims, active staff access and institution/branch scope in the service. Reviewers cannot approve their own preparation; each sequential stage requires a different person. The administrator assigns claims; deploying this code does not activate approval or grant authority.

## Status and correction behavior

Oracle's [approval actions](https://docs.oracle.com/en/cloud/saas/financials/26d/fappp/considerations-for-approval-actions.html) inform the status semantics: Required → Initiated; withdrawal cancels eligibility for reviewer actions; Hold delays Required; resubmission starts a new review round after rejection, withdrawal, hold or material correction. Force approval requires both its dedicated claim and the enabled option, plus an audit reason, and produces Manually approved. Workflow approved and Manually approved remain separate from Posted.

Validation records field issues and a hash of resolved accounts, mappings and amounts. Editing unposted entries or adding evidence invalidates validation and prior approval. Content cannot change while approval is initiated; withdraw first. Configuration changes require validation and resubmission. Configuration revisions are retained as immutable evidence; each history event also preserves its policy version, assessed amount, statuses and review stage. Current account mappings and periods are checked again before posting. Approved content is not edited after posting: use existing linked voucher reversals.

Posting locks one envelope and commits every voucher, balanced journal, envelope link and audit together. Stable request keys and row locking prevent duplicate/concurrent posting. A failed attempt rolls back its financial writes; the controller records a separate recoverable failure status. Deferred database checks require every item in a posted envelope to be linked and validated and block direct inserts of individual vouchers when approval is configured. Historical posted request retries remain idempotent after configuration changes.

Supporting PDF/PNG/JPEG evidence is branch scoped, immutable, limited to ten files of up to 5 MB each, checked by file signature, served without caching, and protected by its own claims. There are no new exports; posted vouchers retain existing PDF/print.

## Verification

On 2026-10-18 the focused run passed 55 tests: VoucherPostgresTest (20), VoucherMvcTest (12), ChartOfAccountsJspCompilationTest (1, compiling all six changed JSP pages), FinanceWorkspaceSecurityTest (4), UserClaimTest (11), and UserClaimServiceTest (7). Database coverage used a disposable PostgreSQL 18 instance migrated through V73, not operational data. JavaScript syntax and Git whitespace checks passed.

The application started successfully against that database. In-app browser checks used synthetic staff and a synthetic journal voucher: login, claim-visible navigation, single-row View, sort selection reset, status tile filtering, individual/batch creation choices, validation warnings, warning-to-amount focus, scoped account selection, correction saving and successful revalidation. The browser exposed a localized date-input formatting issue; the editor now renders ISO dates, the saved date persisted and the editor JSP compilation check passed again. Configuration rule add/remove controls worked. Register/configuration measurements at 360, 768, 1366 and 1920 pixels showed contained page widths and independent table scrolling; desktop screenshots were saved outside the repository. No operational policy was enabled and no financial posting was performed through the browser. Supporting-document preview was not exercised in this browser check.

The full suite is not green: it reported existing failures in ActiveLoanHydrationViewContractTest, AdminControllerUserAccessSecurityTest, AwsConsoleViewContractTest, DirectOtpGuarantorSearchViewContractTest, ErpTableAlignmentContractTest and JspRecordAccessorCompatibilityTest. It was then interrupted while an unrelated LoanPresentationServiceTest was rendering a PDF watermark. These unrelated sources were left unchanged; the final focused run above passed after the voucher test fixture correction.

The architectural 1,000 requests/second target remains unmeasured for this workload; queues fetch at most size+1 records (10/30/50), account lookup is bounded to 25, and financial batches are capped at 2,500 total transaction rows.

## Supplied design increment

The supplied four designs now guide the register, rule builder and the two voucher-editor contexts. Five summary cards show incomplete-record age, recent creation/update activity, recorded validation issues, approval states and posting readiness. Ready means validated, approved (or approval not required) and not posted. The mixed-type register restricts its types to the viewer's claims; search, date range, status and sorting remain server-side. Selected-row approval commands retain the independent-review and current-version checks.

Configuration is under Settings, and approvals are under Accountant Office. The IF/THEN builder exposes the supported branch/type and TZS amount conditions, copy/remove controls and up to two required-response review stages. The approver dialog selects a claim group or a named eligible staff member in the current branch. Staff lookup is bounded and resolves candidate permissions in a batch. Validate checks configuration without saving it. Arbitrary condition expressions, FYI stages and institution-wide reviewer routing are not exposed as working controls.

The voucher editor separates header/line entry from supporting-document preview, shows warning links and inline field messages, and uses a sticky desktop action footer. Save stays in the editor; Save and close returns to its workspace. Validate saves corrections and checks the complete workspace. Only a single-voucher workspace can submit from the editor; batch editors return to the parent batch. Commands preserve their submitted values through the shared form submission lock. The existing scope, claim, audit and posting engine protections remain authoritative.

The status-card links and Clear update the existing table through the shared cancellable GET adapter. They retain current search/type/date/sort, reset pagination and selection, synchronize the category selector, heading, card counts and active green strip, and leave the page shell mounted. Redirected/failed requests retain the previous rows with a retryable table error; rapid filters cancel older requests. Ordinary modified link clicks retain browser behavior.

Supporting documents render locally with pinned PDF.js 6.4.299 (including its worker, fonts and licenses), without a third-party viewer or network service. A single PDF page is rasterized on demand with bounded pixel memory; page navigation and zoom are available. Image previews, loading and failure states retain the scoped original-file link. The original no-store, claim and tenant/branch checks and restrictive document response headers are unchanged.

Final design verification on 2026-10-18 passed 59 focused tests (22 PostgreSQL workflow, 14 MVC, one six-page JSP compilation, four workspace-security and 18 claim tests). The three redesigned JSPs compiled again after final markup changes; JavaScript syntax and Git whitespace checks passed. Visible in-app browser checks used disposable synthetic records: status-card filtering without document navigation, rapid filter cancellation, preserved search, type-scoped counts, Clear, sort selection reset, configuration validation without saving, eligible-staff lookup, warning-to-field focus, account correction and successful revalidation, individual submission eligibility, batch-only return actions, local PDF preview/zoom/two-page navigation and mobile navigation. No browser financial posting or operational policy change was performed. Page-width checks covered 360, 768, 1366 and 1920 pixels. The source/implementation comparison and evidence paths are recorded in the appended approval section of design-qa.md. The previously recorded unrelated full-suite failures and unmeasured throughput target still apply.

## Standalone creation workflow removed (2026-10-18)

The approval area is a review and correction queue. Its separate Create voucher workspace page, GET creation form, POST creation endpoint, creation DTO/service operation, Add voucher links and item-removal endpoint have been removed. Editor GET/POST routes accept existing scoped items only; a forged new item ID cannot create a draft or append to a batch. Dead creation/removal labels and styling were removed.

Normal receipt/payment/journal forms still capture individual approval drafts when configuration requires approval, and retain direct posting when approval is not configured. Existing single and batch records, claim checks, validation/corrections, approval configuration, history, documents and posting safeguards remain. This removal adds no replacement batch-creation flow and performs no data/schema deletion. Existing batch approval tests use direct disposable fixtures rather than a removed production API.

Verification: the focused working-tree run passed 44 tests (23 PostgreSQL workflow, 16 MVC, one JSP compilation covering the five retained voucher/approval pages, and four workspace-security tests). Browser checks with disposable synthetic records confirmed no creation link in the approval queue, no Add voucher link on batch details, existing warning/correction access and a contained 360-pixel page width. The preview was left running locally. Earlier design edits remain outside this removal commit.


## Restored status cards (2026-10-28)

The approval register restores the supplied Oracle-style five-card layout: Incomplete age buckets, Recent creation/update activity, Validation issues, Approval stages and Posting results. All links use implemented voucher states; the grouped status selector includes corrections, held/withdrawn/rejected/resubmitted requests, approval outcomes and posting readiness. No invoice prepayment/payment workflows are introduced.

Age links use the same application-clock cutoffs as their counts, retain type/search/date/sort/size and reset pagination and selection. Card counts refresh from the scoped server response; active cards have a green footer and the selected link has `aria-current`. The shared cancellable table adapter keeps the shell and controls mounted, with ordinary modified-click navigation retained. Institution/branch/type claims and financial transitions are unchanged.

Verification passed: 25 focused Java checks (one PostgreSQL boundary/scope test, 23 MVC checks and one Jasper compilation check) and all 51 shared table JavaScript tests. Browser checks used an isolated build, disposable PostgreSQL 18 database and read-only synthetic staff: all five groups, live category/count updates, retained search/type/date filters, Clear, keyboard activation and selection reset worked. Layouts at 360/768/1366/1920 pixels had no document/card overflow; no browser console errors were recorded. Evidence is saved outside the repository under `restored-status-filters`. No operational data, policy or financial posting was changed. A shared-output compilation attempt was replaced by isolated build output after concurrent Maven activity removed class files. Throughput and the full application suite were not measured.
