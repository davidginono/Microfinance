# Testing

Run `mvn clean verify` from a directory that has no running application. Run the browser-side checks with `npm ci` and `node --test src/test/js/*.test.cjs`.

The Java tests cover claims and scope, staff loan recording, configured review and disbursement, repayments, accounting, and JSP compilation. PostgreSQL tests marked with an environment variable require an isolated test database. Check each test's `@EnabledIfEnvironmentVariable` for its connection setting before running it.

## Staff smoke checks

- Sign in and out through the staff and platform login pages.
- Open `/admin/dashboard`, `/admin/users`, and `/admin/settings-controls` with the required claims. Check Create and Edit Loan Product, including the Approval Workflow.
- Open `/finance/clients/onboarding`, `/finance/loan-records`, and the applicable review, disbursement and repayment workspaces. Check access with different institution and branch assignments.
- Verify retired borrower, manager and board routes stay unavailable, including direct GET and POST requests.
- Check sidebar navigation, profile and notification controls, and workspace overflow at mobile and desktop widths.

Run authenticated benchmarks against an isolated deployment with staff access configured. See [load tests](load-tests/README.md).
