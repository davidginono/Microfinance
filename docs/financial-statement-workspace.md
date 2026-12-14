# Financial statement workspace

## Staff report access

In User Access, select **View** for **Financial and management reports** and for each report the staff member may open. Daily Collections and Cash Book have their own rows. The statements workspace has separate rows for Balance Sheet, Income Statement, Cash Flow Statement, Statement of Changes in Equity, Notes to the Financial Statements, Trial Balance and General Ledger.

A saved statement uses the staff member’s current permissions each time it opens. Following a statement line into a filtered Trial Balance requires both view permissions. Opening account activity also requires General Ledger view. Printing and downloading require **Export** on **Financial and management reports** in addition to the selected report’s view permission. Existing branch oversight and institution-wide scope rules still apply.

Assign the new view permissions explicitly when rolling out these controls. Existing voucher permissions continue to govern voucher work.

## Income tax and profit

In Chart of Accounts, set **Reporting setup → Income tax expense** to **Yes** on each approved expense posting account used for income tax. The setting takes effect through the existing account version approval flow. Set it on each posting account, including any applicable deferred tax expense account. Keep income tax payable and other taxes in their own accounts.

New Income Statements show profit before tax, signed income tax expense and profit after tax for both periods. They use posted ledger movements and exclude classified earnings transfers. Until the tax accounts are set up, both profit totals are unavailable. With tax accounts set up, a period with no tax postings shows **Pending** for tax and **Unavailable** for profit after tax. Tax postings that net to zero show a recorded zero. Preview, print, PDF and Excel use the same captured values. Generate a new preview after changes to postings or the tax classification.

## Verified branch openings

Accounting Setup → Opening balances lets staff select balance-sheet accounts and enter their debit or credit amounts for a branch. The description is optional. Signed trial balances attached to earlier entries remain available in their details. Direct posting is the default. In Accounting Setup → Approval workflows → Opening balances, authorized staff can require approval by one named staff member or one eligible member of a staff group for their branch. In that mode, one staff member submits and a different staff member with the Approve permission checks and posts the opening. Each submitted request keeps its original approval requirement. Staff need the View permission for either action, and Create to submit or post directly. Corrections reverse the previous journal and post the replacement at the same opening date. A documented archived opening remains valid evidence.

Use the day before the first recorded branch activity as the opening date. The workflow checks for overlapping postings and closed dates. Opening entries for loan accounts require matching ledger evidence. Unsupported loan opening balances require a separate ledger cutover before this workflow can verify them.

Preview, print, PDF and Excel show current and comparative opening coverage independently. An opening is carried forward into balances and excluded from period movements. Saved snapshots retain the coverage available at generation and remain drafts.


## Recorded cash and pending classification (2026-11-19)

Version 5 reports net movement from the captured opening and closing cash balances. Compound journals within a single approved activity contribute their net cash to that activity. Mixed entries that need review contribute their recorded net cash under Awaiting classification. Any difference between the classified journal rows and recorded movement appears separately for reconciliation. Activity subtotals are identified as classified when further review is needed. Earlier saved runs retain their captured figures and artifacts.

## Indirect operating cash flow (2026-11-15)

New version 4 captures start operating activities with the Income Statement's current/comparative surplus, after excluding classified earnings-closing transfers. They reconcile that accrual result to the existing frozen cash-journal evidence. The statement's fonts, columns, notes, comparison, totals, preview/print behavior and PDF/Excel rendering remain shared and unchanged. Version 1–3 captures retain their recorded direct-method rows and method label; generate a new preview to use the indirect method. No historical payload, journal, COA classification or retained artifact is rewritten.

For each income/expense account, the reconciliation adjustment is its signed period movement (debits less credits) plus its classified operating cash counterpart amount. This reverses noncash recognition and income/expenses whose cash belongs to investing/financing, while cancelling the reversal for amounts already settled directly in operating cash. Thus paid operating expenses are not added back, accrued interest is not treated as cash, and posted provision/depreciation expenses appear as adjustments. Grouping uses captured account-family identity and account type, with exact account IDs retained for supporting ledger access.

Operating cash legs against balance-sheet accounts enter once as **Operating balance cash movements**: client principal advanced/collected, receivable collections and payable settlements, where actually posted and mapped. These are cash-supported movements, not unadjusted closing-minus-opening balances. Noncash write-offs, allowance movements, internal top-ups, owner transfers and asset acquisitions on credit are therefore never invented as cash receipts or payments. This explicit reconciliation may show an accrued expense adjustment and its payable settlement separately rather than a single net working-capital line. No deposits, statutory percentages, tax rules or provision amounts are assumed for this non-deposit-taking business.

Investing, financing and unclassified cash retain their existing approved COA classification. Cash-equivalent transfers remain excluded; ambiguous mixed journals retain review checks and unavailable cash totals, including section subtotals, rather than guessed allocations. Opening plus net movement must still reconcile to closing cash in both periods. No additional SQL queries, schema changes, external calls, threads or accounting entries are introduced. Existing transaction bounds, institution/branch authorization and frozen-snapshot integrity checks remain in force. This is a reporting-method change, not an approval of the institution's accounting policy or source completeness.

## COA-driven reporting (2026-11-05)

New previews read the institution's customized chart directly. The Assets and Liabilities roots have four standard headings for Current assets (110000), Non-current assets (120000), Current liabilities (210000), and Non-current liabilities (220000). V147 binds the section roles to compatible existing groups. The chart setup provisions missing defaults under its existing permissions and rejects conflicting codes. Section classification uses the resulting scoped group IDs.

The second subgroup (account family) supplies each balance-sheet and profit-and-loss line's code and name. Its posting descendants contribute exactly once. Details uses their captured IDs for trial balance and ledger navigation. Profit and loss uses period movements, with totals for income, expenses and profit or loss. Zero subgroup lines disappear only when both current and comparative values are zero. Legacy accounts outside this hierarchy appear as unclassified and retain their recorded balances and drill-down access.

COA creation and version editing share a Reporting setup section for cash-flow category, equity component, note number and note text. Blank values inherit from the parent. An explicit Unclassified cash category or zero note stops that inheritance. Posting-account exceptions use the existing version approvals and audit trail. Reports read the effective approved settings, with legacy cash-flow and note values as a read-only fallback. Direct cash flow classifies the noncash counterpart accounts and flags ambiguous journals.

The separate statement mapping pages, their mutation/read routes, and full-package PDF/Excel/print generation are removed. Individual statements, notes, trial balances and ledgers retain their authorized outputs. Snapshot version 2 captures the resulting membership, labels and effective settings. Version 1 snapshots and retained artifacts remain readable and are never recalculated from today's COA.

Daily Collections includes posted receipt vouchers and loan collections. Loan receipts show principal, interest and charges separately, including payments that settle charges alone. Corrections retain their debit amounts. Daily Collections and Cashbook use inclusive Start and End cash/bank account bounds. Both selectors search posting accounts under Cash and Bank (111000), a fixed family under Current assets. The subgroup determines membership even for accounts with the older Other purpose. A single bound selects a range within that family. With both bounds blank, the reports include historical cash activity across the institution's chart within the selected branch. Client selectors use exact IDs and display the client number and name within the selected branch. Preview, pagination, PDF and print carry the same filters and authorization.

Focused verification covered V147 upgrades on disposable PostgreSQL 17 databases, account approval and report inheritance, exact drill-down membership, account and client filters, prior-version snapshots and individual exports. The affected MVC and JSP checks and 32 JavaScript checks passed. The signed-in browser connection timed out.

User instruction: 15 October 2026, after the accounting reset. The six supplied screenshots are typography/layout references, not opening balances, institution policies, fund allocation percentages or regulatory specifications.

## Workflow

`Accountant Office → Financial statements → period and scope → Generate preview → statement tabs → Save snapshot → PDF / Excel / Print`.

The workspace at `/reports/financial/statements` provides financial position, profit or loss, direct cash flow, changes in equity, notes and a supporting trial balance. Report-wide controls default to the current calendar year through today; custom dates are supported. Comparative dates are the same dates one year earlier. A calendar-year preset does not create, close or reopen accounting periods.

Reporting setup is part of COA creation and version editing, independently of transaction posting templates. The approved hierarchy supplies statement lines and sections; cash-flow activity, equity components and notes inherit through approved group/account versions. The existing draft revisions and independent approval configuration protect concurrent changes. Reporting setup never posts money.

Details on a financial-position line (for example Investments) resolves that frozen line's exact account IDs to a filtered trial balance. Its account Details opens the captured account activity. A filtered trial is not expected to balance by itself. No client-supplied account set controls scope. Institution-wide permission permits aggregation and aggregate trial details; it does not permit cross-branch transaction registries.

The report paper uses Arial/Helvetica for ordinary statements, Times for trial/ledger pages and Courier for the equity matrix, with the reference's red equity title. It retains grouped headings, numbered notes, comparison columns, accounting parentheses, tabular amounts and underlined totals. Preview-only font/density/comparison preferences contain no record data. Settings wrap as complete label/control pairs. PDF/Excel always use the reference layout. The enclosing JSP workspace retains the shared ERP shell and resource tables. Global destinations remain in the sidebar.

Statement tabs fetch the authorized server-rendered preview and replace only the statement workspace. They preserve the shell, update the URL, support Back/Forward and keep selected-report export/print context synchronized. Pending requests are cancelled when another tab is selected; failures retain the visible report with a localized retry message. No financial report data is cached in browser storage. Ordinary links remain available without JavaScript and for opening another tab.

The shared shell owns one stable breadcrumb and page header outside the replaced workspace. Tab responses refresh its report actions without inserting another heading. The preview shows the draft status and keeps calculation checks in the captured statement. Cash Flow shows pending classification and reconciliation amounts in the report itself. Trial-balance and financial-position titles include the selected reporting date in every output language and format.

## Source and calculation boundaries

Every generation runs inside one bounded PostgreSQL repeatable-read transaction. It freezes account/mapping/identity/balance data and exact journal membership for current/comparison activity. Opening balances are aggregated over the same visible posted-ledger snapshot; old journal histories are not loaded into application memory. Subsequent backdated postings, mapping changes and account-name changes cannot alter the saved figures or drill-down membership. Request keys bind retries to actor, scope and dates.

Only posted GL journal lines count. Receipt envelopes do not create another reporting amount. Original entries and linked corrections remain in the books. Profit is calculated from income/expense movements; residual untransferred income/expense balances enter financial position and equity exactly once. Generating reports makes no closing entry or monetary mutation.

Open **Financial Reports → General ledger** after Cashbook, choose a ledger account and date range, and generate the branch report. This opens the same frozen account activity available from a statement's trial balance. An inactive account remains available for historical reporting.

The ledger's Account number column replaces the internal source reference in preview, PDF, print and Excel. Loan disbursements, repayments, reversals, charge assessments and approved adjustments use the readable Loan ID, including in cash/bank accounts. A journal involving several loans lists its distinct Loan IDs together; it remains one ledger row so amounts and running balances are not duplicated. Source identifiers are resolved through institution/branch-matched immutable posting links after the bounded activity page is selected. Ordinary receipt, payment and journal entry now offer an optional, bounded branch-scoped client selector. Posting snapshots the selected Client Number, including through configured approval and linked reversal flows; subsequent client changes do not rewrite it. Historical or deliberately unlinked rows show the selected general ledger account code from the frozen statement snapshot. Linked Loan IDs and Client Numbers still take priority; party names, staff numbers, journal UUIDs and document references are not inferred to be client account numbers.

The next column, **Voucher / receipt number**, shows the posted voucher number, linked loan receipt number or issued repayment receipt reference. It stays blank for journals without a linked numbered document. Ledger exports use the V5 layout key and preserve earlier retained files.

Direct cash flow offsets cash/bank/mobile-money movements against their noncash counterparts and classifies those counterparts using effective COA reporting settings. Transfers entirely within these money accounts are excluded. Mixed journals that cannot be allocated without assumptions produce explicit exception checks and a cash reconciliation difference; the engine does not invent allocations. This is a direct-method implementation using the supplied operating/investing/financing layout.

Checks cover current/comparative trial balance, financial position, cash and equity agreement, missing statement/cash classifications and ambiguous cash movements. Reports label each opening according to the available independent review evidence. Report snapshots remain drafts and preserve the recorded ledger and opening coverage used for generation.

## Documents and retention

Excel remains enabled for individual statements and trial/ledger details. Other voucher/operational exporters and historical non-PDF download restrictions are unchanged. There is no CSV or full-package output.

Preview, PDF, print and XLSX consume the same typed frozen data. Details controls and source links are omitted from all outputs. Print uses a standalone internal document view with explicit A4 portrait/landscape page rules, repeated table headings and wrapping cells. Print requires current export permission and uses the full bounded ledger-export query, never just the visible activity page. Excel uses real numeric money cells, accounting number formats, repeated headings, frozen panes and A4 fit-to-width print areas. Amounts exceeding Excel's 15-digit numeric precision are retained as text instead of silently losing digits. User text is written as text, never executable formulas.

Individual-statement PDF/Excel artifacts are retained with checksums and language. Scope/claims and checksums are rechecked on downloads. Filtered trial and ledger documents are reproducible from the immutable snapshot and journal membership. Database triggers prohibit changing/deleting captured figures, changing journal membership or replacing retained artifacts. Archived financial history, including earlier package artifacts, is untouched.

The simplified output layout contains only one short draft notice after the figures. Technical checks and snapshot reference IDs remain in retained report evidence rather than visible PDF, print or Excel content. Current downloads use a separate V2 artifact key so previously generated files remain immutable while saved reports can produce the updated layout. No schema or financial calculation changes are required.

## Operational limits

Generation accepts at most a 366-day span, 2,000 posting/control accounts, 100,000 captured period/comparison journals and 20,000 cash-counterpart groups. Account activity is paged at 30 rows; ledger exports cap at 5,000 rows. Oversized selections fail visibly instead of producing partial output. Output work uses the existing export admission limiter; no new executor or external integration is introduced. This is not a measured throughput claim.

## Historical verification before COA-driven reporting

Focused calculation, document, PostgreSQL, browser and visual evidence is recorded in the implementation's final verification notes and `design-qa.md`. Existing unrelated working-tree changes must remain outside this request's commit.

The final focused set contains 24 checks: calculation, individual and combined PDF/XLSX packages, PDF text boundaries, print authorization/full-ledger selection, PostgreSQL snapshot/drill-down/scoping/retry protections, reset-route compatibility and ledger access. Standard Maven compilation passes. Browser checks used a separate local application and synthetic database, covering normal password/OTP sign-in, generation, all six tabs, saving, mapping edits, exact-account drill-downs, downloads, view preferences, selection clearing and responsive widths of 360/768/1366/1920px. Follow-up browser checks verified unchanged document-loader identity during tab changes and Back/Forward, rapid-tab cancellation, intact settings labels at desktop/mobile widths, a landscape ledger print page and a six-page package with the correct per-statement orientations.

The full-suite run was not green: 1,028 tests, 11 failures, one error and 87 skipped. Subsequently corrected the new export GET-form contract classification: download forms are not search filters. Repeating the two affected generic table-contract classes after their narrow financial-stationery exemption reports eight remaining failures on existing views/assets. Other full-run failures concern existing dashboard/guarantor views and a loan-product controller fixture. Logs and synthetic visual artifacts are retained under ignored `target/statement-workspace/`; no production balances or load-test result are implied.

Calendar dates display as DD/MM/YYYY in configuration/filter controls, history, previews, PDF/print and Excel. Query parameters, stored snapshots and date sorting retain ISO calendar dates. The shared date control validates typed dates and native min/max bounds while keeping the calendar available; timestamp displays retain their application timezone. Previously retained artifacts remain intact under their earlier layout keys.

The Outstanding clients’ loans line follows the same frozen-account drill-down when product principal and related contra/provision accounts belong to its actual COA family. Details lists that family's captured posting accounts, including zero-balance siblings; account Details shows captured transactions with individual Loan IDs and unchanged debit/credit/running totals. Product descriptions are the configured GL account names. Several products posted to a shared GL account remain one account row; reporting does not fabricate product accounts or move posted balances. Institution-wide aggregates continue to prohibit cross-branch transaction drill-down.

## Equity and Notes configuration (2026-11-12)

New version 3 captures use separate current/comparative equity matrices, exact per-component reconciliation and explicit posted-journal movement classifications. Statement setup provides ordered COA-linked equity components and numbered financial/text Notes, including an optional ledger-derived untransferred-profit figure. The configuration and classifications are append-only reporting metadata with an explicitly assigned FINANCIAL_REPORTS_CONFIGURE claim; they never post money or rewrite prior captures. Approved COA component settings remain a fallback. See [rules, scope and verification](equity-statement-configuration.md).
