# Overdue penalties

## Set up a loan product

In **Configurations & Controls → Loan Products**, create or edit a product. On **Repayment & Charges**, turn on **Enable late penalties**. Choose the whole loan or individual instalments. Fixed charges use TZS. A percentage requires a rate and a base of overdue principal or overdue principal plus unpaid due interest. Extra days, a total TZS limit and repeat charging each have their own switch. Repetition follows the weekly or monthly repayment frequency.

**Accounting Setup → Approval workflows → Late loan penalties** has separate lists for posting and resuming. Each step needs a group and a number of different people. Save both lists on the workflow page. Save penalty amounts and accounts on the loan product. Under **Map to COA accounts**, choose an active asset with the fee receivable purpose and an active posting income account. Product terms apply to the institution. Each branch needs its own verification lists.

Existing loan products start with late penalties off. Use an approved policy and the terms of the signed agreement. No rate, limit, group, account or staff permission is seeded.

## Staff access

Assign claims explicitly through staff permissions. Existing staff, branch and workspace checks apply to each operation.

| Staff task | Required claims |
| --- | --- |
| Manage penalty pricing | LOAN_PENALTIES_CONFIGURE, LOAN_PRODUCTS_CONFIGURE and ACCOUNTING_ACCOUNTS_UPDATE, plus the usual loan product view and create or update permissions |
| Manage penalty reviewers | APPROVAL_WORKFLOWS_VIEW, APPROVAL_WORKFLOWS_CONFIGURE, LOAN_PENALTIES_CONFIGURE, APPROVAL_FLOW_VIEW and APPROVAL_FLOW_CONFIGURE |
| Open the register or history | LOAN_PENALTIES_VIEW |
| Submit an assessment | Register access and LOAN_PENALTIES_CREATE |
| Decide a posting request | Register access, LOAN_PENALTIES_VERIFY and the current group |
| Stop immediately | Register access and LOAN_PENALTIES_STOP |
| Ask to resume | Register access and LOAN_PENALTIES_RESUME |
| Decide a resume request | Register access, LOAN_PENALTIES_RESUME_VERIFY and the current group |
| Correct a posted assessment | Register access and LOAN_PENALTIES_REVERSE |
| View the stoppage report | FINANCIAL_REPORTS_VIEW and LOAN_REPORTS_VIEW |
| PDF or print | Both report view claims and FINANCIAL_REPORTS_EXPORT |

## Record and review a loan

On **Loan details → Charges**, a configured product shows the terms and asks whether the signed agreement allows the penalty. No excludes the loan. Yes requires the agreement reference and clause. Use a paper reference or select **Use an attached PDF** and enter its exact file name. Add the signed PDF under Attachments. The server checks that a single matching PDF belongs to the loan. Staff must verify its contents.

The loan stores the terms, account IDs, repayment frequency and evidence with the assessed contract. Loan reviewers can see the agreement. Existing contracts and customised loans do not acquire penalties through product updates. The repayment estimate excludes contingent penalties.

## Post, stop, resume and correct

1. In **Loan Accounting → Overdue penalties → Eligible loans**, open the Loan ID. The calculation shows dates, bases and amounts. The preview checks the recorded schedule, effective payments, reversals, interest exclusions and waivers. Inspect the evidence and confirm the institution did not cause the delay before sending.
2. **To verify** shows pending posting and resumption requests. The requester cannot decide. Each verifier must be active, authorized, in the current group and independent. A person can decide once per request. New requests use the branch's latest steps. In-flight requests keep their recorded revision. A rejection needs a reason.
3. The last posting decision creates a balanced journal on the decision date in an open period. The debit is penalty receivable and the credit is penalty income. A changed balance cancels an open assessment. Refresh the preview before starting again.
4. Open the loan's **Penalty history** to stop immediately with a reason and optional reference. Stopping cancels pending assessments. Prior posted amounts remain payable. **Stopped** lists open stops. Submit a resume request and have it independently verified. Repetition keeps its original calendar and skips missed dates before resumption.
5. Under **Posted**, an independent staff member may reverse a complete posting with a reason. Reverse dependent receipts first. A reversal retains the original dates and journal links. It does not automatically bill the corrected dates again.

The first assessment date is the day after the due date and any extra days. Each amount rounds to TZS cents, half up. Penalties never compound. An unpaid whole-loan period continues while the selected overdue balance stays positive. A cure discards earlier unposted dates. The cap uses net posted amounts, so paying penalties does not reopen the limit. Receipts allocate to due interest, ordinary charges, oldest posted penalties and principal in that order. Payoff includes outstanding posted penalties.

## Report and deployment

Open **Financial Reports → Penalty Stoppage Report**. Search by date range, client or Loan ID, product, status and stopping staff member. Rows show overlapping stops as known at the recorded cutoff. Counts use distinct loans in each category. Days exclude the resume date and are clipped to the chosen range. Same-day stops remain visible with zero days. PDF and print preserve the filters and cutoff. Use at most 366 days and 2,000 exported rows.

Apply Flyway V208 and V209 from a verified backup during a controlled deployment. Test migrations only on an isolated database. Run the penalty calculator tests, the loan-recording PostgreSQL penalty workflow, shared JSP compilation and the loan product editor JavaScript tests before rollout. Confirm the institution's approved terms, account mappings, staff assignments and agreement evidence before enabling charges.
