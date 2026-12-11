# Image 1 visual checks

Use the AWS Billing and Cost Management **Payments due** screenshot as the visual reference for authenticated Microfinance workspaces. These checks describe the reference without requiring the original chat attachment. Compare the rendered screen after fonts, feature styles and workspace controls are ready.

For a standalone list use the [EC2 register and pane checks](../../microfinance-table-standard/SKILL.md#single-table-workspaces). The card and table measurements below apply to embedded sections. Use the [column interaction checks](#column-interaction-checks) for both layouts.

## Compare the layout

At approximately 1280 CSS pixels wide, open the sidebar and compare the following edges at normal zoom. The measurements describe desktop proportions. Use shared tokens and responsive layout instead of fixed page coordinates.

| Area | What to look for |
| --- | --- |
| [Navigation](../SKILL.md#sidebar-and-workspace) | The open rail occupies about 276px. The title, static group labels and links start about 24px from its left edge. Active text is bold blue on the same light surface. Only the whole rail has a collapse control. |
| [Workspace feedback](../SKILL.md#messages-and-notifications) | The sticky breadcrumb comes first even when cropped out of a reference. The first notice and the card share their outer edges, about 24px inside the desktop workspace. A single notice has no summary. Multiple notices show shallow layers and a centered count toggle at the lower edge. The toggle must clear the text, actions and following content. |
| [Cards](../SKILL.md#surfaces-and-typography) | A single light 1px outline with 2px corners surrounds a white surface. The heading starts 12px down and 20px in on desktop. Check bold 20px type on a 26px line, aligned with the content. Check each nested section for doubled borders, padding or shadows. |
| [Tables](../../microfinance-table-standard/SKILL.md#tables-inside-cards) | The register title and muted count sit opposite compact commands. The labeled search and pager occupy the next row. Compare their left edges with the inner viewport. Look for short header dividers, thin row rules and a continuous blue selection outline on pale blue. Only the rows and their aligned headings move sideways. |
| [Buttons and refresh controls](../SKILL.md#buttons-and-refresh-controls) | Desktop toolbar actions share a 32px height, 4px corners and 8px gaps. The two-line Last updated caption stays together with its square Refresh button. Check that wrapped mobile actions remain reachable. |
| Table settings | On a standalone list and a table inside a card, check the gear at desktop and mobile widths. The toolbar surface shows through the borderless button at rest and on hover. A single 1px vertical line separates it from the pager. Tab to the gear, open Preferences with Enter, then press Escape and check that focus returns to the gear. |
| Forms and details | Keep the distinct task heading above the cards. Check the last card and unframed form actions below the fold. Related facts share one surface. On tabbed pages check the active blue underline, wrapping, keyboard focus and validation reveal. |

Check computed styles and bounding boxes if a screen differs. Inspect the owning CSS, JSP include and any script that moves or regenerates nodes. Remove the conflicting rule or wrapper at its source. Avoid adding a second theme or per-page copies of shell controls.

## Live verification

1. Map each changed JSP to its route, role and state. For a shared change include affected page types such as a register without a separate heading, form, detail, dashboard and recovery page. Check the running build serves the changed markup and assets. For an unreachable local URL, confirm the server, port and current build, then retry in a fresh tab.
2. Use an authorized signed-in session or normal sign-in with scoped test accounts and populated synthetic records in an isolated environment. Preserve claims, branch scope and CSRF. Avoid changing real records to create a screenshot. Confirm the expected record and controls are visible. A login redirect, denial, empty picker or spinner cannot establish populated coverage.
3. Inspect desktop and mobile renders, including below the fold. Follow the [responsive checks](../SKILL.md#responsive-and-accessible-checks). Include long English and Kiswahili text. Compare the document and `.shell-main` scroll widths with their client widths. Scroll wide data locally and verify the first and last values remain reachable.
4. Revisit the changed state through a fresh load and in-place navigation. Check Back, refresh, validation or retry where applicable. For shell changes exercise zero, one and multiple notices, expand and dismiss them, and reopen the sidebar. With the workspace at the top, the first visible notice must start at or below the bottom of the wrapped breadcrumb. Check again during animation and after navigation.
5. After each fix, repeat the original steps with the same role, state and width and confirm the defect is gone. Record the JSP or route, role, data state, viewport and result. Distinguish live routes, test-only previews and unverified pages. Report blockers explicitly. Keep private screenshots, test credentials, diagnostic routes and temporary fixture files out of commits.

## Column interaction checks

Use the [Cloudscape column interactions](../../microfinance-table-standard/SKILL.md#cloudscape-column-interactions) on an eligible standalone register and an embedded table when changing shared controls. Check the CSS and JavaScript loaded by the authenticated page, including versioned asset URLs.

1. Drag the divider beside a sortable heading. Measure the header and body cell before and after. Away from the minimum and the flexible last column, both should move by the drag distance. Cancel a second drag and confirm the previous width returns. Check that sorting, selection and the details pane stay unchanged.
2. Use keyboard focus, arrow keys, step controls and Escape. On a touch-enabled browser, drag and then tap the same divider. A tap should open the controls once, including when the browser synthesizes a click after pointer release. Test the adjacent sort caret separately.
3. Pin columns on both sides, reorder and hide a resized column, then show it again. Check alignment at both scroll extremes with wrapping, stripes, both densities and a resized details pane. Check saved widths after row refresh, sorting, paging, reload and a language change. Verify both Cancel and Confirm when resetting widths.
4. On complete data, use repeated primary values and distinct secondary amounts. Verify priority badges, tie-breakers, removal, clearing and stable totals. On a paged register, verify ordering across a page boundary with filters and scope preserved. Keep missing amounts distinct from zero.
5. Check 360px, 768px, 1366px and 1920px with long English and Kiswahili labels. Verify usable scrolling between pinned columns, reachable values, visible focus, and no document overflow or white backing on standalone tables.

## Scroll and refresh checks

Use a populated [standalone register](../../microfinance-table-standard/SKILL.md#single-table-workspaces) such as Event Log and an eligible embedded table. Choose enough rows and columns to overflow the viewport. On a shared change include the applicable report and external editor paths.

1. Pin leading and trailing columns. At the top, check for a clear lower header edge. Scroll partway down a row. Its text should pass behind the opaque header, with a shadow below the header group. Compare the header top with the viewport top, allowing for any configured offset. Return to the top and check the shadow disappears.
2. Scroll horizontally from start through middle to end. Compare the left or right edges of each pinned heading with its body cells. Only the inner boundary covering offscreen content should cast a shadow on each side. Check that the first and last values remain reachable. Select a row and inspect the blue outline through the pinned cells. Repeat after dragging a column and resizing the open pane.
3. Hold a table GET pending in a test browser. Confirm one accessible spinner below the headings, stationary controls and an unchanged `time.dateTime`. Release the response and verify the instant advances. Let the relative text age past a minute without another request. The stored instant must stay fixed. Confirm a sibling table's time is unchanged.
4. Fail or cancel a read and check retained rows, timestamp and spinner cleanup. Retry a failed read and confirm the time advances only after the successful result. For separately loaded rows check that no time appears before the first success. Check reduced motion, both languages and the absence of a loader-style preference.
5. On Staff Analytics, refresh twice with the same applied dates and scope. Check both requests reach the server, the visible dates remain populated and the URL preserves the ISO date values. After workspace navigation and Back, check for duplicate controls, clocks or request handlers. Repeat the mobile layout check at 320px.

## Regression tests

Run the relevant suites from the repository root with the project’s Node dependencies installed. For a change spanning the shell, forms and tables, run the full group below. Add a focused behavior test for a recurring defect where practical. Browser review is still needed for JSP rendering, spacing, clipping and color.

```sh
node --test --test-concurrency=1 src/test/js/shell-navigation.test.cjs src/test/js/shell-breadcrumbs.test.cjs src/test/js/notification-display.test.cjs src/test/js/workspace-navigation.test.cjs src/test/js/console-resource-details.test.cjs src/test/js/resource-table-title.test.cjs src/test/js/resource-table.test.cjs src/test/js/ui-loading.test.cjs src/test/js/receipt-batch-validation.test.cjs src/test/js/accounting-form-ux.test.cjs
```
