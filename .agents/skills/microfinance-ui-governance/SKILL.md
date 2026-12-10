---
name: microfinance-ui-governance
description: Design, edit, or review Microfinance JSP navigation, resource tables and selection, creation and details, accounting onboarding, lending reviews, and financial-action states.
---

# Microfinance UI Governance

For every authenticated JSP change, apply the [Image 1 baseline](../microfinance-ui-style/SKILL.md#image-1-baseline). Identify the authorized route, role, record state and page type before choosing a layout. Check included fragments, alternate error views and JavaScript replacements as well as the initial JSP. Reuse the active view when two entry points present the same resource.

## Core accounting architecture reference

Use Cloudscape [create](https://cloudscape.design/patterns/resource-management/create/), [table view](https://cloudscape.design/patterns/resource-management/view/table-view/), and [details](https://cloudscape.design/patterns/resource-management/details/) as permanent behavioral references, translated into this repository's JSP/shared shell. Core receipt/payment/journal vouchers have focused full-page creation, 1–50 repeated transactions, separate registers and record-specific details. Individual and batch voucher approval follows branch configuration and explicit claims; preserve direct posting when approval is disabled and specialized loan protections. Retain server accounting checks, idempotency, scope, closed periods and append-only reversals. Core vouchers and operational reports remain PDF/print only. The financial-statement workspace has its authorized Excel exception; no CSV exports. This changes core vouchers, not lending approvals or legacy subledger protections.

## Domain And Compatibility

- Use Institution, Branch, Client, Borrower, Loan Product, Guarantor, Repayment, and Collateral in visible text. Use Client Number for the existing `memberNo` when it identifies a borrower; retain Staff Number for staff.
- Keep existing entity names, routes, permission identifiers, form bindings, and message keys unless the task includes a coordinated migration. Visible wording must not expose their legacy domain names.
- Do not show savings, share balances, contribution requirements, or instructions to load deposits as loan qualification. Do not introduce Foresight controls or external membership verification.
- Preserve historical Board and Credit Committee decisions as recorded. New review pages follow the configured staff groups and explicit claims in `AGENTS.md`.

## Reference workflow

Apply the [observed AWS finder workflow](../microfinance-ui-style/references/aws-instance-type-finder.md) through the existing shared JSP shell. Desktop dashboards and focused workspaces start with navigation collapsed; opening it is local to the current page. Table queries, preview updates, expandable settings and detail tabs retain the current document. Financial submissions retain their existing server commands and safeguards.

## Configurable dashboards

Use the [shared Cloudscape dashboard and visualization contract](../microfinance-ui-style/references/cloudscape-dashboards.md) for administrator and staff dashboards. Widget customization changes presentation only. Retain the authorized institution/branch data, explicit permissions and existing financial commands. Keep registries and full portfolios in their workspaces. Never turn unavailable data into a zero, a health score or a positive credit result.

## Operational Views

- Apply the removal-at-source rule in `AGENTS.md` when retiring a page or step. Consolidate its still-required actions into the chosen destination, then delete the obsolete page flow and its exclusive dependencies; hiding or renaming the old flow is not removal. Client onboarding opens Client details directly, with permitted profile/document actions and read-only history. Staff client recording and details have no review or revoke action; do not restore a Client verification or review form or route.
- The sidebar owns global workspace navigation. Body actions operate on the current record or task; do not duplicate sidebar destinations inside panels.
- Follow the [shared sidebar layout](../microfinance-ui-style/SKILL.md#sidebar-and-workspace) for staff, admin and dashboard pages. Keep the institution and branch context, localized group names, permission checks and existing destinations. Mark the current destination with `aria-current="page"`. Keep section headings static and every authorized destination visible whenever the sidebar is open. Preserve navigation position and keyboard access during workspace updates. When the whole sidebar closes, keep its destinations out of the tab order.
- Settings contains only the logged-in user's preferences, security and profile. Institution and branch configurations belong under their owning domain's sidebar parent, with existing explicit claims: voucher approval configuration under Vouchers, account approval configuration under Accounting Setup, and lending configuration under Configurations & Controls. Parent visibility and active state must also support a staff user assigned only the configuration claim; never duplicate these destinations under personal Settings.
- Tables must not have an Actions column or per-row command buttons. Put all selected-record commands (including View/Open, PDF/download and Print) inside the table header Actions dropdown, with no duplicate standalone buttons, and enable them through row selection, following the [table selection contract](../microfinance-table-standard/SKILL.md#selection-and-record-commands). Creation and other commands independent of a record remain available without selection.
- Resource IDs/codes are blue native links to their existing authorized details page, following the same table contract. This is a permitted navigation exception to selection-dependent toolbar actions. Preserve permission gates, tenant/branch scope and normal keyboard/modified-click navigation; resources without an authorized destination remain plain text.
- Keep institution portfolios, registries, review queues, and archives as separate focused views. On dashboards, show high-level portfolio KPIs instead of full registries.
- A client or loan detail page may show compact record-specific facts needed for a decision. This is not permission to add portfolio KPI strips to every page.
- On lending review screens, group income and expenses, existing debt, affordability, business/employment evidence, repayment history, guarantors, collateral, and documents around the current loan.
- Distinguish declared values from verified values and identify missing or stale evidence. A missing record is not a zero balance, a positive credit result, or verified identity.
- Guarantor views must explain the specific liability and approval state without exposing unrelated client finances or full credit records.

## Table behavior and data scope

Apply the [Cloudscape column interactions](../microfinance-table-standard/SKILL.md#cloudscape-column-interactions) to shared registers and embedded resource tables. Choose the sorting and selection rules from the actual dataset and permitted task.

- Use server sorting before pagination for a bounded register. Enable local multi-column sorting only for a complete, authorized dataset. Give each table one sorting owner. Keep the existing order of documents, financial statements, editors and evidence where the sequence has meaning.
- Treat column size, visibility, order and pinning as display preferences. Save only layout values under a stable, non-sensitive table key. Keep record identifiers, selected rows, filter values, client details and financial data out of browser storage. Hidden columns still require server authorization.
- Resizing must leave selection, entered values, command eligibility and the open preview intact. A change of sort, filter or page clears stale selection and dependent commands. Preserve authorized ID links, single-record workflows and explicit batch selection rules.
- Match each applicable Cloudscape behavior to a working JSP control and data source. Keep unsupported actions unavailable. Adding new editing, bulk operations, exports or server query options requires the corresponding workflow and permission checks. Report any gaps in coverage when assessing parity.

## Selection preview

Use the shared [split-view contract](../microfinance-table-standard/SKILL.md#aws-reference-and-split-details) for suitable record-switching tasks. For [standalone lists](../microfinance-table-standard/SKILL.md#single-table-workspaces), the pane heading may identify the selected row while the page title and breadcrumb remain stable. The panel shows authorized selected-row facts, supports bottom/side placement and resizing, and clears on selection reset. It supplements existing record details and never duplicates or relaxes financial command rules.

## Resource Creation And Details

- Keep every Details pane read-only on desktop and mobile, including the summary panel on a full details page and the split-view preview in a register. Never put record action buttons, Actions menus, or command forms in the pane header or body. Use the page header or a footer outside the pane for page-level actions. On voucher details pages, put available workflow actions such as Post, Approve, and Reject in the footer after the page content. Keep selected-record commands in the register's table-header Actions menu. Authorized resource links, copy controls, and pane controls remain available for inspecting details.
- Loan details and staff details headers with three or more page-level commands use one Actions menu. Render plain, full-width command rows in a shared dropdown surface, with a clear hover and keyboard focus state. Use section headings only for distinct groups of commands. Keep section controls and form footers in their own sections. Preserve each command’s permission, eligibility, confirmation, and form behavior.

- Staff client profile entry uses the common editor, fields, actions and wizard listed in `AGENTS.md`. The Client Number is generated and displayed in authorized details. Use Client in user-facing labels, and show the actual profile state such as Recorded by staff.
- For registered client edits, the footer shows Save and Next. Save records the profile from any step and returns to Client details with a success notice. Next advances through the wizard without saving. The step list supports revisiting earlier steps. Keep historical draft revisions available through history.
- Staff client creation accepts optional documents in the creation form. Use Cancel, Previous/Next and Create client, retaining entered values and files on recoverable errors and guarding against accidental exit. Keep profile verification and borrower evidence/consent separate. Never store profile values or files in browser storage.

### Create and page-edit navigation (2026-10-29)

Follow the successful, unsuccessful and validation flow charts in Cloudscape [Create resource](https://cloudscape.design/patterns/resource-management/create/) and [Page edit](https://cloudscape.design/patterns/resource-management/edit/page-edit/) through the existing JSP shell.

- Keep creation and editing focused on their own task pages. Institution and institution-admin creation leave their registers, then return to those registers after success. Do not attach a creation form's submit controls to a table toolbar or combine create and edit commands in the same form flow.
- Mark focused task pages with `data-resource-form-page` so in-place transitions enter with desktop navigation collapsed; users can open navigation within that page. Preserve the live form and its local navigation state on recoverable failure.
- Platform Settings is a read-only overview with separate pages for session timeout, support contact, email, SMS, logo rules and institution top-up access. The user's explicit choice is individual edit pages for these sections, including when a reference also permits a modal. Preserve a clickable Platform Settings ancestor, matching Edit title/current breadcrumb, saved values on entry and a bottom Cancel / Save changes footer outside the section frame. Delivery tests are separate tasks using saved configuration.
- Success returns to the initiating overview, register or parent context and displays a persistent, dismissible workspace Flashbar. An unchanged edit returns there with an informational No changes message. Keep the primary action enabled for validation; Cancel exits cleanly when untouched and asks before discarding changed values.
- Completed top-level creation returns to its register with the success Flashbar below the breadcrumb and above the register. In particular, posted journal, payment and receipt vouchers (including group receipts) return to their voucher register, without an automatic document/details step. Keep authorized details, PDF/print and linked corrections available from the register. Draft editors, pending approval workspaces and dependent setup steps retain their task context; do not label an unposted request as posted or replace a required pre-post preview.
- Recoverable submission failures stay in the same live form or open modal, preserve entered values and uploads, and show a focused Alert immediately above its actions. Field errors remain beside their controls. Restore controls after a rejected or uncertain request; never automatically replay a mutation when the response is lost. Native fallback redirects return to the corresponding form and retain allowlisted non-secret draft fields; never flash or persist credentials in browser storage.
- Reuse `platform-form-ux.js`, the opted-in `data-workspace-submit="recover"` path in `workspace-navigation.js`, the shared discard dialog and `showToast` workspace placement. Keep native submitters, multipart data, CSRF, explicit claims, institution/branch scope and service-owned mutations authoritative. Do not opt financial commands into a new submission owner merely to restyle them.

For registry/table workspaces, keep a single visible title in the table header. When a standalone page title repeats that title, remove the standalone title, retaining the table title/count, controls, breadcrumbs and notices. This does not remove distinct form/detail/dashboard titles or table column headings. Follow the [shared table title contract](../microfinance-table-standard/SKILL.md#reusable-console-table-component).

Use Cloudscape's [create](https://cloudscape.design/patterns/resource-management/create/), [details](https://cloudscape.design/patterns/resource-management/details/), and [sub-resource create](https://cloudscape.design/patterns/resource-management/create/sub-resource-create/) guidance as UX references, adapted to the existing JSP shell. These references do not authorize installing React components or replacing a user-requested workflow.

- Group fields and record facts in named white sections using the [shared card and heading styles](../microfinance-ui-style/SKILL.md#surfaces-and-typography). Keep distinct page titles, breadcrumbs and form footer actions outside. Give each related table one frame and one title using the [table layout](../microfinance-table-standard/SKILL.md#reusable-console-table-component). Retain the existing financial actions, field widths and responsive fact groups.
- Choose a single-page form for a manageable task with related configuration. Use a wizard only when distinct steps or substantial dependencies justify it. Prefer a full page for complex creation; preserve an explicitly requested modal workflow.
- Put essential identity and configuration first, with parent-derived defaults and read-only parent context. Group related fields into task-based sections. Collapse optional settings when empty; expand them when they contain values or validation errors. Preserve existing fields and bindings.
- Use task titles and matching current breadcrumb labels. Breadcrumbs provide clickable ancestor context below the top bar and above the title, and stay sticky while scrolling; they are not another global navigation menu.
- Place Cancel followed by a verb-led orange primary action at the form's bottom right, following the shared `btn-launch` contract. Keep Preview, Back and other secondary actions neutral. Allow incomplete forms to reach validation rather than disabling Create merely for missing inputs. Keep permission, inactive-parent, pending-command, and other service-backed restrictions.
- Preserve values on failure and follow the [shared validation contract](../microfinance-ui-style/references/form-validation.md): attach errors to the affected fields, reveal and focus the first error, and place errors without a field in an alert above the form actions. Avoid generic top summaries that repeat inline errors. Protect changed forms from accidental exit using the shared discard dialog; Continue editing preserves values, while Discard exits deliberately. This is recovery protection, not an accounting approval step.
- Detail pages with multiple sections use the shared classic AWS tab layout, keeping summary facts and prerequisites visible above it. Every UI tab switch stays in the current document without a page reload, using in-place panels or authenticated bounded fetches; preserve form values, permissions and validation focus. Keep record actions outside the Details pane and preserve list filters and return context where supported. Preserve the active tab after native POST redirects and reloads using route-scoped shared tab state; explicit tab links and validation errors take priority, and never restore a tab unavailable under the current permissions. Store only tab identifiers, never form values or financial data.
- Never create scrolling tab navigation or so many tabs that scrolling is needed. Consolidate related items into a small set of task-based tabs, stacking their named sections inside each panel instead of generating a tab for every card, record or review entry. Client details use Profile (recorded profile, privacy notice, bio, contact and spouse), Business (business and bank), Documents, and Review (decisions, permitted review actions and history). Preserve every fact, disclosure, permission and native form. Use short localized tab labels and the shared wrapping layout on narrow screens; never hide excess tabs or add scroll arrows, carousels or overflow menus.
- For dependent creation, show parent context and return to the relevant parent/register. Embed simple related definitions when the existing service saves them atomically. Add nested creation only when required by the task and supported by existing scope and validation.

## Accounting Configuration Conventions

- The 2026-10-22 instruction removes Control account from the account taxonomy. Show only groups and Posting account, including for principal, receivables, allowances and charge accounts. Old `CONTROL` identifiers are compatibility evidence and display as Posting account. Keep purpose-based and workflow-owned financial safeguards; do not enable ordinary journals to bypass loan posting. See `docs/unified-posting-account-type.md`.

For COA or activity/transaction configuration, read [the accounting architecture](../../../docs/chart-of-accounts-architecture.md) and [accounting implementation gates](../../../docs/accounting-report-builder-checklist.md). These are configuration flows; saving definitions does not post money.

- COA account changes use versions and the institution approval configuration described in `docs/account-version-approvals.md`; incomplete drafts do not change the effective account. Library definitions retain their existing authorized onboarding flow. Preserve current claims, institution/branch checks, CSRF, and lifecycle protections; this convention does not change lending approvals or financial posting controls.
- COA creation selects a valid parent, shows its code/name and derived classification, then captures code, one Name field, accounting settings where applicable, and optional description. Retain stored language metadata; do not reintroduce separate English/Kiswahili name inputs into these forms. Translate UI labels using the existing bundles.
- COA selection uses the checkbox, row highlight and enabled header commands. A second click on the selected checkbox/row clears selection. Keep the selection announcement screen-reader-only; do not add a visible selection summary or Clear selection button above the table.
- Use the shared finance-navigation fragment for Accountant Office and its nested Transactions Config heading. Keep Activities and Transactions visible to authorized users whenever the sidebar is open. Highlight the active destination without opening or collapsing a section. The COA register uses one localized Chart of Accounts title inside the table and no introductory copy. Keep the breadcrumb and any authorized parent link. Reserve tree chevrons for expandable account rows.
- Each Activities/Transactions register has a compact top-right Add New action and the existing creation modal. Successful creation keeps the success dialog open until X is clicked, then the saved record appears in the register.
- Selecting an activity enables the header's Transactions command, which opens the canonical Transactions register with that activity selected automatically in its Activity filter. Selecting a transaction enables Open. Both registers use selection-dependent Deactivate/Reactivate commands and independent Add New modals; no Actions column or row buttons. Keep context in the filter rather than repeating an Activity line above the register. Search/pagination preserve scope; Clear resets filters.
- Activities also provide a selection-dependent Edit configuration action for staff with the existing UPDATE claim. Edit the selected activity's name and description on its focused configuration page; keep its code, institution, status and stored language metadata unchanged. System-managed activities remain protected. Saving configuration does not post money or change transaction templates.
- Transaction creation captures activity code, transaction identity/accounting event and debit/credit account pairs. Keep pairs embedded in the atomic onboarding command. Each transaction has one editable posting template; do not add version numbers, version-purpose fields, selectors or template history. Keep concurrent-edit and retry protection internal to the save command.
- Transaction details use the stable Transaction configuration title with Activity, Transaction, Accounting event and Status filters. Put Add posting template or Edit posting template beside Posting template and lifecycle actions with the selected transaction context. Saving replaces the current account mappings; it does not post a journal or change a balance. Preserve financial ledger and standard security audit records separately.

## Financial Information

- Loan repayments for directly recorded loans are entered through Receipt vouchers using the explicit Loan repayment purpose, scoped client choice and per-row Loan ID choices. Keep the specialized repayment engine underneath; activity names or account numbers alone never authorize loan posting. Hide incompatible ordinary account mappings, preview principal/interest and the resulting principal balance, and use one receipt detail/PDF/print document for the complete collection. Corrections reverse the entire receipt through a different authorized accountant; retain historical records and legacy lending safeguards. See `docs/unified-receipt-vouchers.md`.

- Separate requested principal, approved principal, net disbursement, paid principal, due interest, fees, arrears, and outstanding debt. Label projected schedules as schedules, not payment history.
- Show the currency and rate basis. A monthly rate must not look like an annual rate; an instalment amount must include its repayment frequency.
- Do not call future scheduled interest a current settlement balance. Use server-calculated, dated values and disclose stale or unavailable balances.
- Keep prices, contractual disclosures, and consent visible at the relevant decision, even when removing explanatory copy. Do not create new fees or settlement rules in the UI.
- Present credit estimates as declared and unverified, not approved. Display the actual periodic instalment and its frequency separately from the monthly affordability amount; failed assessment must not receive a success state.
- Receipts identify the loan, transaction reference, actual payment date, amount, channel, and posting status. An unconfirmed payment must not appear as posted or reduce the balance.

## Actions And Recovery

### Feedback selection

Follow Cloudscape [Feedback mechanisms](https://cloudscape.design/patterns/general/user-feedback/) through the existing JSP components and the [style feedback contract](../microfinance-ui-style/SKILL.md#messages-and-notifications). Choose by purpose and location before choosing severity.

- On every authenticated JSP workspace, for every role, show the sticky breadcrumb first, then all workspace notifications, then the page title or register. Apply this order on first load, redirects, in-place navigation and history restoration. When navigation fails, show Retry and Dismiss below the current breadcrumb and preserve existing notices.
- A missing breadcrumb is a layout defect. Use the shared localized title fallback or supply an explicit breadcrumb on a page without a usable heading. Follow the [notification placement and stacking rules](../microfinance-ui-style/SKILL.md#messages-and-notifications). Preserve individual dismissal, form recovery beside the actions, field errors beside inputs and feedback inside its own dialog.
- A prerequisite, returned review or actionable warning belongs in one contextual Alert beside the affected section. Preserve mandatory disclosures and recovery actions; do not collect unrelated notices below the page heading.
- A stored workflow state is a labeled status indicator in the resource summary. Ordinary instructions are plain section or action hints, not notifications. On client profiles, keep declared/unverified meaning with the declaration, review feedback with profile status and submission guidance with the submit controls. Verification does not imply loan approval.
- Unknown-duration work uses a request-bound Spinner in the initiating control or affected data region. Use a Progress bar only for measurable completed/total work, such as real transfer bytes or completed batch items; never turn review stages or elapsed time into a pretend completion percentage. Keep financial commands under their existing submission owner.

- Reflect service-layer permissions and valid workflow transitions in visible actions. Hiding a control is not authorization; server checks remain mandatory.
- Confirm disbursement, payment reversal, restructuring, write-off, and other high-impact actions with the specific loan and financial consequence.
- Financial corrections preserve the original record and show a linked reversal or adjustment. Do not offer silent edit/delete actions for posted payments.
- Prevent accidental resubmission in the UI and retain server-side idempotency. Distinguish saving, pending verification, posted, rejected, and failed states.
- On failure, keep entered values where safe and show a specific recovery message without stack traces or internal tenant identifiers. After a successful posting, show the receipt reference and authoritative balance.

## Localization And Privacy

- Use informal, very simple English ("baby English") for every user-facing name and label. Choose short, everyday words people use aloud, such as `Client type` and `Save changes`. Use equally simple, natural Kiswahili. Keep the tone respectful and preserve financial meaning, required wording and internal identifiers.
- The user's 2026-10-23 instruction applies to all future UI work: keep pages clean and very easy to use for people with limited reading skills. Use familiar, short English words and equally clear Kiswahili. Prefer direct labels such as Amount, Role, Approvals, Send and Save. Remove routine explanations, subtitles, repeated headings, duplicate labels and decorative status text at their source. Show only fields and actions needed for the current task; use a simple ordered form instead of an expression builder or technical workflow editor. Retain accessible names, necessary financial facts, required disclosures, clear errors and recovery actions. Do not describe users by literacy level in the product.
- The user's 2026-10-20 instruction is to avoid explanations in forms and workflows. Use clear labels and necessary feedback; omit routine helper paragraphs and internal posting/activity explanations. Keep implementation details in maintained documentation. Preserve required disclosures, essential financial limitations, validation errors and row-level missing-information warnings.
- Use the existing `messages_en.properties` and `messages_sw.properties` bundles. Check both languages for fit and consistent financial meaning.
- Treat Kiswahili-default digital lending as a release gate to verify against the current official guidance, not as a reason to silently change every existing user's preference.
- Do not remove mandatory contract, liability, complaint, or consent text under a generic "minimal copy" rule. Keep other helper text brief and task-specific.
- Preserve client ownership and institution/branch scope in views, exports, documents, and actions. A branch selector does not grant access.
- Mask unnecessary identity/contact details. Never propose collecting phone contact lists, ATM PINs, passwords, or unrelated personal data for credit assessment or collections.

## Verification

Use the [live verification procedure](../microfinance-ui-style/references/billing-payments.md#live-verification) for changed flows. Cover the permitted role and populated record, denied access where relevant, branch and client scope, loading, empty and error states, and English/Kiswahili text. Verify recovery without replaying a financial command. Apply the [table checks](../microfinance-table-standard/SKILL.md#verification) to embedded tables as well as registers.

## Detail identity and breadcrumb placement

Use a stable localized task or resource name for the current breadcrumb and page heading, including review editors, approvals and error pages. Keep counts, statuses, voucher numbers, item positions, client and loan IDs, and combined ID/name labels in separate context or labeled values. Check that switching records leaves the title meaningful even when a label is missing or numeric.

Render names, references, filenames and free text as escaped text using `c:out` in JSP or `textContent` in dynamic views. Escape attribute values for their context. Test long text containing `&` and angle brackets for literal display, wrapping and double escaping. Keep sensitive facts out of navigation labels and browser storage.

Repayment allocation is a built-in interest-first rule. Retain historical allocation evidence and existing product-account routing without adding a Repayment settings workspace.
