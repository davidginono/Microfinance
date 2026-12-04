# Bank Disbursement Reconciliation

Open **Financial Reports → Bank Disbursement Reconciliation**. Choose the disbursement date range, optionally select a payment account or enter part of a batch or payment reference, then select **Generate report**. The date range starts at the first of the current month by default. **Edit parameters** keeps the filters for a new run. Paging, drill-down, PDF and print keep the generated report’s recorded cutoff.

Each new row represents one posted queue batch and its cash or cash-equivalent account. Its original payout is the credits less debits to that account in the funding journals. The report total covers every matching batch across all pages. The batch reference uses the number of its first payment voucher with the `BD-` prefix. Search also accepts the earlier UUID-based reference.

Select **Details** to see only the payment vouchers linked to that batch and account, with each Loan ID, client and amount paid. The batch total covers all voucher pages. **Back to summary** restores the filters, page and recorded cutoff. PDF and print follow the open view. Reversals flag the affected batch and voucher without changing the original payout.

Compare the GL total with the bank statement manually. The report does not collect statement amounts, calculate differences or declare a match.

Earlier V198 transfers and their linked vouchers remain available as historical evidence. The queue supplies new records automatically. The report is read-only. Use the existing financial report, loan report and reconciliation claims to view it, and the existing financial export claim for PDF and print. Voucher links require their existing permissions.

## Funding from the queue

Select one or more ready loans. Choose the payment account and enter the external reference when applicable. Preview the totals and first instalments, then confirm. The business date comes from the server, and the agreed repayment schedule determines each loan's first instalment. Attach payout proof on the queue when the ordinary loan requires it. Top-ups, group payouts and special fee-recovery cases use their individual funding flow.

One confirmation writes the batch and each loan's journal, payment voucher and schedule in one transaction. Audit and retries use the original batch identity. Cash movement recorded in the ledger can be compared with external payment evidence separately.

## Direct applications and charges

The branch can enable Direct disbursement in a loan product's workflow settings. Choose a group to send requests and a group to fund them. Staff use Record loan. Only eligible individual products without guarantor, collateral, upload or payout-proof requirements can use this route. Optional approval and verification stages run before payout. For newly sent loans on either route, a current member of the frozen payout group with disbursement permission can post, including the recorder or a reviewer. All ready loans share the disbursement queue.

Record how each supported charge is collected. The approved choice travels with the loan. For an upfront fee, authorized staff record a separate charge receipt from the queue. A deduction comes out of the payout, and a separately received fee stays on its own receipt. A returned application remains in history. The recorder can create a linked corrected request on the same route.

V199 through V203 retain the new rule, batch, receipt and return evidence. Apply these migrations with a verified backup.
