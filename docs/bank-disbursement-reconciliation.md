# Bank Disbursement Reconciliation

Open **Financial Reports → Bank Disbursement Reconciliation**. Each new row represents one posted queue batch and its Cash and cash equivalents account. Search by batch or external payment reference. Use the report to compare the total with the bank slip, statement, or other external record.

The total comes from the credits less debits to the selected account in the original funding journals. **Details** shows the linked payment vouchers, loans, clients and net amounts. The return link preserves the filters, page and recorded cutoff. A later reversal flags the batch and leaves its original payout visible.

Earlier V198 transfers and their linked vouchers remain available as historical evidence. The queue supplies new records automatically. The report is read-only. Use the existing financial report, loan report and reconciliation claims to view it, and the existing financial export claim for PDF and print. Voucher links require their existing permissions.

## Funding from the queue

Select one or more ready loans. Choose the payment account and enter the external reference when applicable. Preview the totals and first instalments, then confirm. The business date comes from the server, and the agreed repayment schedule determines each loan's first instalment. Attach payout proof on the queue when the ordinary loan requires it. Top-ups, group payouts and special fee-recovery cases use their individual funding flow.

One confirmation writes the batch and each loan's journal, payment voucher and schedule in one transaction. Audit and retries use the original batch identity. Cash movement recorded in the ledger can be compared with external payment evidence separately.

## Direct applications and charges

The branch can enable Direct disbursement in a loan product's workflow settings. Choose a group to send requests and a group to fund them. Staff use Record loan. Only eligible individual products without guarantor, collateral, upload or payout-proof requirements can use this route. Optional approval and verification stages run before payout. For newly sent loans on either route, a current member of the frozen payout group with disbursement permission can post, including the recorder or a reviewer. All ready loans share the disbursement queue.

Record how each supported charge is collected. The approved choice travels with the loan. For an upfront fee, authorized staff record a separate charge receipt from the queue. A deduction comes out of the payout, and a separately received fee stays on its own receipt. A returned application remains in history. The recorder can create a linked corrected request on the same route.

V199 through V203 retain the new rule, batch, receipt and return evidence. Apply these migrations with a verified backup.
