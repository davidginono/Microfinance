# Bank Disbursement Reconciliation

Open **Financial Reports → Bank Disbursement Reconciliation**. The summary has one row for each bank transfer recorded by staff in the current branch. It does not import a bank statement or imply that every bank movement has been recorded.

1. Choose **Record transfer**. Select the actual bank account and enter the bank reference, transfer date, and the location or identifier of the slip or statement evidence. Enter the positive debit from the bank evidence. Leave the debit blank for an unconfirmed instruction.
2. Find and add the posted payment vouchers identified by the bank's payment breakdown, or paste their PV numbers. The numbers must belong to the same branch and bank account. Existing posted loans and newly funded loans use the same process. There is no automatic matching by amount, date or narration.
3. Save and review **Details**. Each voucher shows the loan, client and net amount paid from the selected account. The GL total sums posted bank credits less debits in the original funding journals, including the effects of deducted fees and top-up settlements. The difference is the bank debit less this GL total. Equal amounts do not certify the underlying evidence.
4. To correct the evidence or links, or add a confirmed debit later, use **Edit transfer evidence**. The prior revision is retained. A posted reversal flags the original transfer for review and leaves the original payout visible. A bank return or separate bank fee is a different movement and is outside this disbursement report.

The summary filters by transfer date and bank reference. Details and its return link retain the summary period, search, page and recorded cutoff. PDF and print use the same report scope and cutoff. The summary export covers all matching pages (up to 5,000 transfers). A transfer export includes all its linked PVs (up to 500). Neither output contains navigation links.

Viewing requires FINANCIAL_REPORTS_VIEW, LOAN_REPORTS_VIEW and ACCOUNTING_RECONCILIATION_VIEW. Recording or correcting evidence additionally requires the explicitly assigned BANK_DISBURSEMENT_LINKS_UPDATE permission (Reconciliation / Update). Export requires FINANCIAL_REPORTS_EXPORT. PV links use the existing payment voucher permissions. No new default grant is made.

V198 stores scoped evidence revisions and links. One posted disbursement can belong to only one current transfer. A reference is unique within the institution and bank account among current transfers. No funding, journal, repayment, or bank balance is changed. Existing records are not matched or backfilled automatically. An explicitly selected posting account from the institution's Cash and Bank family can also represent a bank account where the chart uses the general-purpose classification.

## Verification

Disposable PostgreSQL tests post two fee-bearing loans, verify the bank-account total against their PVs, amend the bank evidence, preserve earlier cutoffs, flag a later reversal, and exercise exact retries, rollback, concurrent link attempts, and branch and permission boundaries. MVC tests cover CSRF, failed submissions, and the return query. The shared-shell preview was also checked with synthetic vouchers at phone width, including the Details link and return navigation.
