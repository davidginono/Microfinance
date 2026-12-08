# Microfinance Loan Management System

Staff use this application to record clients, loans and signed agreements, review loans through configured staff groups, and manage disbursements, repayments and accounting. Supported reporting includes loan registers, portfolio reports and financial statements. Institutions and branches scope staff access.

The application uses Java 25, Spring Boot, Spring MVC with JSP, Spring Security form login with sessions and CSRF, PostgreSQL and Flyway.

## Run locally

Provision PostgreSQL and set the datasource URL, username and password through the environment. See [fresh deployment and first sign-in](docs/fresh-deployment-onboarding.md) for bootstrap setup and [Docker setup](README.Docker.md) for the container workflow.

```powershell
mvn spring-boot:run
```

Open [staff sign-in](http://localhost:8080/login) or [platform administrator sign-in](http://localhost:8080/system-admin/login). Institution staff enter their assigned branch. Authorized staff record clients under `/finance/clients/onboarding` and loans under `/finance/loan-records`.

## Working on the application

- [Staff accounting, approval and access](docs/staff-only-accounting.md)
- [Group loans and signed agreements](docs/simple-group-loans.md)
- [Core accounting vouchers](docs/core-accounting-vouchers.md)
- [Accounting and reporting checklist](docs/accounting-report-builder-checklist.md)
- [Verification](TESTING.md) and [load tests](load-tests/README.md)
- [Repository conventions](AGENTS.md)
