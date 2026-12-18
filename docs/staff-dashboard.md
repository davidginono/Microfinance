# Staff dashboard

The nine staff groups use `/staff/dashboard`. The platform administrator stays on the platform dashboard. Staff do not select a role. Personal tasks combine current eligible groups and name the group when multiple loan queues are available.

## Scope and controls

The branch selector is the only dashboard action in the header. The page has a fixed layout with financial status, pending work and creation shortcuts. The staff page does not load the chart or customizable board bundles. The selector button contains the localized Branch label and current selection. The shell's branch indicator always identifies the signed-in branch. The selector changes this dashboard only. A different branch or All branches is read-only and contains no creation or approval links. Return to the assigned branch to act.

The selector requires `OTHER_BRANCHES_VIEW`. Only active, open stations of the institution qualify. The dashboard and both data requests recheck live staff membership, institution, branch and claims through StaffOfficeService. A branch number in the URL never changes the session. Changing scope updates browser history and immediately clears the prior data, including all action links. Back and Forward request fresh results.

| Information | Access |
| --- | --- |
| Selected branch balances | Loan recording view or financial reports view together with loan reports view |
| All branches balances | Other branches view, financial reports view, loan reports view and institution financial reports |
| Portfolio clients | Assigned clients unless other officers’ portfolios are permitted |
| Pending work | Each queue’s view permissions and applicable scope |
| For me | Current stage, operation, group, assignment and independent reviewer checks where applicable |
| Create | The destination's create permission and any required view permission |

The dashboard groups queues by work type. It counts waiting tasks, not unique clients or voucher lines. A voucher or batch is counted once in its current state. Loan reviews follow the frozen plan and use the reviewer's office link. Other links open the corresponding register with its available status filter. The destination always checks current access and eligibility again. A count never authorizes a decision.

## Reading the figures

The balances use funded active loans, including loans in arrears and default. Month-to-date activity includes loans paid off during the period. A missing ledger is reported as incomplete coverage. The UI withholds financial totals for that scope instead of filling gaps with zero.

- Principal outstanding uses unpaid ledger principal. Interest due uses the contract's collectible amount.
- Unpaid accrued interest is a current contract balance. It is distinct from cash received, recognised accounting income and the unearned part of future instalments.
- The charge balance includes penalties. The dashboard separates them from other fees and includes each once in total outstanding.
- Arrears include overdue instalment principal and interest. Adding arrears to total outstanding would count them twice.
- Calendar-month principal disbursed uses original funding and posted disbursement reversals. Principal and interest collected use posted payments, payoffs, returns and linked corrections on their effective dates. Internal top-up settlements do not create cash collections.
- A single database statement returns the current balances and activity from the first day of this month through today. Monetary values cross the JSON boundary as decimal strings.

The two live regions refresh independently five seconds after a completed request while visible. Portfolio and work data are never persisted in the browser. Enrollment, posting, workflow transitions and claim defaults are unchanged.

### First sign-in after a restart

The packaged application initializes the MVC dispatcher and the precompiled login and dashboard servlets on startup. Jasper parses their expression syntax without evaluating it. The app also prepares view metadata, English and Kiswahili resources, and JSON writers. Startup does not sign in, render a staff page or run a dashboard query.

Staff sign-in hints the browser to fetch public shell files and the dashboard's CSS and JavaScript. The browser may ignore these hints. Content hashes change when a file changes. Authenticated dashboard HTML, balances, work and shortcut responses use `no-store`. The assignment check runs against PostgreSQL on each protected request. The header reads the assigned active branch without loading the whole branch directory. Staff with oversight still receive their authorized selector options.

The sign-in button spins during authentication. The workspace spinner covers dashboard initialization. Each active request then owns its indicator. A background read keeps same-branch values visible and places a spinner beside each affected heading. A branch change clears previous values and links immediately. Completion, cancellation, a permission denial or a failed read removes the corresponding indicator.

### Optional startup tuning

For a small server where first sign-in latency takes priority, combine `docker-compose.prod.yml` and `docker-compose.fast-start.yml`. The override sets `JDK_JAVA_OPTIONS=-XX:TieredStopAtLevel=1` without replacing the image's heap and garbage collector options. It limits Java to first-tier compilation for the whole process. This can reduce sustained throughput. Compare representative workloads before enabling it. Omit the override for normal tiered compilation.

To validate a release, package into a fresh build directory and extract the WAR as described in [workspace navigation](workspace-navigation-loading.md#standalone-deployment). Confirm the extracted dashboard servlet matches the new JspC output. Restart the application before each sample and use a new browser context. Sign in through the staff form with a test operator who has branch oversight and portfolio access. Record the login spinner from form submission, the dashboard response from the final navigation request, the first frame with an enabled branch selector and initialized workspace, and the first frame containing both balances and work. Check authorized values and links after a branch switch and browser Back. Keep authentication and dashboard timings separate.

## Baseline on 17 December 2026

The extracted WAR ran on Windows with Java 25, PostgreSQL 17.9 and headless Chromium on loopback. The isolated browser fixture used two open branches, one funded overdue loan and a support request. All nine staff groups signed in. One operator could switch scope and create records. Eight restricted accounts had no selector or creation links. A direct unauthorized all-branches request returned HTTP 403 with the missing permission in Kiswahili. The branch list was also tested separately in PostgreSQL with 502 open branches and one inactive branch.

The desktop and narrow layouts were checked at 360, 768, 1366 and 1920 pixels, including keyboard activation and English and Kiswahili labels. Browser tests simulated HTTP 503 responses and a change in permission flags. The last available figures remained labeled during the outage and the warning cleared on recovery. The final selector style and revocation changes were checked against the running application using local CSS and JavaScript.

| Interaction | Samples | Controls visible | Both sections populated |
| --- | --- | --- | --- |
| First sequence of dropdown clicks, All branches then B2 then B1 | 3 | 1053–1481 ms | 1089–1795 ms |
| Repeated B2 and B1 changes through the underlying select | 4 | 479–693 ms | 637–780 ms |

These elapsed times include browser automation. One measured change showed the busy state at the next frame in 33 ms. Controls missed the 500 ms first-visit and 300 ms repeat targets. Only the repeat sequence met the one-second data target. Other builds were running on the host. No throughput or production latency was measured. The two dashboard endpoints returned success during these timings. The synthetic user had no profile picture and its image request returned 404.

## Simplified staff page checks

On 17 December 2026 the final extracted WAR ran on Windows, Java 25 and PostgreSQL 17.9 over loopback with the same isolated two-branch fixture. Headless Chromium used fresh browser contexts for sign-ins and normal browser caching of public assets within a session. Neither dashboard endpoint uses a browser data cache. Other processes and memory pressure varied during the tests. These small-fixture timings do not predict production load.

Only the staff dashboard opts out of the register, split view, date, amount and form validation bundles. Its network trace showed no requests for these assets or chart and board code. A branch change starts only the authorized reads, independently and in parallel. The work response supplies current shortcut destinations. The portfolio query calculates current figures and one month of activity, without historical charts or ageing bands. A separate PostgreSQL EXPLAIN ANALYZE on the fixture returned one aggregate row with a single scoped loan selection. A cold plan took 101 ms to plan and 127 ms to execute.

For direct entries the clock starts at the dashboard document request after authentication. For in-page actions it starts at the click. The browser checks the first frame with feedback, an enabled control in a revealed page, and visible results in both regions. Numbers are medians with the full range in parentheses, in milliseconds.

| Interaction | Samples | Feedback | Controls | Data |
| --- | ---: | --- | --- | --- |
| First sign-in after process start | 1 | 1958 | 2202 | 2372 |
| New browser on running server, 1366 px | 3 | 244 (212–279) | 342 (303–381) | 377 (344–414) |
| Return from loan review, 1366 px | 3 | 18 (14–20) | 162 (152–184) | 218 (211–238) |
| Return from loan review, 360 px | 3 | 13 (5–17) | 162 (130–198) | 199 (171–228) |
| Branch menu, All branches → B2 → B1 repeated three times | 9 | 13 (12–32) | 13 (12–32) | 81 (62–123) |

Branch changes and workspace returns met all three targets. Direct entries missed the 100 ms feedback target. The cold entry also missed 500 ms for controls and one second for data. The first byte alone took 1482 ms after server startup. The two data requests started within 1 ms of each other and finished in 192 and 202 ms. Protected screens and balances are never prefetched.

The dashboard requests succeeded in all timed runs. All nine staff groups signed in. A restricted user received a Kiswahili HTTP 403 for all branches. Branch changes, Back and Forward returned the expected balances. A 4.5-second delayed portfolio read displayed the shared wait notice after three seconds with no old figures. Returning to the home branch restored five shortcuts and the correct balance. The enabled selector and task filters measured 44 px high with 16 px text. Client and loan registers, receipt and journal vouchers and the loan portfolio report loaded their control scripts when visited. The test operator lacked the account and transaction destinations, so those were outside this browser run. The synthetic user's missing profile image still returned 404.

## Cold sign-in checks on 18 December 2026

Each row represents one JVM restart and one fresh headless Chromium browser on Windows with Java 25, a 768 MB heap, Serial GC and PostgreSQL 17.9 on loopback. The isolated two-branch fixture contained one overdue loan and one support request. The database remained running. The extracted WAR came from an empty Maven build directory. The packaged login and dashboard servlet hashes matched the JspC output. Tests used the container's static file cache period, without Docker CPU limits.

All times are milliseconds. The login spinner and last column start at form submission. The other columns start at the authenticated dashboard request. Controls required a visible, enabled branch button and an initialized workspace. Data required both the principal and the work list.

| Compilation | Width | Login spinner | First byte | Dashboard feedback | Controls | Data | Submit to data |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Normal | 1366 | 6 | 562 | 771 | 975 | 1157 | 1850 |
| Optional first tier | 1366 | 11 | 355 | 449 | 586 | 691 | 1239 |
| Optional first tier | 1366 | 9 | 881 | 1132 | 1357 | 1898 | 3730 |
| Optional first tier | 360 | 11 | 341 | 431 | 557 | 726 | 1227 |

All four final runs missed 500 ms for controls. An earlier first-tier experiment reached 455 ms but did not reproduce consistently. Two of the four final runs met one second for data. The sign-in spinner met the 100 ms feedback target throughout. The dashboard's own initial feedback missed it. The small sample and variable host load do not establish production latency or throughput.

Each run returned HTTP 200 with `no-store` for the authorized dashboard, portfolio and work requests. The home principal was TZS 1,000. The second branch returned zero and had no creation shortcuts. Back restored TZS 1,000 and five shortcuts. The synthetic profile picture returned 404. The final package passed 77 focused Java checks including PostgreSQL integration, and 114 JavaScript checks passed. Delayed browser reads also confirmed independent spinners for work, portfolio and visible shortcuts during refresh.
