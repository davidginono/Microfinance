# Workspace transition loading

Implemented 20 October 2026 in the shared JSP navigation runtime and shell CSS.

## Performance checks

Time from the user's click or keyboard activation, including synchronous handlers. For a shared change, use a clean packaged build on an isolated database with authorized, representative fixtures. Open a fresh browser, sign in and visit Account versions, Transactions, Clients, Loan records, receipt and journal registers, Chart of accounts and reports. Repeat the same route sequence at least three times without reloading the document. Check dashboard entry, direct links, Back and Forward separately. Include desktop and narrow screens.

| What to measure | Target | Evidence |
| --- | --- | --- |
| Visible response | Under 100 ms | Observe the loading status and the next rendered frame. Inspect a recording or trace for blank frames and shell movement. |
| First usable workspace | Under 500 ms | Time through `workspace:navigated` and verify a styled, functional control. Check direct opens through the initial reveal. |
| Return visit | Under 300 ms | Use the same readiness checks after leaving and returning. Verify the original shell is connected. |
| Standard register | Under 1 second | Wait for authorized rows or a confirmed empty result, with pending state cleared. Exclude placeholders and errors from successes. |
| Reports | Immediate feedback | Keep filters usable. Check the affected section during generation and on completion, failure and cancellation. |

Record browser, viewport, cache policy, network, server load, fixture size, sample count, median, slow cases and failures. Compare like workloads. Inspect request start, first byte, server rendering, SQL timings, asset transfers, event handlers and layout. Keep broader load or throughput claims separate. Run permission, session, CSRF, draft preservation and non-replay tests alongside timing checks.

Maven runs Jasper during `prepare-package` and packages the generated servlets and mappings. Check that every JSP has a matching servlet class in the WAR. The container runs the extracted WAR contents. Local `spring-boot:run` retains runtime JSP compilation for editing. Reuse only versioned shared script initializers. Each workspace owns its handlers, timers, observers and requests. Never reuse private HTML or data between visits.

### Local measurements on 15 December 2026

Chrome at 1366 × 840 opened nine destinations by clicking the sidebar in a fresh authenticated browser. Each version used a separate Java 25 process, an extracted WAR, a seven-day static resource cache and the same isolated PostgreSQL 17 database on Windows over loopback. The comparison starts at commit `0e77af3f`. The local fixture had two identities and ten account records across the database. Several branch registers were empty. Host load varied, so these measurements describe this sample only.

| Desktop measurement | Before | After |
| --- | ---: | ---: |
| Median first visit across 9 destinations | 1,354 ms | 346 ms |
| Median repeat visit across 27 switches | 252 ms | 184 ms |
| 95th percentile repeat visit | 416 ms | 263 ms |
| Slowest first visit | 1,956 ms | 588 ms |
| Slowest repeat visit | 525 ms | 312 ms |
| Slowest frame callback after pending status appeared | 16 ms | 24 ms |
| Denied automatic notification requests | 37 | 1 |

The first Account versions visit took 588 ms, including 331 ms to the first byte. Its repeats took 153, 119 and 160 ms. The 312 ms repeat was Receipt vouchers. All 36 switches retained the sidebar. No register exceeded one second through the initial rows or confirmed empty state. The two report destinations were Loan portfolio and Expected repayments. These checks cover navigation and section feedback, not large report generation. The frame callback approximates presentation and does not measure physical display latency.

At 360 × 800 with the server warmed up, a fresh browser completed nine clicks and nine keyboard returns. Median times were 176 and 153 ms respectively. All 18 retained the shell without horizontal document overflow. On the cold desktop run the separate login page took 1,561 ms and sign-in through dashboard load took 2,775 ms. Do not extrapolate these results to production hardware, real mobile networks or high-volume tenants.

### Standalone deployment

Use the extracted WAR layout for latency checks outside Docker too. The separate `java -jar` run completed all 18 switches, but first visits to Transactions and Loan portfolio took 6.2 and 5.7 seconds. The first login page took 15.2 seconds. Host contention varied during these runs. Tomcat archive reads appeared in the slow login trace.

For a new release, extract the packaged WAR into a fresh directory. Keep the same environment and database settings used by the deployment. Resolve relative storage and configuration paths against the new working directory. Never mix classes from two releases. The following PowerShell example runs from the project root on Windows with a JDK installed after packaging.

```powershell
$release = New-Item -ItemType Directory -Path (Join-Path 'target' ("release-" + [guid]::NewGuid()))
$war = (Resolve-Path 'target/ROOT.war').Path
Push-Location $release.FullName
try {
    jar.exe xf $war WEB-INF
    if ($LASTEXITCODE -ne 0) { throw 'WAR extraction failed' }
    java.exe -cp "WEB-INF/classes;WEB-INF/lib/*;WEB-INF/lib-provided/*" com.sacco.mvp.MicrofinanceApplication
} finally {
    Pop-Location
}
```

## Settings saves — 3 November 2026

- User access editors and POST forms under `/admin/settings-controls`, `/admin/platform-settings`, `/app/settings` and `/staff/settings` use the existing recoverable workspace submission path. Native opt-outs, external destinations and existing submission owners remain respected. Other financial commands retain their own submission owners.
- Saving replaces the main workspace without browser navigation. Unchanged header/sidebar descendants and layout containers stay connected; authorized shell labels and attributes are reconciled in place. Page-owned dialogs and templates are refreshed so their bindings and server context cannot become stale.
- Successful saves reveal the workspace notifier immediately, without smooth scrolling or a competing restore of the old scroll position. Failed requests retain the live form, values and uploads, restore controls and never replay a POST automatically. CSRF, repeated fields and the clicked submitter remain in the original server request.
- Loan-product settings no longer schedule a delayed scroll to a created product. Wizard restoration respects pending feedback, and field/step positioning is immediate.
- Verification: 53 focused JavaScript cases passed, five affected JSP views compiled with Jasper, and WAR packaging succeeded. The broader suite passed 346/348 cases; two remote-select cases also fail in isolation and load only unchanged select/search/loan-choice scripts. An isolated browser fixture using the actual shared assets completed ten saves with one document load, retained a navigation input and displayed the notifier below the fixed header at 360, 768, 1366 and 1920 pixels. These checks do not modify production settings or establish throughput capacity.

## Workspace transitions

- First visits, repeat visits and Back/Forward transitions show one 40px near-black spinner at the top left of the blank canvas while the authorized page and its components are prepared. The November 25, 2026 update removes cached layout previews and their skeletons. Header and sidebar roots stay connected.
- Real dashboard cards, forms, tables and report controls appear as soon as their styles and controls are ready. Pending data keeps its own spinner. Dashboard counts and charts settle independently. Voucher numbers and loan quotes load beside their labels, and receipt rows load under the live table headings. Remote choices keep their dropdown feedback.
- A stable root scrollbar gutter avoids width changes when moving between short forms and tall dashboards. Existing editable nodes, attachments and values survive cancelled or failed workspace navigation. Keep recovery local and retry explicit for financial commands.
- Shared localized accessible status names and reduced-motion behavior remain. Financial submissions and downloads retain their separate button-contained spinners and existing safeguards.

## Row-details panes — 29 October 2026

Every opted-in row-details pane starts closed, regardless of viewport width or saved position/size. Fresh workspace navigation and browser-history restoration keep the full table visible. Only Show details opens the pane; selecting a row, refreshing its facts, and resizing the window do not open it. Manual close, bottom/side placement, pointer/keyboard resizing and authorized row previews remain available. This supersedes the earlier desktop/tablet auto-open behavior.

## First paint and component preparation (21 October 2026)

- All 133 JSP views using the shared header/sidebar were cross-checked through their include graph, including account/profile pages, lending roles, administration, finance, repayments and reporting. The shared preparation guard applies to first loads and in-place transitions. It suppresses unfinished controls and sections behind a top-left spinner.
- Shared table, select, details and shell initialization uses DOM readiness through `WorkspaceNavigation.onReady`, rather than waiting for unrelated images or asynchronous resources to finish loading. Dashboard/chart data requests retain their independent loaders.
- Destination styles, including links and inline styles owned by body fragments, are prepared before content replacement. Unchanged styles remain attached and retain their cascade order. Failed stylesheet loads retain the original document and edited fields; unfinished replacement content stays hidden after an initialization failure and offers an explicit retry.
- Removed superseded sidebar link/submenu rules instead of layering another active-state override over the old dark/orange theme. Institution branding uses the correctly cased scoped model attribute. V84 renames only the original `TAHA-SACCOS` institution from its original name to Degra Microfinance; compatibility IDs and stored document snapshots remain intact.

## Legacy UI cleanup (21 October 2026)

- Audited all 29 remaining handwritten stylesheets against JSPs, JavaScript, Java-generated markup and dynamic class/asset references. Removed unreachable component rules and declarations superseded by later rules in the same conditions, including AWS-qualified shell replacements. Retained browser fallbacks, active compatibility names and dynamically loaded vendor/dashboard icons.
- Removed the hidden duplicate shell title rail, its JavaScript and scroll/resize updates; removed collapsed icon-rail flyouts/tooltips and their event handlers. The current 28px reveal rail, inline navigation groups, mobile drawer, breadcrumbs and request-owned loaders remain the shared implementation.
- Deleted the unused accounting-business stylesheet, old authentication illustration and two unused raster supplier logos. Current supplier branding uses the transparent orange SVG. Removed obsolete sidebar gradient/shimmer decoration and unused theme variables.
- Removed about 66 KB of CSS and over 2,600 lines overall. All 207 JavaScript checks and 17 UI contract checks pass; all 133 shared-shell JSP views compile successfully. Browser checks at 360, 768, 1366 and 1920px show no horizontal page overflow. Nested navigation, the mobile drawer, profile and notification dropdowns work; statement tab changes retain the same document, main workspace, toolbar and tab bar, with zero legacy component nodes or console warnings/errors observed. No financial workflow or authorization code changed.

## Verification

### 21 October 2026 branding and component preparation

- All 133 shared-shell JSP views compiled successfully with Jasper. `mvn -DskipTests compile` and all 17 shared UI contract checks succeeded. All 206 JavaScript checks passed, including held stylesheet/script requests, hidden unfinished components across 13 workspace families, and failed-load recovery.
- Statement preview tabs now keep the workspace, tab bar, view settings and save form connected. Only the report section shows a request-bound spinner and is replaced on success; export/print/save context follows the selected report. Tests cover rapid switches, stale responses, retry, per-report view preferences and Back/Forward navigation. The title is Reports Preview and Save Draft sits at the bottom right.
- The supplier SVG has a transparent background and no dark dot. Live authenticated accountant dashboard/loan-record checks confirmed ready components, blue text-only active navigation, the SVG and Degra Microfinance branding without console errors. The browser connection later stopped attaching to verification tabs, so the final report-preview and mobile visual rechecks remain pending; the browser viewport override was reset successfully before that interruption.

### Earlier transition verification

- The subsequent spinner correction passed all 35 focused navigation, shared loading and sidebar checks, plus JavaScript syntax and Git whitespace checks. First visits, query/viewport mismatches and resize fallback now use the shared large circular spinner; the progress-line styles and animation were removed. A fresh real-workspace browser check redirected to login because the authenticated session had expired, so visual verification of this correction remains pending. No server workflow or financial mutation logic changed.

- All 190 JavaScript checks passed. The 24 navigation checks were rerun after the final geometry change; they cover exact section placement, content-free previews, bounded memory, query/viewport matching, resize recovery, cancellation/retry, stale requests, unsaved edits, history and report POST protection.
- `mvn test` succeeded: 1,297 tests, zero failures/errors, 227 environment-dependent skips. Separate account-mapping verification used disposable PostgreSQL databases as recorded in `loan-product-account-links.md`; the full run did not activate those database-dependent suites.
- Chrome component previews using the actual shared assets matched ready/pending section rectangles at 360, 768, 1366 and 1920 pixels without horizontal overflow. Sidebar-width changes restored the original fields and fallback loading state without replaying navigation. No browser warning/error logs were reported. The preview fixture used synthetic content and held test responses explicitly; no delay or helper is included in production.
- Browser checks cover shared components, not authenticated production login/logout or every JSP route. No operational records were changed, and no throughput claim is made. Refresh/restart the application to serve updated static assets; the separate account-mapping change requires normal Flyway startup through V83.
