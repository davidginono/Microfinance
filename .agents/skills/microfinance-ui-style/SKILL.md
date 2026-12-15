---
name: microfinance-ui-style
description: Build or review Microfinance JSPs and shared UI against AWS Billing and Payments, EC2 standalone lists and Cloudscape tables. Covers the shell, cards, sidebar, notifications, dashboards, forms, previews, controls and modals.
---

# Microfinance UI Style

## Slow and offline feedback

Use the [shared network status](../../../docs/workspace-network-resilience.md) alongside request-bound spinners. Keep fast operations quiet. After 3 seconds ask staff to keep the page open. Use plain text beside the spinner, without a banner, border, background or shadow. Animate each new message briefly unless reduced motion is enabled. Announce offline and checking states promptly. Use one polite live region, keep controls visible and clear the message as soon as work ends. Never add a second spinner or a fabricated percentage.

Keep recovery near the active form or inside the open dialog. Preserve values and selected files. Allow reference text to wrap. Provide keyboard access to Check again without resubmitting. Verify English and Kiswahili on narrow screens and after cancellation, reconnect and navigation.

## Image 1 baseline

For standalone table pages use the newer [EC2 single-table layout](../microfinance-table-standard/SKILL.md#single-table-workspaces). Its transparent canvas, compact search, dark primary action and draggable details pane take precedence over the embedded card and button guidance below.

Use the [Billing and Payments visual checks](references/billing-payments.md) for every new or changed authenticated JSP, including shared fragments, generated markup, error states and in-place replacements. Image 1 governs card edges and headings, expanded navigation, stacked notices and in-card tables. Use the older workflow and dashboard references for behavior and content layout. Retain the Microfinance top bar, action colors, accessible controls, localization and authorization.

## Permanent resource-management patterns

Follow Cloudscape [create](https://cloudscape.design/patterns/resource-management/create/), [table view](https://cloudscape.design/patterns/resource-management/view/table-view/), and [details](https://cloudscape.design/patterns/resource-management/details/) using existing JSP/shared ERP components. Focused create pages use grouped primary fields, expandable optional information, repeated numbered transaction fieldsets, preserved validation values, dirty-exit confirmation and bottom Cancel/Preview/Post actions. Details show the institution, branch, transaction breakdown, totals, posting identity and linked corrections. Voucher approval follows the branch configuration and explicit claims in `AGENTS.md`; retain direct posting where disabled. Core vouchers remain PDF/print; the financial-statement workspace has its authorized Excel exception; PDF vouchers repeat table headings and page numbers and never clip long descriptions.

## Dashboards and data visuals

For dashboard changes and reusable charts, follow the [Cloudscape dashboard and data visualization contract](references/cloudscape-dashboards.md). Use the shared configurable JSP widgets, scoped layout preferences, accessible charts and real data lifecycle. The supplied Console Home reference controls dashboard layout; resource registries retain their separate table patterns.

## Workflow animation reference

Use the [observed AWS instance type finder workflow](references/aws-instance-type-finder.md) for shared shell, focused forms, pending data, links and split-pane behavior. This is the user-selected classic console reference; keep the existing JSP implementation.

Use unlabeled, request-bound spinners inside pending values, tables, charts and data sections, with localized screen-reader names. Retain visible header/sidebar roots, progressively reveal ready sections, and preserve editable controls. The reference documents the observed canvas-to-component transitions, sizes and recovery lifecycle; a labeled page strip or artificial loading delay does not satisfy this behavior.

Use the [Cloudscape Spinner](https://cloudscape.design/components/spinner/) for all indeterminate loading. Reuse the shared `app-loading-spinner` in JSP workspaces for a rotating arc that expands and contracts. Keep the track transparent and preserve the size variants, reduced-motion support and contrast on dark buttons. For icon-only actions such as removing an attachment, replace the initiating icon with the centered spinner while the request is pending. Restore the icon and retry control on failure.

## Workspace responsiveness

Show the shared loading state on activation and check the first visible frame within 100 ms on desktop and mobile. Keep the shell connected. Measure readiness when the real controls are styled, focusable and working. Target under 500 ms on first entry and 300 ms on return. Avoid fixed waits and forced layout between DOM writes. Keep unrelated images, charts and lookups off the critical path.

Use `WorkspaceNavigation.onReady` for page setup. A shared classic script may register its named initializer with `WorkspaceNavigation.registerInitializer` when it creates fresh bindings and state on each mount. Preserve script order, release old listeners, timers and observers, and load page-specific assets only where used. Check repeated visits for duplicate events, requests, stale controls, layout shifts and overflow. Follow the [measurement procedure](../../../docs/workspace-navigation-loading.md#performance-checks).

## Start With The Shared Shell

- Follow `AGENTS.md`'s removal-at-source rule: delete styles, markup, initialization and assets made unused by a removed UI component. Check shared, generated and dynamic references before deletion; do not leave equivalent hidden controls or obsolete overrides behind the surviving component.

Read the relevant definitions before changing individual pages:

- `src/main/webapp/WEB-INF/jsp/fragments/header.jspf`
- `src/main/webapp/WEB-INF/jsp/fragments/sidebar.jspf`
- `src/main/resources/static/css/shell.css`
- `src/main/resources/static/css/console-components.css`
- `src/main/resources/static/css/workspace-resources.css` for card surfaces, headings and responsive content
- `src/main/resources/static/css/resource-table.css`, `src/main/resources/static/js/resource-table.js` and `src/main/resources/static/js/resource-split-view.js` for standalone lists, embedded tables and read-only previews

The current interface is a compact operational ERP, not a lending marketing site. Preserve its predictable topbar/sidebar and shared controls. Existing `sacco-*` and `aws-*` CSS names are implementation details; do not mass-rename them during a terminology change.

## Sidebar and workspace

- Use the shared navy top bar and the light neutral sidebar on the `--sacco-canvas` background. In `sidebar.jspf`, keep one outer rule, an 18px bold localized workspace name, an inset divider below the title and a left chevron to collapse. Use the shared reveal button in the collapsed rail.
- Keep the 276px expanded desktop width and 28px collapsed rail in `shell.css`. Let the shell calculate workspace offsets. Preserve the initial collapsed state, expansion during in-page navigation and mobile drawer behavior.
- Use plain `h2.shell-sidebar-nav-heading` and nested `h3.shell-sidebar-nav-heading` in `sidebar.jspf` and `finance-navigation.jspf`. Section labels have no click handler, tab stop, disclosure role or `aria-expanded`. The chevron beside the workspace name controls the entire rail.
- Align all headings and links to the 24px inset. Use bold 16px group headings, dark 14px text links on 30px rows and a bold `--selection-blue` current link with `aria-current="page"`. Keep the active background clear. Let long labels wrap, retain visible keyboard focus and use the existing 40px mobile targets. Keep every authorized link visible while the sidebar is open. Never save a collapsed state for a group.

## Messages and notifications

- Keep page feedback in the workspace flashbar immediately below the breadcrumb, including callers that set `placement: 'page'` or `forcePage`. Keep dialog feedback in its own open dialog. Check two stacked messages at desktop and mobile widths and verify that the first message starts at or below the bottom of the breadcrumb.

Every authenticated JSP workspace must render **sticky breadcrumb → workspace notifications → page title or register** below the top bar. This includes staff and platform dashboards, forms, detail and error pages, and registers without a standalone page header. Keep this order in the DOM and on screen for every severity.

- Keep one workspace breadcrumb at `.shell-main > .erp-page-path`. Preserve authored paths and office return links. When there is no path, let `shell.js` derive the current label from the localized page or table title, excluding counts and controls. Use only an authorized dashboard ancestor and avoid self-links. Supply an explicit localized path on pages without a usable title.
- Route server results from `alerts.jspf` and dynamic `showToast` results into one `data-workspace-flashbar` in normal flow below the breadcrumb. The shell creates it on demand when the fragment is absent. Avoid floating page toasts, fixed offsets and prepending notices to `.shell-main`. Keep navigation failures below the current path and above any existing stack.
- Fade workspace notices in place on entry and dismissal. Keep the first notice below the full height of a wrapped breadcrumb throughout the animation. Reuse the shared `--toast-motion` rule in `console-components.css`.

Use Cloudscape [Feedback mechanisms](https://cloudscape.design/patterns/general/user-feedback/) to choose the component for each purpose.

| Purpose | Component and placement | Existing implementation |
| --- | --- | --- |
| Task result or operation-wide status | Persistent, dismissible Flashbar below the breadcrumb and above the page heading | `data-workspace-flashbar` and `showToast`; server-rendered notices may use `data-app-toast` with a localized `data-feedback-dismiss` button |
| Relevant prerequisite, actionable information, warning or failure | Alert beside the affected section; non-field submission failures above form actions | `console-message` / `data-message-type`; preserve native recovery actions |
| Field validation | Inline error beside the control | Shared validation contract and accessible associations |
| Stored workflow state or ordinary guidance | Labeled status indicator or plain hint inside its section | `data-resource-status` or existing section hint; no notification role for static prose |
| Pending request | One spinner in its initiating control or affected data region | `AppLoading.action` / `AppLoading.begin` with cleanup on completion, failure or cancellation |
| Work with real completed/total measurements | Progress bar beside that operation or within its Flashbar | Native `progress` or accessible `role="progressbar"` with actual minimum/maximum/current values and localized label |

Do not stack routine information banners below a page heading or use success notifications for stored verification states. Move declaration/privacy meaning beside the declaration, review feedback beside profile status and submission instructions beside the actions. Preserve required warnings rather than hiding them. Do not invent percentages for fetches, uploads without byte measurements, profile completeness or human review; use the existing Spinner until the authoritative result arrives.

- All page, modal and workspace notifications share the pale severity-tinted `console-message` surface, complete thin border, dark text and Cloudscape status icon. Flashbars have a localized dismissal control; required contextual warnings remain visible. Never use a solid green/red/blue strip or overlapping toast layers. Saved-result notices use the workspace Flashbar for every role; modal feedback stays in normal flow below its header so live controls remain visible. Retain persistent notices, bounded queues and field-level validation.

- Notifications use the shared square `--sacco-container-radius` (0px). Keep their severity borders and corners independent of card and control styling.

- The 2026-10-29 create/page-edit flow uses a full-width, persistent workspace Flashbar on the destination after successful submissions and an informational Flashbar after an unchanged edit. Platform workspaces use `data-workspace-flashbar` and the shared `showToast` workspace placement; keep notifications visible until dismissed, with localized dismissal and natural mobile wrapping. A recoverable form failure stays as a focused shared Alert above its own footer. Never replace the form or clear its values to display a failure. See the [governance lifecycle](../microfinance-ui-governance/SKILL.md#create-and-page-edit-navigation-2026-10-29).

- Use the shared Cloudscape [Alert](https://cloudscape.design/components/alert/) presentation for actionable contextual information, warnings and failures: one complete thin severity-colored border, a calm tinted surface, square corners, a leading Cloudscape status icon and readable 14px text. Routine help and stored states use the plain hint/status patterns above. Never use a short colored ribbon or a thick border on only one side of a message. Reuse `console-message` and `data-message-type="info|success|warning|error"`, rendered by `console-resource-details.js` and styled in `console-resource-details.css`; compatibility notices use the same component.
- Preserve the original message, native actions, form values, CSRF, permission restrictions and error recovery. Required financial disclosures and warnings stay visible. Keep field-specific validation beside the input; do not turn every inline field error into a notification. Errors use `role="alert"`; informational and success updates use `role="status"`. A status icon must not be the only description of the result.
- Use `shell.js` and `console-resource-details.js` to group notices using the localized summary template in `header.jspf`. Leave a single notice fully visible. With two or more, show the first notice over a shallow stack and center the Notifications toggle with error, warning, success and information counts below it.
- Preserve the toggle’s `aria-expanded` state, keyboard access, live announcements for new hidden messages and individual dismissal. Update counts and restore focus as messages leave the queue. Remove the toggle when only one remains and hide the empty region. Keep modal feedback, required contextual warnings and field errors outside the stack.

## Surfaces And Typography

- Use informal, very simple English ("baby English") and equally simple Kiswahili for page titles, headings, buttons and field labels. Use one workspace title (inside the table header for registers) and only necessary section headings. Follow the [governance copy guidance](../microfinance-ui-governance/SKILL.md#localization-and-privacy) for tone and required wording. Omit optional helper copy, subtitles and repetition. Keep essential facts and labels for icons that would be unclear on their own. Essential errors and financial notices use at least 14px text, readable contrast and natural mobile wrapping. Keep simple forms and compact actions; do not shrink explanations into small-print footers.
- Use bundled Amazon Ember on the shared `--sacco-canvas` (#f9f9f9) across staff and platform workspaces.
- Use one flat white card per section across forms, details, dashboard widgets, configuration panels and embedded tables. Reuse the 1px `--card-line` (#e8e7e4) border and 2px corners. Keep the heading and body on a continuous white surface without a shaded title strip, bottom rule, colored side accent or resting shadow. Preserve distinct dialog elevation, focus, selection and severity styling. Standalone registers carry the workspace canvas through their sticky headings, rows and details pane.
- Align the title and content to `--card-inset` (14–20px responsive). Use a 12px top inset for titled sections and bold sentence-case `--card-title-size` / `--card-title-height` (20px / 26px) for primary card headings. Keep compact metric labels subordinate. Let headings wrap and keep header actions compact.
- Keep form fields and record facts inside their named sections. Leave breadcrumbs, distinct page titles and bottom form actions outside. Avoid a second frame around the workspace or individual facts. Preserve the separate layout of financial report previews, print and PDF output.
- Use `.erp-page-header[data-aws-page-header]` with a localized `h1.erp-page-title` for a standalone task, including error and confirmation pages. A single recovery message needs no enclosing title card. For forms, keep the footer unframed, with no extra top rule. For record summaries, put related values in one `dl.erp-detail-facts` and reserve dashboard widgets for dashboards.
- Fix conflicting component or page styles at their source. Check the rendered cascade in `shell.css`, `workspace-resources.css` and the owning feature stylesheet before adding CSS.
- Use semantic status colors with readable labels or icons; color alone must not communicate approval, delinquency, or reversal.
- Institution logos and names belong in the shared shell. Do not add SACCO/cooperative branding or decorative stock imagery to operational loan screens.

## Dates

- Display calendar dates as `DD/MM/YYYY` across workspaces, tables, details, statements, reports and exports; timestamps retain their time and application timezone after that date. Reuse `appTime:date` / `appTime:display` and `ApplicationTimestamps` for presentation.
- Shared `date-controls.js` wraps native date inputs with a fixed-order text field and calendar action. Keep the named native input and ISO values for form submissions, filtering, links, sorting, JSON and stored snapshots; never format machine values as display dates. Preserve required/min/max checks, reset and dynamic table replacement.

## Controls And Forms

- Use `client-profile-documents.js` and the profile document tokens in the staff client creation form. Follow Cloudscape [File upload](https://cloudscape.design/components/file-upload/) and [File token group](https://cloudscape.design/components/file-token-group/) with a keyboard-accessible file chooser, optional drag and drop, thumbnail and file metadata, individual removal, and validation next to the picker. Staff selection stays in the live multipart creation form until Create client. Preserve the authorized upload and consent workflow for existing records. Display private downloads and previews only where the existing permissions allow them.

- For form validation changes, read the [Cloudscape validation implementation](references/form-validation.md). Match the supplied classic console reference: red control border, a small outlined triangle and plain red error text immediately below the control, then any essential constraint text. Reuse shared `form-validation.css` / `form-validation.js`; validate on blur and while correcting errors, keep pristine forms quiet, and focus the first error after a failed submission. Preserve native constraints, draft bypasses and server validation.

- Follow the [shared table layout](../microfinance-table-standard/SKILL.md#reusable-console-table-component) and [Cloudscape column interactions](../microfinance-table-standard/SKILL.md#cloudscape-column-interactions). Reuse `resource-table.css` and `resource-table.js` for compact header actions, a separate filter, pager and Preferences row, and an independently scrolling table viewport.
- Make each resizable header divider a single vertical rule with a visible blue drag guide. Keep the touch target inside the column and clear of the sort caret. Preserve keyboard focus, step controls and numbered sort priorities. Keep pinned headings aligned with cells and the selected row outline continuous at both scroll extremes. The horizontal details divider changes pane height independently of column widths.
- If a page title repeats the table title, remove the standalone page title and its empty wrapper, retaining the table title/count. The table is the workspace's visible content; keep breadcrumbs, notices, toolbar commands, filters, pagination and accessible naming. Do not remove the table or column headings. Author new registers with one title inside their table header; preserve distinct form, detail and dashboard titles.
- Render navigable table IDs/codes with the shared `resource-table-id-link` class: blue (`--aws-blue`, fallback `#0972d3`) in normal and visited states, darker blue and underlined on hover/focus, with a visible keyboard focus outline. These are native resource-navigation links, separate from checkbox selection and toolbar commands; do not style them as action buttons.
- Use the shared default Cloudscape-style pagination in that tools row for every table, including batch receipt editors. Never add boxed Previous/Next footer buttons or a separate "Page 1" footer. JSON editors use the table skill's external paging contract so draft saving and server-side paging remain intact.
- Keep workflow-specific wizards, permission states, mandatory disclosures and inline editors intact. Avoid loading legacy table enhancement on opted-in resource tables, which otherwise duplicates filters, actions or paging.

- Resource table refresh, pagination, sort and Actions carets use the shared Cloudscape SVG geometry and the [AWS header/command contract](../microfinance-table-standard/SKILL.md#aws-reference-and-split-details). Keep hollow inactive sort carets distinct from filled active/menu carets. Use the available Lucide integration for other new tool icons. Give icon-only controls an accessible name and a tooltip when their purpose is not obvious; retain short verb labels for financial commands.
- Bind each sortable heading to its [sorting owner](../microfinance-ui-governance/SKILL.md#table-behavior-and-data-scope). Paged registers sort all matching records on the server. Verify the hollow gray caret, dark active caret, direction, priority and short divider together. Keep fixed-order headings free of inactive sort controls.
- Use selects for option sets, segmented controls for modes, checkboxes/toggles for binary choices, and suitable numeric inputs for amounts and rates. Keep currency, rate basis, and repayment frequency adjacent to their values.
- Resource filters show names/labels only in selected values and dropdown options, without code prefixes. Preserve the submitted IDs/codes and localized names; apply this at the option source so native and enhanced selects agree.
- Group fields by identity, business/employment, cash flow, guarantors, collateral, and documents when relevant. Preserve field values and inline errors across failed submissions.
- Arrange related controls with wrapping flex or responsive grid tracks and `min-width: 0`. Keep command buttons compact, allowing labels to wrap when necessary without clipping.
- Give repeated form sections a parent grid or flex gap (normally 20px) and the shared body inset. Leave space between legends, fields and row tools. Stack related fields when their container becomes narrow.
- Repeated editable rows use compact arrow-up / arrow-down icons for ordering and an X for removal, grouped with an 8px gap. Use `erp-icon-btn`, localized `aria-label` and `title`, and decorative SVGs; retain visible labels for save/post and other financial commands. Apply the same markup to initial rows and add-row templates, and verify icons, keyboard focus, order and submitted field names after adding, moving and removing rows.

## Buttons and refresh controls

- Use the shared borderless Preferences gear on a transparent background for table settings in standalone lists and embedded tables. A single thin vertical divider separates the pager from the gear. Keep the background transparent on hover and the keyboard focus outline visible.
- Reuse `app-btn`, `btn-primary`, `btn-neutral`, `btn-launch`, `app-icon-button` and `erp-icon-btn`. Use `--console-button-radius` (4px) for action buttons throughout the shell, filters, dialogs, dashboards, reports and split pane. Check links styled as buttons as well as native buttons. Keep card corners, square notifications, inputs and selection controls independent.
- Use 32px desktop table actions with 8px gaps. Keep icon actions square and centered, with a localized accessible name and visible focus. Let long labels and button groups wrap without clipping. Preserve larger mobile touch targets.
- The primary `btn-launch` action is dark on standalone list toolbars. Embedded Add/Create and the main form footer action use `--aws-orange` (#ec7211), including Create, Record, Post, Save and wizard advancement. Use orange for Save draft when it is the sole final action. Keep secondary actions neutral, destructive actions distinct and disabled states visible.
- Keep the two-line Last updated caption immediately before the 32px square Refresh button. Align both lines right in muted 12px/16px text. Show localized relative time on the second line, with the exact instant in the `time` element and a localized tooltip. Keep the pair together when wrapping and omit it from print. Follow the [shared refresh lifecycle](../microfinance-table-standard/SKILL.md#refresh-and-loading).

## AWS searchable selectors

- Result menus reserve the fixed search row plus the measured height of up to six full option rows, loading status and Load more. Never size a new result set from a previously constrained popup `scrollHeight`; this clips single-result queries. Option label spans wrap fully, with a non-shrinking checkmark. Clamp/flip the popup at viewport edges and scroll only its results.

Use `fragments/select-enhancer.jspf`, `select-enhancer.js` and `select-enhancer.css` for single-value dropdowns, following the [Cloudscape select](https://cloudscape.design/components/select/) reference. The 2026-10-13 correction replaces centered selected values, blank unlabelled search fields, bold gray option rows and an intervening previous/next bar.

- Keep selected labels left aligned, with the shared filled 16px caret at the trailing edge. The popup matches the control width, uses a white surface, thin gray border, 2px corners, 14px Amazon Ember options and a blue checkmark for selection. Search belongs at the top with a magnifier, localized accessible name and italic placeholder. Options scroll beneath this fixed search row; remote Load more belongs below the list, without a separate arrow toolbar or Search/Apply button.
- Lists with eight or more loaded options acquire local search automatically. Mark smaller searchable lists `data-searchable="true"`; remote select adapters use `window.NeoSelect.search(select)` to share the input, footer and loading state. Small enums remain simple dropdowns; preserve native opt-outs and multi-select contracts. Preserve submitted IDs, permissions, required validation and source labels; omit the blank placeholder from searchable result rows.
- Filter authorized loaded options immediately on input. For remote choices, reuse `AppSearch.bind` (350ms after typing stops), scoped bounded endpoints, AbortController and a request-version check. A new query invalidates older responses immediately. Never call the server on each keystroke, navigate/reload while typing, submit a financial form on search Enter, or change the selected native value merely because results change. Emit native input/change only on actual option selection. Keep real loading, empty and failure states.
- Loan client/product choices fetch 25 plus lookahead and offer Load more; retain at most 100 fetched choices plus the current selection. Search resets server paging. Retained selections outside a query remain bound to the form but are not presented as matching results. Closing/unloading cancels pending requests; reopening can retry unfinished/failed queries. Keep server tenant/branch authorization authoritative and never fetch a complete registry to populate a dropdown.
- Mount menus under `document.body`, position them against their trigger and clamp/flip within the viewport so cards and modals cannot clip them. Keep search outside the listbox role. Support focus on search, Up/Down/Home/End option navigation, Escape and Tab dismissal, selection focus restoration, and cleanup when a dynamic control is removed. Test real-time filtering, debounce/IME behavior, stale responses, no form submission/reload, value preservation, bounded loading and viewport placement.

## Creation Layout, Breadcrumbs, And Validation

- Use the shared page Actions disclosure for crowded details headers. Keep the menu compact, support native keyboard navigation and Escape, and keep expanded choices inside the viewport on mobile.

- Apply this contract to every workspace's create/edit forms and resource details, including loan application recording, top-ups, charge policies, client/staff loan details and accounting configuration. Preserve existing wizard steps, financial disclosures, permissions and validation; these layout references do not authorize workflow changes. Do not add choice cards, tabs or collapse controls unless the task actually has those choices or distinct sections.
- Reuse `.erp-resource-section` for a new standalone section; existing `.accounting-section` and `.erp-detail-card` share its surface in `workspace-resources.css`. Put a localized `h2` first (or `summary` for native `details`), followed by the section content. Use the [shared surface and title rules](#surfaces-and-typography). Use `.erp-panel` with `.erp-panel-header`/`.erp-panel-body` or the existing `.loan-flow-panel` header/body when those components already exist. Let the shared table adapter remove redundant wrapper frames when a panel contains only tables.
- Details follow the supplied CloudWatch reference: a named white summary container, readable label/value groups, quiet vertical separators between columns and separate framed related-resource tables below. Use `.erp-detail-facts` for the responsive three/two/one-column summary. Avoid boxed cells, decorative KPI cards for ordinary facts and uncontained detail text. Keep long values wrapping and remove column dividers when stacked on mobile. Existing printable stationery retains its own layout.
- Adapt Cloudscape resource layouts with the existing JSP classes. For focused creation pages, use a bounded workspace (the accounting implementation uses 960px) and the shared card styles. Stack primary configuration fields in a readable column up to 728px wide; keep genuinely related repeated transaction controls together, stacking on mobile. Registers and detail tables can use the available workspace width.
- Reuse `erp-page-path` and shared sticky shell styling for breadcrumbs below the top bar and above the page title. Match the current label to the title, mark it `aria-current="page"`, and link ancestors to real authorized pages. Derive the sticky offset from the shared top bar rather than a page-specific constant.
- Keep breadcrumbs outside cards and panels. Place them in the page layout above the card when the card contains the page heading.
- All breadcrumb hyperlinks, including shell-generated links and page-authored ancestor links, must use the shared blue link color (`--aws-blue`, fallback `#0972d3`) in normal and visited states. Hover and keyboard focus use the darker blue token with an underline and a visible focus outline. Enforce this in shared breadcrumb CSS; never let links inherit muted breadcrumb text or page-specific link colors. Keep non-link current-page labels and separators neutral.
- Use compact key/value summaries for read-only parent context, fieldsets/legends for related settings, and expandable optional sections. Keep Cancel/Create actions right aligned; avoid full-width toolbar buttons and redundant nested cards.
- Associate field errors with controls using `aria-invalid` and `aria-describedby`, retaining existing hint IDs; open any collapsed section containing an error and focus the first invalid control. Errors that cannot be attached to a field use the shared focusable alert above the form actions. Avoid generic top-of-page summaries and repeated field messages in new forms. When cloning repeatable rows, remove stale error associations and preserve unique field IDs/bindings.
- Use `min-width:0` on grid/flex children and enhanced select wrappers; ensure the select fits its parent at every breakpoint. Group amount component, debit account, credit account and row removal coherently on desktop, then stack them on mobile.
- Reuse the accounting reference implementation in `src/main/resources/static/css/accounting-ledger.css`, `src/main/resources/static/js/accounting-form-ux.js`, and `src/main/webapp/WEB-INF/jsp/accounting/accounting-form-support.jspf` when extending those pages. Promote patterns to shared styles only when another workspace needs them; do not spread accounting-specific selectors globally.

## Read-only resource preview

For protected PDF previews reuse `fragments/document-preview.jspf` and `voucher-evidence.mjs` as in `documents/attachment-view.jsp` and `accounting/approval/editor.jsp`. Keep the scoped document URL, local renderer, zoom, paging, accessible status and authorized Open/Download controls. Avoid embedding a blocked iframe or relaxing security headers. Verify rendered content, error recovery and cleanup when switching documents or leaving the workspace.

Reuse the [table skill split-view contract](../microfinance-table-standard/SKILL.md#aws-reference-and-split-details) for switching between records without losing the register. Standalone lists marked `data-table-workspace` initialize the pane closed on the neutral canvas. Use `data-resource-split` for eligible embedded tables with single-record selection on a white surface. Keep the pane closed on history restoration. Only Show details opens it. Keep full details available and financial commands in the existing toolbar. Avoid instructional paragraphs in headers, filters, preferences and preview panes. Retain field labels, errors and required financial disclosures.

## Shared Modal Contract

- Reuse the existing modal implementation and `app-modal-panel` / `app-modal-actions` styling. Keep a white surface, thin neutral border, modest corners, simple close icon, and right-aligned footer commands.
- Mount overlays under `document.body` so fixed headers and shell overflow do not clip them. Keep the dialog within the viewport and let its body scroll rather than hiding its actions.
- Lock background scrolling on both body and the document root, restore their prior overflow values on close, and keep footer actions visible during long form scrolling. Ensure the close icon renders after dynamically mounting a dialog.
- Provide a dialog name, sensible initial focus, focus containment, and focus restoration. Support Escape where cancellation is safe; do not dismiss an in-flight financial command as if it had not been submitted.
- Keep success, failure, and pending feedback concise. Never imply a payment succeeded before the server confirms posting.
- Successful form navigation closes the source modal and shows the destination workspace notification. Never persist or restore open-modal state across reloads or history. Recoverable failures retain the live form, values and error inside its dialog; pending commands remain protected. Nested native dialogs and body-mounted dropdowns retain their own keyboard handling.
- Use the shared discard dialog for changed forms, with focus containment and restoration for both the form and confirmation. Preserve the existing success/X behavior where the workflow requires it. UI submission locks must not re-enable buttons disabled by a business rule when restoring a cached page.

## Table surfaces and states

Follow the [table options and verification checklist](../microfinance-table-standard/SKILL.md#table-options-and-verification). Use the transparent EC2 full-page surface for standalone workspaces. Use a single white container for a card table, embedded for an existing parent surface, borderless for an unframed region and stacked for adjoining sections. Follow [scrolling and pinned columns](../microfinance-table-standard/SKILL.md#scrolling-and-pinned-columns) for the sticky header group, conditional edge shadows and selected-row outline. Use `data-table-cell-vertical-align` for consistent top, middle or bottom alignment. Keep record editors top aligned.

## Component loading and refreshing

Use `ui-loading.js` and `ui-loading.css` for pending data. Follow the [table loading contract](../microfinance-table-standard/SKILL.md#refresh-and-loading) for rows. For other calculated previews, opt the region into `data-ui-loading-region` and drive `aria-busy` from its request. Remote selects own their pending menu state. Keep editable controls visible. Use a localized status name, respect reduced motion and clear each indicator when its request settles, is cancelled or leaves the page.

Same-origin workspace links, Create/Record/detail toolbar actions and GET report forms use `workspace-navigation.js`. Keep the header and sidebar visible beside a blank canvas with one 40px near-black spinner at the top left. Reveal the authorized page when its styles and controls are ready, then let each pending data region show its own spinner. Preserve the native content for recovery and display ready data immediately. Programmatic buttons use `WorkspaceNavigation.navigate(url)`; preserve local table/tab handlers, downloads, modified clicks and dirty-exit confirmation. Explicitly opted-in recoverable forms and eligible settings saves use `data-workspace-submit`, retaining CSRF, submitters and request keys, preventing duplicate sends and never replaying a POST through browser history. Replace only the main content after a settings save, preserve the connected shell, and reveal the notifier immediately without smooth scrolling. Financial mutations keep their existing command/confirmation controllers.

For Submit, Save, downloads and print preparation, keep the visible text beside the spinner. Use the cleanup function returned by `AppLoading.action(control)` when the request settles. Keep icon-only spinners centered. Preserve the existing disabled state, accessible name and retry behavior. Avoid document-wide overlays and interaction locks. Keep report filters with Report controls above KPI cards.

## Responsive And Accessible Checks

- Keep closed profile and notification panels inert. Test opening each panel by keyboard, tabbing into it and returning focus to its trigger with Escape. Give scrollable regions a localized name and keyboard access when their contents cannot be reached otherwise.
- Compare matching states at a recorded viewport, browser scale, language and data set. Distinguish exact color samples from a full screenshot diff. For screen-reader reviews, record the reader, browser, tasks and actual announcements separately from automated accessibility checks. Identify isolated templates and PDF responses separately from live JSPs.

- Check representative widths of 360px, 768px, 1366px and 1920px with long institution/client names and both languages. At 320px check wrapped actions, Refresh with its timestamp and reachable table columns.
- Contain horizontal scrolling inside the table viewport, wide report sheet or zoomed document viewer. The document, workspace, tabs, menus, dialogs and toolbars must fit without clipped labels or overlapping actions. Check positioned screen-reader labels as well as visible children before changing overflow rules.
- Preserve the mobile sidebar, profile/notification dropdowns, visible focus, label associations, and touch-friendly controls. Keep the key loan context near the action at every width.
- Check that every authorized section stays visible when reopening the desktop rail or mobile drawer. Check wrapped section titles, single and multiple notices, severity counts, keyboard expansion and dismissal down to zero.
- Verify [notification placement](#messages-and-notifications) on desktop and mobile, including a wrapped breadcrumb, a register with only a table title and a page without `alerts.jspf`. Test server and dynamic notices on initial load, redirects, in-place navigation, history restoration and failed navigation. At the top of the workspace, check that the first visible notice starts at or below the breadcrumb’s bottom edge, including during entry, expansion and dismissal. Check the rendered layout as well as DOM order.
- Inspect section spacing and field widths as well as page overflow: check panel-to-panel gaps, legend-to-field padding and row-tool separation, including long labels and dynamically added rows.
- Follow the [live verification procedure](references/billing-payments.md#live-verification) and recheck the affected states after fixes. Report limits on coverage.
- For creation flows, also check invalid submissions, value preservation, optional-section errors, dirty Cancel/navigation, Escape and Tab behavior, repeated row add/remove, clean modal reopen, success/X return, and breadcrumb position after scrolling. Keep JSP fragments containing localized text or punctuation explicitly UTF-8.

## Resource details reference (2026-10-20)

- Keep the Details pane header and body free of record action buttons and menus at every width. Use the [details action placement rules](../microfinance-ui-governance/SKILL.md#resource-creation-and-details) for page headers, page footers, and register toolbars.
- Use the supplied classic AWS reference across workspaces: sentence-case 14px breadcrumbs with blue ancestors, gray current item and the official 16px angle-right icon. Preserve sticky position under the measured shared top bar.
- Read-only facts use gray labels, dark values, the official Cloudscape copy icon before copyable values, and blue resource links. Only links opening a separate tab/window receive the official external icon; retain authorized destinations. Supporting-document filenames use the same blue link treatment. Use locally bundled Amazon Ember throughout the application.
- Resource statuses in tables, full details and split panes use the shared console status indicator: no pill/badge fill, a readable label and the official Cloudscape status icon. Success uses the reference green circled tick; errors use red circled X, warnings amber triangle, pending gray clock, stopped gray minus, and progress gray ellipsis. Map the real server state, never infer financial success from missing data.
- Detail pages with multiple sections keep their summary and contextual prerequisites above the shared horizontal tab bar. Match Image 1 with a blue selected label and underline, short vertical dividers and a thin neutral baseline. Keep workspace notices above the page title.
- Tab bars must never scroll at any viewport width. Group related sections into a few meaningful tabs before styling; do not make every section or repeated review its own tab. Stack related named sections within a panel using `data-detail-panel` on its outer group. Use short localized labels, wrapping flex rows and wrapping label text on mobile, with `min-width:0` and `max-width:100%`. Do not use `overflow:auto/scroll`, scrollbar hiding, clipped tabs, scroll arrows, carousels or overflow menus to accommodate excessive tabs. Verify all tabs remain visible and keyboard reachable at 360/768/1366/1920px in English and Kiswahili, including validation reveal, saved-tab restoration and print of all grouped sections.
- **Every UI tab switch must avoid a document reload.** Use in-page panels for loaded content, or bounded authenticated fetches for data-dependent tabs. Retain native nodes, unsaved values, selection/paging context and existing permissions/CSRF; never clone a financial form. Failed tab requests show a local error and retry without location.assign/location.reload. Support keyboard arrows/Home/End, tab/tabpanel roles, ARIA selection, focus and non-scrolling mobile wrapping. Open the affected panel for validation errors and keep all sections available to print.

## Detail identity and breadcrumb placement

Follow the [title and identity rules](../microfinance-ui-governance/SKILL.md#detail-identity-and-breadcrumb-placement). Keep the [workspace order](#messages-and-notifications) when scripts promote a heading or unwrap a panel.
