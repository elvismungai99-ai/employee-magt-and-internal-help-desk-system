# Employee Management & Internal Help Desk System

A full-stack enterprise web application for employee identity & hierarchy management, statutory leave & compensatory-off workflows, multi-stage approvals, internal IT/HR help desk ticketing with SLA monitoring, a searchable knowledge base, and executive governance reporting.

---

## Table of Contents

- [Overview](#overview)
- [System Architecture & Domains](#system-architecture--domains)
- [User Personas & Role Permissions](#user-personas--role-permissions)
- [Frontend Routes & Screens](#frontend-routes--screens)
- [Backend REST API Modules](#backend-rest-api-modules)
- [Security & Validation Controls](#security--validation-controls)
- [Quick Start with Docker (Recommended)](#quick-start-with-docker-recommended)
- [Manual Local Setup (Linux, macOS & Windows)](#manual-local-setup-linux-macos--windows)
- [First Login, HR Admin Bootstrap & Password Policy](#first-login-hr-admin-bootstrap--password-policy)
- [Environment Variables Reference](#environment-variables-reference)
- [Scheduled Engines & Notifications](#scheduled-engines--notifications)
- [Running Tests & Builds](#running-tests--builds)
- [Production Deployment (Render + Vercel)](#production-deployment-render--vercel)

---

## Overview

The platform consolidates HR leave operations and internal support into a single role-based workspace:

- **Identity, RBAC & Organizational Hierarchy**: Self-service registration with HR approval gate, initial HR Admin bootstrap, password change & email token reset (`/forgot-password`), HR Admin user creation/editing, leaver deactivation (session revocation, hierarchy closure, queue removal, ticket re-queueing), department CRUD, and direct/dotted-line reporting hierarchies with cycle prevention.
- **Leave Management & Statutory Compliance**:
  - Upfront annual leave grant (`21.00` days/year with `0.00` monthly double-accrual), Sick (`14.00`), Casual (`5.00`), Maternity (`90.00`, `FEMALE` eligibility), and Paternity (`14.00`, `MALE` eligibility) leave types with same-year parental conflict checks.
  - Calendar-year split deduction across year-end requests (e.g., Dec–Jan), submission-time balance holds (`pendingDays`), half-day support, weekend/Kenyan public holiday exclusion, required medical certificate enforcement (`requiresAttachment`, document type/number/date), and database-level PostgreSQL `btree_gist` overlap prevention (`excl_no_overlapping_active_leave`).
  - **Compensatory Off (Comp-Off / TOIL)** claims stored separately in `comp_off_days` (protected from annual accrual caps) with manager/HR approval.
  - **Leave Encashment** restricted to encashable types (`isEncashable`) with balance holds and non-self HR Admin approval.
- **Internal Help Desk & Knowledge Base**:
  - Automatic category-to-queue routing (`defaultQueue`), agent queue membership management, enforced ticket status transitions (`NEW -> TRIAGED -> IN_PROGRESS -> PENDING_USER -> RESOLVED -> CLOSED` + `REOPENED`), internal vs. public comments, canned responses, and requester-only CSAT ratings.
  - Business-hours SLA calculation using the configured timezone (`APP_TIMEZONE`, default `Africa/Nairobi`) and holiday calendar.
  - Out-of-Office (OOO) ticket handover triggered on the agent's leave start date to an active delegate in the same queue.
  - Role-accessible **Knowledge Base** (`/knowledge-base`) with published articles, category filtering, helpful voting, and HR Admin/Support Agent authoring.
- **Governance, Telemetry & Notifications**: Live in-app notification bell + outbox dispatcher for Email, Slack, and webhooks (marking unconfigured dry-runs as `SKIPPED` rather than `SENT`), CSV exports with formula-injection neutralization, executive analytics, and audit logs.

---

## System Architecture & Domains

```text
[ Frontend: React 18 + TypeScript + Vite 5 + Tailwind CSS (Port 5173) ]
                                  |
                      REST APIs / JWT Bearer + Refresh
                                  |
                                  v
[ Backend: Spring Boot 3.2.3 / Java 21 LTS (Port 8080) ]
  ├── auth/          Login, Register, Bootstrap, Forgot/Reset/Change Password, JWT & Refresh Rotation
  ├── identity/      Users, Roles, Departments, Leaver Deactivation, Reporting Hierarchy, Colleague Summary
  ├── leave/         Leave Requests, Balances, Policies, Comp-Off, Encashment, Calendar, Carryover Engine
  ├── helpdesk/      Tickets, Routing, Queues, Categories, SLA Policies, Canned Responses, Knowledge Base
  ├── notification/  Outbox Dispatcher, SMTP/Slack/Webhook Senders, OOO Ticket Handover
  └── platform/      Executive Analytics, Audit Logs, Scheduled Jobs, CSV Reports, Notifications
                                  |
                                  v
[ Database: PostgreSQL 14+ with btree_gist (Schemas: identity, leave, helpdesk, platform) ]
```

---

## User Personas & Role Permissions

| Role | Primary Responsibilities & Access |
| :--- | :--- |
| **`HR_ADMIN`** | Full administration via tabbed `/admin` console (**People**, **Leave**, **Help desk**, **Reports**, **System**): approve/reject pending registrations, create/edit/deactivate employees, assign managers, adjust balances, manage departments/leave types/policies, configure help desk queues/members/categories/SLAs, review comp-off & encashment claims, trigger accrual/carryover/SLA jobs, export CSVs, and inspect outbox & audit logs. *(Self-approval of own leave/comp-off/encashment is blocked and routed to a secondary approver.)* |
| **`LINE_MANAGER`** | Review, approve, or reject direct-report leave requests and **Compensatory Off** claims in `/approvals` (with required rejection reason), view team leave calendar/capacity, apply for own leave, and use Help Desk & Knowledge Base. |
| **`SUPPORT_AGENT`** | Triage assigned queue tickets in `/agent-queue`, post public replies & internal notes, apply canned responses, manage attachments, transition ticket states, resolve tickets, and author Knowledge Base articles. |
| **`EMPLOYEE`** | View real-time balances, requests, and tickets on `/`, apply for leave/half-day/comp-off/encashment in `/leave`, submit/track/reopen/close/rate own tickets in `/helpdesk`, link own leave to tickets, read `/knowledge-base`, and rotate own password. |

---

## Frontend Routes & Screens

| Route | Allowed Roles | Description |
| :--- | :--- | :--- |
| `/login` | Public | Email/password login with `Keep me signed in` (`localStorage` + multi-tab `BroadcastChannel`/`navigator.locks` refresh) and link to `/forgot-password`. |
| `/register` | Public | Self-registration form (auto-switches to **Initial System Setup** when 0 users exist) with optional Leave Eligibility Profile (`FEMALE`/`MALE`/`OTHER`). |
| `/forgot-password` | Public | Request a 30-minute single-use password reset link/token and complete password reset. |
| `/` | Any authenticated | Personalized Home Hub showing real leave balances, pending requests, open tickets, and role-specific action items (`/home`, `/dashboard`, `/landing`, `/app` redirect here). |
| `/leave` | Any authenticated | **Annual Leave** highlighted first alongside Sick/Casual/Parental cards, leave request & attachment upload/download, Leave Calendar (away-only privacy for non-managers), Comp-Off claims, and Leave Encashment. |
| `/helpdesk` | Any authenticated | Submit tickets, view ticket timeline/comments, upload/download attachments, link own leave dates, close/reopen, and submit 1–5 CSAT ratings. |
| `/knowledge-base` | Any authenticated | Search and browse published guides, vote helpfulness, and create/edit/delete articles (`HR_ADMIN`, `SUPPORT_AGENT`). |
| `/approvals` | `LINE_MANAGER`, `HR_ADMIN` | Approve or reject direct-report Leave Requests and **Pending Compensatory Off Claims** with required rejection reason modal. |
| `/agent-queue` | `SUPPORT_AGENT`, `HR_ADMIN` | Queue-scoped ticket management, internal notes, canned responses, attachment downloads, status transitions, and resolution workflow. |
| `/admin` | `HR_ADMIN` | 5-tab administration workspace (**People**, **Leave**, **Help desk**, **Reports**, **System**). |

*Header utilities across all authenticated pages*: Live **Notification Bell** (`GET /api/notifications/my`), **Change Password** modal, and **Dark Mode** toggle.

---

## Backend REST API Modules

| Controller | Base Path | Scope |
| :--- | :--- | :--- |
| `AuthController` | `/api/auth` | `ping`, `bootstrap-status`, `register`, `login`, `refresh`, `logout`, `change-password`, `forgot-password`, `reset-password` |
| `UserController` | `/api/identity/users` | `me`, directory (`HR_ADMIN`), `colleagues` (minimal summary), pending approvals, approve/reject, admin create/update/deactivate, unlock, reset-password, assign manager |
| `DepartmentController` | `/api/identity/departments` | List, create (`POST`), and update (`PUT`) departments |
| `HierarchyController` | `/api/identity/hierarchy` | Assign direct/dotted-line manager, query manager & subordinates |
| `LeaveTypeController` | `/api/leave/types` | List, create, and deactivate leave types (`requiresAttachment`, `isEncashable`, `eligibleGender`) |
| `LeavePolicyController` | `/api/leave/policies` | List and configure annual allowances, accrual rate, carryover caps & expiry |
| `LeaveBalanceController` | `/api/leave/balances` | Own/employee balances, HR Admin manual balance adjustment, transaction ledger |
| `LeaveRequestController` | `/api/leave/requests` | Submit, cancel, approve/reject, upload/authenticated-download attachments, pending & team queues |
| `CompOffController` | `/api/leave/comp-off` | Claim comp-off for worked non-working days, list own/pending, approve/reject |
| `LeaveEncashmentController` | `/api/leave/encashment` | Submit encashment on encashable types, list own/pending, approve/reject |
| `CalendarController` | `/api/leave/calendar` | Team leave heatmap & Kenyan public holidays (`away` privacy filter for peers) |
| `TicketController` | `/api/helpdesk/tickets` | Create, list mine/queue/all, assign, transition status, resolve/reopen/close, comments, attachments, rate CSAT |
| `HelpdeskTaxonomyController` | `/api/helpdesk` | Queues (`GET`/`POST`), queue members (`POST`/`DELETE`), categories with default queues, SLA policies (`GET`/`POST`/`PUT`) |
| `CannedResponseController` | `/api/helpdesk/canned-responses` | Agent/Admin canned reply templates |
| `KnowledgeBaseController` | `/api/helpdesk/kb` | Article search, CRUD, and helpfulness voting |
| `NotificationController` | `/api/notifications` | User notification feed (`/my`) and mark-read endpoints |
| `AdminAnalyticsController` | `/api/admin/analytics` | Executive KPI summary (`summary`) |
| `AdminJobController` | `/api/admin/jobs` | Accrual, year-end carryover (`carryover`), carryover expiry, and SLA monitor triggers + last-run status |
| `AdminReportController` | `/api/admin/reports` | Neutralized CSV exports (`leave-balances`, `department-absences`, `leave-liability`, `leave-encashment`) |
| `AuditLogController` | `/api/admin/audit-logs` | Paginated security and business audit trail |

---

## Security & Validation Controls

- **Authentication & Sessions**: BCrypt (`strength=12`), short-lived JWT access tokens (`30 min` default) containing `tokenVersion` (incremented on password reset, password change, unlock, or leaver deactivation), SHA-256 hashed single-use refresh tokens with multi-tab reuse grace window (`15s` default; explicitly cleared on `/logout`), and multi-tab frontend coordination (`navigator.locks` + `BroadcastChannel`).
- **Rate Limiting & Proxy Safety**: Progressive exponential backoff keyed by **client IP + account** (`AUTH_BASE_BACKOFF_SECONDS=5`, `AUTH_MAX_FAILED_ATTEMPTS=5`), registration rate limiting counting failures/ceiling without locking out normal traffic (`AUTH_MAX_REGISTRATIONS_PER_IP=100`), and strict `APP_TRUSTED_PROXIES` allowlisting so `X-Forwarded-For` headers cannot be spoofed by untrusted callers.
- **Password Policy (`@StrongPassword`)**: Passwords across registration, admin user creation, change password, and password reset must be **8–72 characters**, contain **no whitespace**, include **uppercase, lowercase, a digit, and a special character**, and not match common weak passwords (e.g., `password123`, `12345678`, `admin123`). Validation errors return specific field failure messages in both `$.message` and `$.data.<field>`.
- **File Uploads & Downloads**: Magic-byte + extension validation (`pdf,png,jpg,jpeg,gif,webp,doc,docx,...`), internal-only attachment path checks (rejecting arbitrary external URLs), and authenticated Blob downloads with RBAC ownership verification.
- **Concurrency Controls**: `PESSIMISTIC_WRITE` row locks on user, leave balance, leave request, comp-off claim, and encashment rows plus PostgreSQL `excl_no_overlapping_active_leave` (`btree_gist` exclusion constraint).

---

## Quick Start with Docker (Recommended)

Run the full stack (**PostgreSQL 16**, **Spring Boot 3 / Java 21**, and **Nginx + React bundle**) without installing Java, Node.js, or PostgreSQL locally:

```bash
git clone https://github.com/elvismungai99-ai/employee-magt-and-internal-help-desk-system.git
cd employee-magt-and-internal-help-desk-system
docker compose up --build
```

- **Frontend**: `http://localhost:5173`
- **Backend API Health**: `http://localhost:8080/api/auth/ping`
- Stop cleanly with `Ctrl + C` (or `docker compose down`).

> **Note:** `docker-compose.yml` enables `pgdata` and `/app/uploads` named volumes for persistent database records and uploaded leave/ticket attachments.

---

## Manual Local Setup (Linux, macOS & Windows)

### Prerequisites
- **JDK 21 LTS** (`java -version` must report `21.x`)
- **Node.js 20+** (`node -v`, Node 22 LTS recommended)
- **PostgreSQL 14+** running on port `5432` (with permission to use/enable `btree_gist`)

### 1. Create the Local PostgreSQL Database
```sql
-- Connect via psql (e.g., `sudo -u postgres psql` on Linux, or `psql -U postgres` on Windows/macOS)
CREATE DATABASE leave_mgt_db;
\c leave_mgt_db
CREATE EXTENSION IF NOT EXISTS btree_gist;
```

> On startup, `DataInitializer` and Hibernate automatically ensure the `identity`, `leave`, `helpdesk`, and `platform` schemas, tables, constraints, roles, departments, Kenyan statutory leave policies (`ANNUAL`, `SICK`, `CASUAL`, `MATERNITY`, `PATERNITY`), public holidays, and default help desk queues/categories/SLAs exist.

### 2. Configure Backend Environment Variables
Copy the example file and update your PostgreSQL credentials (and optional SMTP / `JWT_SECRET`):

- **Linux / macOS:**
  ```bash
  cp backend/.env.example backend/.env
  ```
- **Windows (PowerShell):**
  ```powershell
  Copy-Item backend\.env.example backend\.env
  ```

Minimum `backend/.env` values:
```env
DB_URL=jdbc:postgresql://localhost:5432/leave_mgt_db?currentSchema=identity,leave,public
DB_USERNAME=postgres
DB_PASSWORD=your_local_postgres_password
```
*(In local development, leaving `JWT_SECRET` blank generates an ephemeral signing key on boot; set `openssl rand -hex 32` to keep sessions valid across backend restarts.)*

### 3. Start the Backend (Port `8080`)
- **Linux / macOS:**
  ```bash
  cd backend
  ./mvnw spring-boot:run
  ```
- **Windows (PowerShell):**
  ```powershell
  cd backend
  .\mvnw.cmd spring-boot:run
  ```

Wait for `Started LeaveManagementApplication` and `Seed data initialization completed successfully.`

### 4. Start the Frontend (Port `5173`)
Open a second terminal:
```bash
cd frontend
cp .env.example .env   # optional; defaults proxy /api -> http://localhost:8080
npm install
npm run dev
```

*(Linux/macOS shortcut: once `backend/.env` and PostgreSQL are ready, run `./start-dev.sh` from the repository root to launch both backend and frontend together.)*

---

## First Login, HR Admin Bootstrap & Password Policy

There are **no hardcoded default passwords or pre-seeded user logins** in the repository.

1. Open **`http://localhost:5173/register`**.
2. On an empty database (0 users), registration automatically enters **Initial System Setup** mode.
3. Fill in your details using a compliant password (8–72 chars, uppercase, lowercase, digit, symbol, no spaces) and submit — the first account is created as **`ACTIVE`** with **`HR_ADMIN`** privileges and initialized leave balances.
4. Sign in at **`http://localhost:5173/login`**.
5. Subsequent self-registered users (`EMPLOYEE`, `LINE_MANAGER`, `SUPPORT_AGENT`) start in `PENDING_APPROVAL` until approved under **Administration → People**, or can be created directly as `ACTIVE` via **Administration → People → Create Employee**.

---

## Environment Variables Reference

See [.env.example](./.env.example), [backend/.env.example](./backend/.env.example), and [frontend/.env.example](./frontend/.env.example) for full templates. Key settings:

| Variable | Default | Purpose |
| :--- | :--- | :--- |
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | `localhost:5432/leave_mgt_db` | PostgreSQL JDBC connection & credentials |
| `JWT_SECRET` | *(ephemeral in dev)* | **Required in production** (64-hex / 32+ chars) |
| `JWT_ACCESS_EXPIRATION_MS` | `1800000` | Access token TTL (`30 min`) |
| `JWT_REFRESH_EXPIRATION_MS` | `604800000` | Refresh token TTL (`7 days`) |
| `JWT_REFRESH_GRACE_PERIOD_SECONDS` | `15` | Multi-tab concurrent refresh grace window |
| `APP_TIMEZONE` | `Africa/Nairobi` | Business timezone for SLA target windows & holidays |
| `APP_TRUSTED_PROXIES` | *(empty)* | Comma-separated proxy IPs/CIDRs trusted for `X-Forwarded-For` |
| `FRONTEND_BASE_URL` | `http://localhost:5173` | Base URL used inside password-reset emails |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:5173,...` | Exact allowed frontend origins |
| `REQUIRE_REGISTRATION_APPROVAL` | `true` | Holds non-bootstrap registrations as `PENDING_APPROVAL` |
| `AUTH_MAX_FAILED_ATTEMPTS` / `AUTH_BASE_BACKOFF_SECONDS` | `5` / `5` | Progressive IP+account login backoff parameters |
| `SPRING_MAIL_HOST`, `SPRING_MAIL_PORT`, `SPRING_MAIL_USERNAME`, `SPRING_MAIL_PASSWORD`, `MAIL_FROM` | *(unconfigured)* | Required for live Email notifications & Forgot Password links |
| `SLACK_WEBHOOK_URL` / `WEBHOOK_NOTIFICATION_URL` | *(empty)* | Optional Slack / HTTP notification webhooks |
| `ATTACHMENT_STORAGE_DIR` / `LEAVE_ATTACHMENT_STORAGE_DIR` | `uploads/tickets` / `uploads/leave` | Local/mounted persistent directories for uploads |
| `VITE_API_BASE_URL` | *(empty in Vite dev)* | Frontend API base URL for production/Docker builds |

---

## Scheduled Engines & Notifications

- **Leave Accrual & Year-End Carryover (`BalanceAccrualEngine`)**: Runs scheduled accrual/carryover jobs (also manually triggerable by `HR_ADMIN` under **Administration → System**), crediting eligible policies up to caps without overwriting separate `comp_off_days` balances and recording idempotent transaction entries.
- **SLA Breach Monitor (`SlaMonitorEngine`)**: Polls open tickets on `SLA_MONITOR_RATE_MS` (`60000 ms`), evaluates due timestamps inside business hours/holidays (`APP_TIMEZONE`), flags overdue tickets, and publishes outbox breach events.
- **Out-of-Office (OOO) Sync (`OooSyncHandler`)**: Runs handover/reassignment on an approved leave's **start date** (`syncOnLeaveStartDate`) and validates queue membership for delegates.
- **Outbox Notification Delivery (`NotificationDispatcher` / `NotificationSender`)**: Dispatches notifications for leave submitted/approved/rejected and ticket created/assigned/commented/resolved. When SMTP, Slack, or webhook URLs are not configured, deliveries are logged and marked **`SKIPPED`** (`sentAt = null`) rather than falsely marked `SENT`.

---

## Running Tests & Builds

### Backend Unit, Security & Regression Tests (No Database Required)
Runs all 4 non-DB test classes (`35` tests covering auth resilience, S1–S12 security controls, F1–F12 functional fixes, and Section 4 missing features):

```bash
cd backend
./mvnw test -Dtest=AuthLoginResilienceTest,SecurityFindingsRegressionTest,FunctionalBugsRegressionTest,Section4MissingFeaturesRegressionTest
```
*(Windows PowerShell: `.\mvnw.cmd test -Dtest=AuthLoginResilienceTest,SecurityFindingsRegressionTest,FunctionalBugsRegressionTest,Section4MissingFeaturesRegressionTest`)*

### Full Backend Integration Suite (`134` Tests — Requires Running PostgreSQL)
Covers Phases 1–7, enterprise capabilities, production security/concurrency (`btree_gist`), and all regression suites (identical to [.github/workflows/ci.yml](./.github/workflows/ci.yml)):

```bash
cd backend
./mvnw -B clean test
```

### Frontend Type-Check & Production Bundle
```bash
cd frontend
npx tsc --noEmit
npm run build
```

---

## Production Deployment (Render + Vercel)

This repository includes:
- **`render.yaml`**: Render Docker Web Service blueprint
- **`Dockerfile` & `frontend/Dockerfile`**: Multi-stage hardened production container builds
- **`frontend/vercel.json` & `frontend/nginx.conf`**: SPA routing and security headers (`HSTS`, `CSP`, `X-Frame-Options`, `X-Content-Type-Options`)

Before going live, ensure you configure:
1. Managed **PostgreSQL** with `btree_gist` enabled
2. Persistent `JWT_SECRET`, `FRONTEND_BASE_URL`, `CORS_ALLOWED_ORIGINS`, and `APP_TRUSTED_PROXIES`
3. Live **SMTP** credentials (`SPRING_MAIL_*`) so Forgot Password emails deliver instead of marking `SKIPPED`
4. A persistent disk/volume for `/app/uploads` so uploaded certificates and ticket files persist across deploys

See **[DEPLOYMENT.md](./DEPLOYMENT.md)** for the full Render + Vercel + Neon/Supabase setup guide.
