# Production Deployment Guide (PostgreSQL + Render + Vercel)

This project is pre-configured for **Render** (Spring Boot 3 / Java 21 LTS Docker backend) and **Vercel** (React / Vite frontend), backed by a persistent managed **PostgreSQL** database.

---

## 1. Provision a Persistent PostgreSQL Database (Recommended: Neon or Supabase)

> **Important:** Render's Free PostgreSQL tier deletes databases after 30 days. Use a free non-expiring PostgreSQL provider such as **[Neon](https://neon.tech)** or **[Supabase](https://supabase.com)** (or a paid Render Postgres instance).

1. Create a new PostgreSQL project/database (e.g., `leave_mgt_db`).
2. Copy the connection string (`postgresql://user:password@host/dbname?sslmode=require`).
3. Append `&currentSchema=identity,leave,helpdesk,platform,public` if not already present:
   ```text
   postgresql://USER:PASSWORD@HOST/DBNAME?sslmode=require&currentSchema=identity,leave,helpdesk,platform,public
   ```
   *(The backend automatically creates the `identity`, `leave`, `helpdesk`, and `platform` schemas, tables, roles, departments, Kenyan statutory leave policies, and help desk taxonomy on first boot.)*

---

## 2. Deploy the Backend on Render

You can deploy either via the included **`render.yaml`** Blueprint (**New → Blueprint** in Render) or update your existing **`employee-magt-and-internal-help-desk-system`** Docker Web Service:

1. **Settings:**
   - **Runtime:** Docker
   - **Dockerfile Path:** `./Dockerfile`
   - **Health Check Path:** `/actuator/health`
2. **Environment Variables (Required):**
   | Variable | Value |
   |---|---|
   | `RENDER` | `true` |
   | `PORT` | `8080` |
   | `DATABASE_URL` | Your Neon / Supabase / Render PostgreSQL `postgresql://...` URL |
   | `JWT_SECRET` | Generate a 64-char hex secret (`openssl rand -hex 32`) — **mandatory in cloud** |
   | `JWT_ACCESS_EXPIRATION_MS` | `1800000` (30 minutes; frontend refreshes automatically) |
   | `FRONTEND_BASE_URL` | `https://employee-magt-and-internal-help-des.vercel.app` |
   | `CORS_ALLOWED_ORIGINS` | `https://employee-magt-and-internal-help-des.vercel.app` |
   | `CORS_ALLOWED_ORIGIN_PATTERNS` | `https://*.vercel.app` |
   | `REQUIRE_REGISTRATION_APPROVAL` | `true` |
   | `SEED_ADMIN_USER` | `false` |
3. Click **Manual Deploy → Deploy latest commit**.
4. Verify backend health:
   ```bash
   curl https://<your-render-service>.onrender.com/api/auth/ping
   ```

---

## 3. Deploy the Frontend on Vercel

1. In **Vercel → Project Settings → General**, set **Root Directory** to `frontend`.
2. In **Vercel → Settings → Environment Variables**, set:
   | Variable | Value |
   |---|---|
   | `VITE_API_BASE_URL` | `https://<your-render-service>.onrender.com` *(no trailing slash)* |
3. Trigger a redeploy on Vercel. `frontend/vercel.json` automatically configures SPA routing and production security headers (`HSTS`, `CSP`, `X-Frame-Options`, `X-Content-Type-Options`).

---

## 4. Bootstrap Your First HR Administrator

1. Open `https://<your-vercel-app>.vercel.app/register`.
2. Because the new database has 0 users, `/register` automatically enters **Initial System Setup** mode.
3. Create your first account — it is activated immediately with the **`HR_ADMIN`** role and full administrative privileges.
4. All subsequent employee registrations will require HR Admin approval before sign-in.
