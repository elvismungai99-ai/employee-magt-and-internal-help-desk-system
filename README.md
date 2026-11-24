# Employee Leave Management & Internal Help Desk System

A full-stack enterprise web application for employee management, leave requests and balance tracking, multi-stage approval workflows, and internal IT help desk ticketing with SLA monitoring.

---

## Table of Contents

- [Overview](#overview)
- [System Architecture & Domains](#system-architecture--domains)
- [User Personas & Roles](#user-personas--roles)
- [Technology Stack](#technology-stack)
- [Quick Start with Docker (Recommended)](#quick-start-with-docker-recommended)
- [Manual Local Setup (Windows, macOS & Linux)](#manual-local-setup-windows-macos--linux)
- [First Login & HR Admin Setup](#first-login--hr-admin-setup)
- [Running Tests & Builds](#running-tests--builds)
- [Production Deployment (Render + Vercel)](#production-deployment-render--vercel)

---

## Overview

The system consolidates core employee workflows into a unified platform:
- **Identity & RBAC**: User accounts, registration approval workflow, departments, line manager reporting hierarchy, and role-based permissions.
- **Leave Management**: Statutory and company leave policies, automatic allowance accruals, comp-off and leave encashment claims, conflict detection, and manager/HR approvals.
- **Internal Help Desk**: Support ticket triage, priority levels, queue management, agent assignment, canned responses, CSAT ratings, and SLA breach monitoring.
- **Out of Office (OOO) Integration**: When an agent's leave is approved, open tickets are automatically re-routed to active team members.
- **Security & Governance**: BCrypt password hashing, short-lived JWT access tokens with refresh token rotation and reuse detection, IP rate limiting, magic-byte file upload validation, CSV formula-injection neutralization, and audit logs.

---

## System Architecture & Domains

```text
[ Frontend: React 18 + TypeScript + Vite (Port 5173) ]
                          |
                    REST APIs / JWT
                          |
                          v
[ Backend: Spring Boot 3 / Java 21 LTS (Port 8080) ]
  ├── auth/            (Authentication, JWT & Bootstrap)
  ├── identity/        (Users, Roles, Departments & Hierarchy)
  ├── leave/           (Leave Requests, Balances, Policies & Accrual Engine)
  ├── helpdesk/        (Tickets, Queues, Categories & SLA Monitor)
  ├── notification/    (Email, Slack, Webhooks & OOO Sync)
  └── platform/        (Executive Analytics, CSV Reports, Audit Logs & Outbox)
                          |
                          v
[ Database: PostgreSQL 14+ (Schemas: identity, leave, helpdesk, platform) ]
```

---

## User Personas & Roles

1. **HR Admin (`HR_ADMIN`)**
   - Full system administration: approve/reject new registrations, assign managers, unlock accounts / reset passwords, configure leave policies and help desk taxonomy, export CSV reports, monitor scheduled jobs, and review audit logs.
   - **First-user bootstrap**: On a fresh database with zero users, the **very first registered account** is automatically activated as `HR_ADMIN`.
2. **Line Manager (`LINE_MANAGER`)**
   - Review and approve or reject leave requests from direct reports and view team leave capacity.
3. **Support Agent (`SUPPORT_AGENT`)**
   - Triage assigned help desk queues, post internal notes, resolve tickets, and meet SLA targets.
4. **Employee (`EMPLOYEE`)**
   - View leave balances, apply for leave/comp-off/encashment, and submit/track internal help desk tickets.

---

## Technology Stack

### Backend
- **Language**: Java 21 LTS
- **Framework**: Spring Boot 3.2.3
- **Security**: Spring Security, JWT (`jjwt 0.12.6`), BCrypt, magic-byte upload validation
- **Persistence**: Spring Data JPA, Hibernate, PostgreSQL JDBC Driver
- **Build Tool**: Maven Wrapper (`backend/mvnw`, `backend/mvnw.cmd`)

### Frontend
- **Framework**: React 18 with TypeScript
- **Build Tool**: Vite 5
- **Styling**: Tailwind CSS
- **HTTP Client**: Axios (with automatic silent token refresh)

### Database
- **Engine**: PostgreSQL 14+ (tested on PostgreSQL 16 & 18)
- **Schemas**: `identity`, `leave`, `helpdesk`, `platform` *(created and seeded automatically on first backend startup)*

---

## Quick Start with Docker (Recommended)

The fastest way to run the entire stack locally on **Windows, macOS, or Linux** without installing Java, Node.js, or PostgreSQL on your machine:

### Prerequisites
- [Docker Desktop](https://www.docker.com/products/docker-desktop/) (or Docker Engine + Compose plugin)

### Run
```bash
git clone https://github.com/elvismungai99-ai/employee-magt-and-internal-help-desk-system.git
cd employee-magt-and-internal-help-desk-system
docker compose up --build
```

- **Frontend**: `http://localhost:5173`
- **Backend API Health**: `http://localhost:8080/api/auth/ping`

When finished, stop everything cleanly with `Ctrl + C` (or `docker compose down`).

---

## Manual Local Setup (Windows, macOS & Linux)

### Prerequisites
- **JDK 21 LTS** (`java -version` must report `21.x`)
- **Node.js 20+** (`node -v`, Node 22 LTS recommended)
- **PostgreSQL 14+** running locally on port `5432`

### 1. Create the Local PostgreSQL Database
Create an empty database named `leave_mgt_db` (ensure your PostgreSQL user owns it or has `CREATE` privilege on the database):

```sql
-- Connect via psql (e.g. `sudo -u postgres psql` on Linux, or `psql -U postgres` on Windows/macOS)
CREATE DATABASE leave_mgt_db;
```

> **No manual SQL import is needed.** On first startup, the Spring Boot backend automatically creates the `identity`, `leave`, `helpdesk`, and `platform` schemas, builds all tables, and seeds roles, permissions, departments, statutory leave policies, and help desk queues/SLAs.

### 2. Configure Backend Environment Variables
Copy the example file and set your local PostgreSQL username and password:

- **Linux / macOS:**
  ```bash
  cp backend/.env.example backend/.env
  ```
- **Windows (PowerShell):**
  ```powershell
  Copy-Item backend\.env.example backend\.env
  ```

Open `backend/.env` and update `DB_USERNAME` and `DB_PASSWORD` to match your local PostgreSQL credentials:
```env
DB_URL=jdbc:postgresql://localhost:5432/leave_mgt_db?currentSchema=identity,leave,public
DB_USERNAME=postgres
DB_PASSWORD=your_local_postgres_password
```
*(In local development, `JWT_SECRET` may be left blank to use an ephemeral key, or set with `openssl rand -hex 32` for persistent sessions across restarts.)*

### 3. Start the Backend (Port 8080)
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

### 4. Start the Frontend (Port 5173)
Open a second terminal:
```bash
cd frontend
npm install
npm run dev
```

*(Linux/macOS shortcut: After setting up `backend/.env`, you can also launch both backend and frontend together from the repository root with `./start-dev.sh`.)*

---

## First Login & HR Admin Setup

There are **no hardcoded default passwords** in the codebase.

1. Open **`http://localhost:5173/register`** in your browser.
2. On an empty database, the registration page automatically enters **Initial System Setup** mode.
3. Fill in your details and click **Create HR Admin Account**.
   - The first registered user is automatically activated (`ACTIVE`) and granted the **`HR_ADMIN`** role with initialized leave balances.
4. Sign in at **`http://localhost:5173/login`** with that account.
5. Any additional users who register later (`EMPLOYEE`, `LINE_MANAGER`, or `SUPPORT_AGENT`) will start as `PENDING_APPROVAL` until you approve them from the **Administration** dashboard (`/admin`).

---

## Running Tests & Builds

### Backend Unit & Security Tests (No Database Required)
```bash
cd backend
./mvnw test -Dtest=AuthLoginResilienceTest
```
*(On Windows: `.\mvnw.cmd test -Dtest=AuthLoginResilienceTest`)*

### Full Backend Integration Suite (Requires Running Local PostgreSQL `leave_mgt_db`)
```bash
cd backend
./mvnw test
```

### Frontend Type-Check & Production Build
```bash
cd frontend
npx tsc --noEmit
npm run build
```

---

## Production Deployment (Render + Vercel)

This repository includes a Render Blueprint (`render.yaml`), multi-stage hardened Dockerfiles (`Dockerfile`, `frontend/Dockerfile`), and Vercel SPA/security headers (`frontend/vercel.json`).

See **[DEPLOYMENT.md](./DEPLOYMENT.md)** for the full step-by-step guide to deploying with **PostgreSQL (Neon / Supabase / Render)**, **Render**, and **Vercel**.
