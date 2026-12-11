# 🧸 The Baby-Simple Story of Your `docker-compose.aws.yml`

## 🎬 The Big Picture First

> **This is the twin sibling of `docker-compose.oracle.yml`.** Same mall, same 6 shops, same hallways, same lockers. **One crucial difference:**
>
> - **Oracle mall** = *"We order boxes from the **warehouse** (GHCR). When they arrive, we assemble the shops from them."* → `pull`
> - **AWS mall** = *"We **build the boxes right here on-site** with our own tools."* → `--build`
>
> **In the YAML, this shows up as: no `image:` lines.** Look at `discovery-service`:
> - **Oracle:** `build: ./discovery-service` **+** `image: ghcr.io/.../discovery-service:latest`
> - **AWS:** `build: ./discovery-service` **(no `image:` at all)**
>
> That's it. **That one deleted line per service is the entire difference** between the two files. Everything else is structurally the same, with `.env.oracle` → `.env.aws` string swaps.

### 🧠 WHY that line is missing (this is the whole lesson)

> 🏠 **Analogy:** *"At the AWS mall, we **bake the cake in the mall's own kitchen** (`--build`) instead of having it **trucked in pre-baked from a warehouse** (`pull`). If we don't order from a warehouse, we don't need a **warehouse address sticker** (`image: ghcr.io/...`) on the box. The mall gives it a **local name tag** instead — like `microservices-aws-user-service:latest` — good enough for internal use."*

🔧 **Technical — what Compose does when `build:` exists but `image:` doesn't:**
- Compose **auto-tags** the built image as **`<project_name>-<service_name>:latest`** — e.g., `microservices-aws-user-service:latest`.
- That tag lives **only on the local EC2 instance**. It is **never pushed** to any registry. It's just a **local label** so Docker can find "the image we built last time."
- **`docker compose up --build`** forces a **rebuild** on every deploy → old image becomes dangling → **`docker image prune -f`** cleans it up (that's why that line exists in your AWS deploy script!). ⭐

**When `image:` IS present alongside `build:`** (the Oracle pattern), Compose **tags the built image with that registry name** — so it *could* be pushed. But in the Oracle file, the deploy does `pull` (not `build`), so it **fetches the pre-built image** from GHCR instead. **That's the "build once, deploy many" pattern.** In AWS, you have "build on the box" — simpler, but slower and less reproducible.

Now let's do the line-by-line.

---

# 📜 PART 1 — LINE-BY-LINE BREAKDOWN

## Line 1
```yaml
name: microservices-aws
```
- 🏠 **Analogy:** *"This mall is called **'AWS Plaza'**, not 'Oracle Plaza'."*
- 🔧 **Technical:** The **Compose project name**. Docker uses it as a prefix for every resource it creates:
    - Containers: `microservices-aws-postgres-1` (but overridden by `container_name` below — see gotcha)
    - Networks: `microservices-aws_platform`
    - Volumes: `microservices-aws_postgres-data`
    - Built images: `microservices-aws-user-service:latest`, `microservices-aws-discovery-service:latest`, etc. ⭐ **← This is the auto-tagging behavior in action.**
- 🔑 **Compose project** = an isolated namespace. Lowercase, `[a-z0-9][a-z0-9_-]*`.

---

## Line 2
```yaml
services:
```
- 🏠 **Analogy:** *"Here's the **list of shops** — same six as the Oracle mall."*
- 🔧 **Technical:** Top-level key for all container definitions. **No `version:` key** (Compose V2 deprecated it — correct). ✅

---

# 🗄️ SHOP #1 — The Database (`postgres`)

## Lines 3–8
```yaml
  postgres:
    image: postgres:17-alpine
    container_name: ms-postgres
    restart: unless-stopped
    environment:
```
- 🏠 **Analogy:**
    - `image: postgres:17-alpine` = *"Stock the shop with **PostgreSQL 17** in the tiny **Alpine** packaging."* ⚠️ **Note: no `build:` here** — this image is **pulled from Docker Hub**, not built. Every other service is built locally; this one isn't. That's **correct** — you don't want to build postgres from scratch.
    - `container_name: ms-postgres` = *"Paint **'ms-postgres'** on the door"* (vs the default `microservices-aws-postgres-1`).
    - `restart: unless-stopped` = *"Reopen if it crashes, unless the manager explicitly locked it."*
- 🔧 **Technical:** All identical to Oracle — see my Oracle breakdown for the full deep-dive. Key points:
    - **`postgres:17-alpine`** = official image, v17, Alpine Linux base (~5 MB vs ~80 MB Debian). Uses **musl libc**.
    - **`restart: unless-stopped`** = restart on crash/reboot/daemon restart, unless manually stopped. **Best choice for production.**
    - **`container_name:`** = ⚠️ **fixed name → can only run ONE container of this service.** Fine for a single-VM deploy, incompatible with scaling.

---

## Lines 9–11 (identical to Oracle except the error text)
```yaml
      POSTGRES_USER: ${DB_USER:-postgres}
      POSTGRES_PASSWORD: ${DB_PASSWORD:?DB_PASSWORD is required - pass --env-file .env.aws}
```
- 🏠 **Analogy:**
    - `POSTGRES_USER: ${DB_USER:-postgres}` = *"The boss's name — or **'postgres'** if none is written (`:-` = pocket default)."*
    - `POSTGRES_PASSWORD: ${DB_PASSWORD:?DB_PASSWORD is required - pass --env-file .env.aws}` = *"The **secret handshake** — if the boss **forgot to write it, SHUT THE MALL DOWN and shout this exact message** (`:?`)."*
- 🔧 **Technical:** Interpolation forms — same as Oracle:
    - **`:-`** = default if unset **or empty**.
    - **`:?`** = **hard fail** with the given message if unset **or empty**.
    - The **only difference from Oracle** is the error text now says `.env.aws`. 🎯 **This is deliberate** — because the AWS deploy script asserts `test -f .env.aws`. If someone runs the AWS compose file without `--env-file .env.aws`, they get a **self-documenting error** pointing at the **right file** for **this** environment. ⭐ **Never copy-paste this text without updating it.**
- 🔑 **`--env-file`** = file for `${VAR}` interpolation. **`environment:`** = env vars **inside** the container. **`.` in `.env.aws`** = convention for environment-specific secrets files (gitignored).

---

## Lines 12–14 (identical)
```yaml
    volumes:
      - postgres-data:/var/lib/postgresql/data
      - ./docker/postgres/init:/docker-entrypoint-initdb.d:ro
```
- 🏠 **Analogy:**
    - **Line 1:** *"Give postgres a **permanent locker** (`postgres-data`), mounted at its **filing cabinet** (`/var/lib/postgresql/data`). Data survives container recreation."* ⭐ **Critical — without this, `docker compose down` = data gone.**
    - **Line 2:** *"Mount a **tray of pre-made recipes** (`./docker/postgres/init/`) at `/docker-entrypoint-initdb.d`, **read-only** (`:ro`). The chef reads them **only on first startup**."*
- 🔧 **Technical:**
    - **`postgres-data`** = named volume (survives). **`./docker/postgres/init`** = bind mount (you edit on host).
    - **`/var/lib/postgresql/data`** = the **official postgres data dir** (matches `PGDATA`). ⚠️ Mounting **elsewhere** without setting `PGDATA` → **data loss** (postgres writes inside the container's throwaway FS).
    - **`/docker-entrypoint-initdb.d`** = runs every `.sql`/`.sh`/`.sql.gz` **only on first init** (empty data dir). Should contain `CREATE DATABASE userdb; CREATE DATABASE orderdb; CREATE DATABASE batchdb;`.
    - **`:ro`** = read-only (defense in depth).
- 🎯 **Identical to Oracle.** Same data-loss gotcha: if you edit init scripts **after** first startup, they **won't re-run** unless you `down -v` (⚠️ deletes the volume = data loss).

---

## Lines 15–18 (identical)
```yaml
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U ${DB_USER:-postgres}"]
      interval: 5s
      timeout: 3s
      retries: 10
```
- 🏠 **Analogy:** *"The **health inspector** visits every **5 seconds**, asks `pg_isready -U postgres`, waits **3 seconds** for an answer. **10 unanswered knocks = `unhealthy`**."* → *"`user-service` won't open until the inspector says the filing room is `healthy`."*
- 🔧 **Technical:**
    - **`CMD-SHELL`** = run via `/bin/sh -c` (allows `${VAR}`, pipes). **`CMD`** = exec array (no shell). Exit `0` = healthy.
    - **`pg_isready`** = postgres's own readiness probe. `0` = ready, `1` = starting, `2` = not accepting.
    - **`interval: 5s`** = check every 5s. **`timeout: 3s`** = a hanging check counts as failed. **`retries: 10`** = 10 consecutive failures → `unhealthy`.
    - ⚠️ **Missing `start_period`** — same as Oracle. Add `start_period: 30s` to avoid transient `unhealthy` during first `initdb`.
- 🎯 **This is the key** that makes `depends_on: condition: service_healthy` work. ⭐ **Identical to Oracle.**

---

## Lines 19–20 (identical)
```yaml
    networks:
      - platform
```
- 🏠 **Analogy:** *"Put the shop's door on the **`platform` hallway**."*
- 🔧 **Technical:** Attaches to the **user-defined bridge network** `platform` (defined at bottom). ⭐ **This gives automatic DNS resolution by service name** — `postgres` resolves to this container from other containers. That's why `jdbc:postgresql://postgres:5432/...` works **without an IP**.

---

# 🧭 SHOP #2 — The Discovery Server (`discovery-service`)

## Lines 22–27 ⭐ (THE BIG DIFFERENCE FROM ORACLE)
```yaml
  discovery-service:
    build: ./discovery-service
    container_name: discovery-service
    restart: unless-stopped
    ports:
      - "8761:8761"
    networks:
      - platform
```
- 🏠 **Analogy:**
    - **Oracle (before):** *"Order the box from GHCR (`image: ghcr.io/...`) — if it's not there, build from `./discovery-service`."*
    - **AWS (now):** *"Build the box **right here in the mall's workshop** from `./discovery-service`. **No `image:` sticker needed** — the mall labels it locally as `microservices-aws-discovery-service:latest`."*
- 🔧 **Technical — what changed:**
    - **`build: ./discovery-service`** = the **only** image source. Compose will `docker build -f ./discovery-service/Dockerfile ./discovery-service` on every `--build`.
    - **No `image:` line** = Compose auto-tags as `<project>-<service>:latest` → `microservices-aws-discovery-service:latest`. This image is **local-only** — never pushed, never pulled. That's the whole point.
    - **`docker compose up -d --build`** (from your AWS deploy script) → **rebuilds every time**, even if the source code is identical. That's intentional — every deploy gets a fresh build from the **current** source.
    - **`docker image prune -f`** (also from the deploy script) → cleans the **old dangling images** left by each rebuild. ⭐ **Without it, the small EC2 disk fills up in ~2 weeks.**
- 🔑 **`build:`** = build context (folder with Dockerfile). **Auto-tag** = `<project>-<service>:latest`. **`--build`** = force rebuild. **Dangling image** = untagged old image layer.
- 🎯 **Trade-offs of "build on the box" vs "build once, ship":**

  | Aspect | **Build on box (AWS)** | **Build once, ship (Oracle)** |
    |---|---|---|
  | **Speed** | 🐢 Slower — compiles + builds image on the small VM | 🚀 Fast — `pull` is one layer download |
  | **Reproducibility** | ⚠️ What was tested in CI ≠ what runs (jar rebuilt locally) | ✅ Same jar, byte-for-byte |
  | **Registry needed** | ❌ No | ✅ Yes (GHCR) |
  | **CPU/RAM hit on VM** | ⚠️ Heavy during build | ✅ Minimal |
  | **Rollback** | ⚠️ Rebuild time | ✅ Re-pull old tag instantly |
  | **Simplicity** | ✅ Fewer moving parts | ⚠️ More CI steps |

- ⚠️ **The `discovery-service` Dockerfile must `COPY` the pre-built jar from `./discovery-service`.** In the AWS pipeline, `./mvnw -B clean package -DskipTests` (in the SSM script) creates `./discovery-service/target/*.jar` **before** `compose up --build` runs. If the jar is missing, the Dockerfile's `COPY target/*.jar` fails. ⭐ **This is a tight coupling between the deploy script and this compose file.**

---

# 🚪 SHOP #3 — The API Gateway (`gateway-service`)

## Lines 29–35 (identical except no `image:`)
```yaml
  gateway-service:
    build: ./gateway-service
    container_name: gateway-service
    restart: unless-stopped
    depends_on:
      - discovery-service
```
- 🏠 **Analogy:** *"Build the front door from `./gateway-service`. Wait for the **announcement board to at least start** (short-form `depends_on`), not necessarily to be healthy."*
- 🔧 **Technical:**
    - **Short-form `depends_on: [discovery-service]`** = **startup order only**. Equivalent to `condition: service_started`. ⚠️ **Does NOT wait for Eureka to be healthy** — the gateway must retry registration on startup (Spring does this automatically).
    - Same pattern as Oracle, **minus the `image:` line**.

---

## Lines 36–37 (identical)
```yaml
    environment:
      EUREKA_CLIENT_SERVICEURL_DEFAULTZONE: http://discovery-service:8761/eureka/
```
- 🏠 **Analogy:** *"Note on the front desk: **'The announcement board lives at `discovery-service:8761/eureka/` — go introduce yourself there.'**"*
- 🔧 **Technical:** Spring's Eureka client config. **Exact casing matters** (relaxed binding in Spring means env-var casing ≡ property casing, but a typo silently defaults to `localhost:8761` — which is **inside the gateway container itself** → 💀). Same gotcha as Oracle.

---

## Lines 38–40 (identical)
```yaml
    ports:
      - "8080:8080"
    networks:
      - platform
```
- 🏠 **Analogy:** *"Open the **main entrance** to the street at port **8080**."*
- 🔧 **Technical:** The **only** port that should be publicly exposed on the EC2 security group. Same as Oracle. ⚠️ See reviewer note — the other services' `ports:` blocks are **security surface** you probably don't need.

---

# 👤 SHOP #4 — User Service (`user-service`)

## Lines 42–50 (identical except no `image:`)
```yaml
  user-service:
    build: ./user-service
    container_name: user-service
    restart: unless-stopped
    depends_on:
      postgres:
        condition: service_healthy
      discovery-service:
        condition: service_started
```
- 🏠 **Analogy:** *"Build from `./user-service`. **Only open after**: (a) the **filing room is actually healthy** (`service_healthy` — this one truly waits), and (b) the **announcement board has at least started** (`service_started`)."*
- 🔧 **Technical:**
    - **Long-form `depends_on`** with `condition: service_healthy` (real DB readiness) + `condition: service_started` (process existence).
    - ⚠️ **`depends_on` controls startup order only** — **not runtime recovery**. If postgres dies later, Spring's HikariCP must reconnect on its own.
    - Same as Oracle.

---

## Lines 51–56 (identical except error text says `.env.aws`)
```yaml
    environment:
      SPRING_DATASOURCE_URL: jdbc:postgresql://postgres:5432/userdb
      SPRING_DATASOURCE_USERNAME: ${DB_USER:-postgres}
      SPRING_DATASOURCE_PASSWORD: ${DB_PASSWORD:?DB_PASSWORD is required - pass --env-file .env.aws}
      EUREKA_CLIENT_SERVICEURL_DEFAULTZONE: http://discovery-service:8761/eureka/
```
- 🏠 **Analogy:** *"Address of filing room (`postgres:5432`), which cabinet (`userdb`), name, **required secret handshake** (`:?`), and where the announcement board is."*
- 🔧 **Technical:**
    - **`SPRING_DATASOURCE_URL`** = Spring auto-configures a **HikariCP DataSource** from this env var. **`jdbc:postgresql://postgres:5432/userdb`** — `postgres` is the **service name** (DNS), `5432` is the **container** port, `userdb` is the DB. ⚠️ `userdb` must exist via `./docker/postgres/init` (init scripts).
    - **`SPRING_*` prefix** = Spring Boot **relaxed binding** → `SPRING_DATASOURCE_URL` ≡ `spring.datasource.url`.
    - **`${DB_USER:-postgres}`** and **`${DB_PASSWORD:?...}`** = the **same** variables used by postgres itself → **guaranteed consistent credentials** via the **single `.env.aws` file**. ⭐
    - **Only the error text differs from Oracle** — now references `.env.aws`. ✅ **Correct** (this file is the AWS one).
- 🔑 **JDBC**, **DataSource**, **HikariCP**, **relaxed binding** — all identical to Oracle.

---

## Lines 57–59 (identical)
```yaml
    ports:
      - "8081:8081"
    networks:
      - platform
```
- 🏠 **Analogy:** *"Open street window **8081**."*
- 🔧 **Technical:** Same as Oracle. ⚠️ **Reviewer note:** likely **unnecessary** — the gateway reaches `user-service:8081` **internally**. Only `gateway-service:8080` truly needs a public port.

---

# 📦 SHOP #5 — Order Service (`order-service`)

## Lines 61–77 (identical except no `image:` and error text)
```yaml
  order-service:
    build: ./order-service
    container_name: order-service
    restart: unless-stopped
    depends_on:
      postgres:
        condition: service_healthy
      discovery-service:
        condition: service_started
    environment:
      SPRING_DATASOURCE_URL: jdbc:postgresql://postgres:5432/orderdb
      SPRING_DATASOURCE_USERNAME: ${DB_USER:-postgres}
      SPRING_DATASOURCE_PASSWORD: ${DB_PASSWORD:?DB_PASSWORD is required - pass --env-file .env.aws}
      EUREKA_CLIENT_SERVICEURL_DEFAULTZONE: http://discovery-service:8761/eureka/
    ports:
      - "8082:8082"
    networks:
      - platform
```
- 🏠 **Analogy:** *"Same as user-service, but its filing cabinet is **`orderdb`** and its street window is **`8082`**."*
- 🔧 **Technical — differences from user-service:** only `orderdb` vs `userdb` and `8082` vs `8081`. **Everything else identical.** This is the **database-per-service** pattern (logical isolation), sharing **one** postgres instance (physical single point of failure).
- ⚠️ **`orderdb` must exist** in the init scripts at `./docker/postgres/init/`.
- 🎯 **Copy-paste pattern.** Compose has no loops — you can use **YAML anchors / `extends`** to reduce duplication, but this file doesn't. Fine for a small project.

---

# 📥 SHOP #6 — Batch Service (`batch-service`)

## Lines 79–96 (identical except no `image:` and error text)
```yaml
  batch-service:
    build: ./batch-service
    container_name: batch-service
    restart: unless-stopped
    depends_on:
      postgres:
        condition: service_healthy
      discovery-service:
        condition: service_started
    environment:
      SPRING_DATASOURCE_URL: jdbc:postgresql://postgres:5432/batchdb
      SPRING_DATASOURCE_USERNAME: ${DB_USER:-postgres}
      SPRING_DATASOURCE_PASSWORD: ${DB_PASSWORD:?DB_PASSWORD is required - pass --env-file .env.aws}
      EUREKA_CLIENT_SERVICEURL_DEFAULTZONE: http://discovery-service:8761/eureka/
      CSV_PATH: /app/data/imports/customers.csv
    ports:
      - "8083:8083"
    volumes:
      - ./batch-service/data:/app/data:ro
    networks:
      - platform
```
- 🏠 **Analogy:** *"Same shop, but this one **reads customer data from a tray of CSVs** — the host folder `./batch-service/data` mounted **read-only** at `/app/data`, and it reads specifically `imports/customers.csv` (via `CSV_PATH`)."*
- 🔧 **Technical — the new bits (identical to Oracle):**
    - **`CSV_PATH: /app/data/imports/customers.csv`** = **custom** env var (no `SPRING_` prefix), read by your app via `@Value("${CSV_PATH}")`. Must **exist on the host** at `./batch-service/data/imports/customers.csv`.
    - **`volumes: - ./batch-service/data:/app/data:ro`** = **bind mount** host → container, **read-only**. Lets you update the CSV without rebuilding the image. ⚠️ **Real operational risk** — no version control on the file unless you commit `data/`.
    - **`batchdb`** = the third DB — must exist via init scripts.
- 🎯 **No healthcheck on this service** — if the CSV is missing, the app may crash or silently skip. See reviewer note #6 in Oracle breakdown.

---

# 🔒 Lines 98–99 — Persistent Lockers

```yaml
volumes:
  postgres-data:
```
- 🏠 **Analogy:** *"Declare the **`postgres-data` locker** in the mall's directory."*
- 🔧 **Technical:** Top-level **volume declaration** — required because `postgres` references it. Default **local driver** → physical path `/var/lib/docker/volumes/microservices-aws_postgres-data/_data`. ⭐ **Prefix = compose project name** (from `name: microservices-aws`).
- 🎯 **Identical to Oracle.**

---

# 🌐 Lines 101–103 — The Mall Hallway

```yaml
networks:
  platform:
    driver: bridge
```
- 🏠 **Analogy:** *"Create the **`platform` hallway** using **bridge mode** — a private corridor where all shops can reach each other by name."*
- 🔧 **Technical:** **User-defined bridge network** with **embedded DNS** (`127.0.0.11`). Resolves `postgres`, `discovery-service`, `user-service`, `order-service`, `batch-service`, `gateway-service` to their container IPs **automatically**. ⭐ **This is why** the JDBC URLs and Eureka URLs use service names.
- 🎯 **Identical to Oracle.** Full physical name: `microservices-aws_platform`.

---

# 🗺️ PART 2 — THE STARTUP ORDER (identical to Oracle)

```
┌─────────────────────────────────────────────────────────────────┐
│  docker compose --env-file .env.aws -f docker-compose.aws.yml   │
│                 up -d --build                                   │
│                                                                 │
│   Step 1:  postgres starts (healthcheck every 5s)               │
│   Step 2:  discovery-service builds & starts                    │
│            (needs: none)                                        │
│   Step 3:  gateway-service builds & starts                      │
│            (needs: discovery STARTED)                           │
│   Step 4:  user-service builds & starts                         │
│   Step 5:  order-service builds & starts                        │
│   Step 6:  batch-service builds & starts                        │
│            (all need: postgres HEALTHY + discovery STARTED)     │
│                                                                 │
│   Then all "started" services register with Eureka              │
│   Then gateway routes once Eureka has them                      │
└─────────────────────────────────────────────────────────────────┘
```

**Dependency graph:**

```
postgres ──(healthy)──► user-service
       ──(healthy)──► order-service
       ──(healthy)──► batch-service

discovery-service ──(started)──► gateway-service
                  ──(started)──► user-service
                  ──(started)──► order-service
                  ──(started)──► batch-service
```

**Same as Oracle.** The only difference is **when** each image is built: **before** `up` (Oracle, via `pull`), vs **during** `up --build` (AWS).

---

# 📜 PART 3 — GLOSSARY (all terms & acronyms)

Since 95% of terms are **identical to the Oracle file**, here's the **delta glossary** plus a compact full one:

### ⭐ THE DIFFERENCE — Build strategies
| Term | Meaning |
|---|---|
| **`build:` only** ⭐ | Compose **auto-tags** as `<project>-<service>:latest`. **Local only.** Used in **this AWS file**. |
| **`build:` + `image:`** ⭐ | Compose **tags with the registry name** — can be pushed. Used in **Oracle file**. |
| **`pull` pattern** | Fetch pre-built images (Oracle). "Build once, ship many." |
| **`--build` pattern** | Build on the deploy host every time (AWS). "Build on the box." |
| **Auto-tag** ⭐ | `<project>-<service>:latest` when no `image:` is given. |
| **Dangling image** ⭐ | Untagged leftover after rebuild → cleaned by `docker image prune -f`. |
| **`microservices-aws_user-service`** ⭐ | Physical network name (from `name:` prefix). |
| **`microservices-aws_postgres-data`** ⭐ | Physical volume name (from `name:` prefix). |

### Full glossary (compact — all terms in this file)
| Category | Terms |
|---|---|
| **Docker / Compose** | `services` ⭐, `name` ⭐, `build` ⭐, `image` ⭐, `container_name` ⭐, `restart` ⭐, `unless-stopped` ⭐, `depends_on` ⭐, `condition: service_healthy` ⭐ / `service_started` ⭐, `environment` ⭐, `ports` ⭐, `volumes` (service) ⭐, `volumes` (top-level) ⭐, `networks` ⭐, `driver: bridge` ⭐, named volume ⭐, bind mount ⭐, `:ro` ⭐, embedded DNS ⭐, tag ⭐, `:latest` ⭐, BuildKit, build context ⭐, Docker Hub ⭐ |
| **Postgres** | `postgres:17-alpine` ⭐, `PGDATA` ⭐, `/var/lib/postgresql/data` ⭐, `/docker-entrypoint-initdb.d` ⭐, `initdb` ⭐, `pg_isready` ⭐, `POSTGRES_USER` ⭐, `POSTGRES_PASSWORD` ⭐, `POSTGRES_DB`, `psql` ⭐, Alpine Linux ⭐, musl libc / glibc |
| **Spring / Java** | Spring Boot ⭐, Eureka ⭐, `EUREKA_CLIENT_SERVICEURL_DEFAULTZONE` ⭐, `/eureka/` ⭐, `SPRING_DATASOURCE_URL/USERNAME/PASSWORD` ⭐, relaxed binding ⭐, JDBC ⭐, DataSource, HikariCP, `CSV_PATH` ⭐ |
| **Interpolation** | `${VAR}` ⭐, `${VAR:-default}` ⭐, `${VAR:?error}` ⭐, `${VAR-default}` / `${VAR:+alt}` ⭐, `--env-file` ⭐, `.env.aws` ⭐ |
| **Healthcheck** | `healthcheck` ⭐, `test` ⭐, `CMD-SHELL` ⭐, `interval` ⭐, `timeout` ⭐, `retries` ⭐, `start_period` ⭐ |
| **Patterns** | Microservices ⭐, API gateway ⭐, service discovery ⭐, database-per-service ⭐, startup ordering ⭐, 12-factor app ⭐, defense in depth ⭐, least privilege |

---

# 🚨 PART 4 — REVIEWER NOTES (this file specifically)

All 20 Oracle notes apply here too. **These are the ones that are NEW or more acute in AWS:**

| # | Observation | Why it matters (AWS-specific) |
|---|---|---|
| 1 | **No `image:` lines → no registry** | ✅ **Simpler** — no GHCR push/pull, no `GHCR_TOKEN` plumbing. ❌ **But** you can't **roll back** — old image is deleted by `prune`. Fix: tag with SHA (`image: local/<svc>:${GIT_SHA}` + pass `GIT_SHA` in the SSM script) and skip `prune` for the last N builds. ⭐ |
| 2 | **What was tested ≠ what runs** | CI tested a jar built on the **runner**; EC2 builds **its own** jar. **Same commit → same jar in theory**, but environment drift (JDK version on EC2, locale, etc.) can differ. **The Oracle "build once" pattern was strictly more reproducible.** |
| 3 | **Deploy is slow (~3–8 min)** | `dnf install java` (~30–60s) + `mvnw package` (~1–3 min) + `docker compose up --build` × 6 services (~1–3 min). On a **small EC2**, this is **CPU-saturating** — the app may briefly lose capacity during the rebuild. **Fix: pre-baked AMI, or build in CI (like Oracle).** |
| 4 | **`--build` + `container_name` = rebuild churn** | Every deploy **recreates** all 6 containers, even those whose code didn't change. ⚠️ **Downtime** during recreate (each container stops → new one starts). For user-facing services, consider **rolling deploy** (blue/green) — out of scope for this simple compose. |
| 5 | **`docker image prune -f` is essential** | Without it, every rebuild leaves a dangling image → the EC2's disk fills within ~1–2 weeks. **Correctly present in your AWS deploy script.** ✅ |
| 6 | **`.env.aws` must exist on the EC2** | The AWS deploy script asserts `test -f .env.aws` — ✅ **correctly guards this** before running compose. **Without that guard**, `${DB_PASSWORD:?}` would fail — which is also fine, but a **worse error message** (it'd say "missing" without telling you *which* file). |
| 7 | **`./batch-service/data` is a bind mount** | ⚠️ **Critical in AWS:** if the EC2 instance is replaced (AMI update, spot termination), the CSVs **are gone unless they're in the git repo**. **Consider S3 for durable storage** — bind mounts don't survive instance replacement. |
| 8 | **`postgres-data` volume is on the EC2's EBS root** | ⚠️ **Same risk** — if the EC2 is **terminated**, the root EBS may be deleted → data loss. **Fix: attach a separate EBS data volume** and mount it as a bind mount for `postgres-data` (`driver_opts: { device: /dev/xvdf, type: ext4 }`). ⭐ **Big one.** |
| 9 | **No `logging:` size cap** | On a small EC2, **unbounded `json-file` logs fill the disk in days**. Add `logging: { driver: json-file, options: { max-size: "10m", max-file: "3" } }`. **Big one.** ⭐ |
| 10 | **No `deploy.resources.limits`** | On a `t3.micro` (1 GB RAM), running **6 JVMs + postgres** is **tight**. One runaway service OOM-kills the host. Consider `mem_limit` / `cpus` per service. |
| 11 | **No `healthcheck` on any Spring service** | If `user-service` hangs on DB connect (wrong creds, DB down), Compose **can't tell** and **won't restart it**. ⚠️ `restart: unless-stopped` only restarts on **process exit** — a hang never exits. **Add Spring Actuator healthchecks.** ⭐ |
| 12 | **`ports:` on every service** | ⚠️ If your **EC2 security group** allows 8080–8083 and 8761 to the world, you're exposing **internal services to the internet**, bypassing the gateway. **Security risk** — an attacker can hit `user-service:8081` directly. **Fix:** remove `ports:` from all but `gateway-service:8080` (and maybe `discovery-service:8761` if you really need the dashboard). |
| 13 | **`container_name:` prevents scaling** | Fine here, but note: if you ever want `docker compose up --scale user-service=2`, it **fails** because the container name is fixed. |
| 14 | **`.env.aws` is NOT referenced in the file** | ⚠️ **Common confusion:** `.env.aws` is passed **via `--env-file`** (from the deploy script), **not** referenced inside the compose file. The compose file only uses `${VAR}` interpolation — where `${VAR}` comes from **depends on CLI flags**. **Don't try to add `env_file:` — it's a different mechanism** (container-injected env, vs compose-file interpolation). |
| 15 | **No `version:` key** | ✅ **Correct** — deprecated in Compose V2. **Don't add it back.** |

**Top 5 upgrades for THIS file:**

```yaml
# 1. Tag built images with the SHA (enables rollback)
  user-service:
    build: ./user-service
    image: microservices-aws/user-service:${GIT_SHA:-latest}

# 2. Add log size cap to every service
    logging:
      driver: json-file
      options: { max-size: "10m", max-file: "3" }

# 3. Add Spring Actuator healthcheck to each app service
    healthcheck:
      test: ["CMD-SHELL", "curl -fsS http://localhost:8081/actuator/health || exit 1"]
      interval: 15s
      timeout: 5s
      retries: 5
      start_period: 60s

# 4. Remove public `ports:` from internal services
#    (keep only gateway-service:8080)

# 5. Pin postgres-data to a separate EBS volume (in the deploy script, or via driver_opts)
volumes:
  postgres-data:
    driver: local
    driver_opts:
      type: none
      o: bind
      device: /mnt/data/postgres   # mounted EBS in cloud-init
```

---

# 🆚 PART 5 — ORACLE vs AWS COMPOSE (side by side)

| Aspect | `docker-compose.oracle.yml` | `docker-compose.aws.yml` (this file) |
|---|---|---|
| **Project name** | `microservices-oracle` | `microservices-aws` |
| **`.env` file** | `.env.oracle` | `.env.aws` |
| **Error text in `${VAR:?}`** | "pass --env-file **.env.oracle**" | "pass --env-file **.env.aws**" |
| **`image:` lines** ⭐ | ✅ **Present** — `ghcr.io/${GHCR_IMAGE_PREFIX}/...:latest` | ❌ **Absent** — Compose auto-tags `microservices-aws-<svc>:latest` |
| **How image is obtained** | `docker compose pull` → from **GHCR** | `docker compose up --build` → **built on the EC2** |
| **Registry dependency** | ✅ Needs GHCR + `GHCR_TOKEN` | ❌ None |
| **Reproducibility** | ✅ Same artifact tested & deployed | ⚠️ Rebuilt on the box |
| **Deploy speed** | 🚀 Fast (pull) | 🐢 Slow (build) |
| **Build CPU on VM** | ~0 | ⚠️ High during rebuild |
| **Rollback** | ⚠️ `:latest` mutable | ⚠️ Dangling image pruned |
| **`container_name:`** | ✅ (both) | ✅ (both) |
| **Postgres / healthcheck / volumes** | Identical | Identical |
| **Network** | `platform` (bridge) | `platform` (bridge) |
| **Startup order** | Identical | Identical |
| **Compose invocation in deploy script** | `pull` then `up -d --remove-orphans` | `up -d --build` |

**The mental model:**
- **Oracle file says:** *"I know **where** to get my boxes (**GHCR**). Fetch them."*
- **AWS file says:** *"I'll **make** my boxes **here**. Just give me the recipes (`build:` contexts)."*

---

# 🎬 PART 6 — THE WHOLE FILE IN ONE BREATH

> 👶 **Baby version:** *"This is the plan for **AWS Plaza** — the twin of Oracle Plaza, with one big change: **we build every box right here in the mall's workshop** instead of ordering them from the warehouse. Same 6 shops: postgres (with a locker for its data and read-only recipe tray), discovery-service (announcement board), gateway-service (front door), user-service, order-service, batch-service (with its CSV tray). Same hallway (`platform`), same startup order, same secret handshake (`${DB_PASSWORD:?}` — but now it says **'pass `.env.aws`'**). Because we build in-house, we **don't need a warehouse address sticker** (`image:`) on any box — the mall labels them `microservices-aws-<shop>:latest` for its own use."*

> 🧑‍💻 **Tech version:** *"Compose project `microservices-aws` — identical in structure to `microservices-oracle` **except**: (1) project name is `microservices-aws`, (2) every `${VAR:?...}` error text references `.env.aws`, and (3) **no `image:` directives on any service** — because the AWS deploy path uses `docker compose --env-file .env.aws -f docker-compose.aws.yml up -d --build`, which **builds each service from its `build:` context on the EC2 instance** rather than pulling from a registry. Compose **auto-tags** built images as `microservices-aws-<service>:latest` (local only). Postgres, healthcheck, init scripts, named volume, `container_name`, `restart: unless-stopped`, `depends_on` (with `service_healthy` for postgres and `service_started` for discovery), `SPRING_*` env vars, Eureka URL, JDBC URLs, `CSV_PATH`, `:ro` bind mount, `platform` bridge network, and the postgres-data volume are all byte-for-byte identical to the Oracle file (modulo the `.env` filename). The `docker image prune -f` in the deploy script exists **specifically because** each `--build` leaves a dangling image."*

---

# 🧠 The 5 things to remember (interview-ready)

1. **`image:` is what makes a compose file registry-aware.** Omit it → Compose auto-tags `<project>-<service>:latest` locally. **That's the entire Oracle vs AWS difference.**
2. **`build:` + `--build`** = compile/build **on the deploy host**. **`build:` + `image:` + `pull`** = build in CI, ship the artifact. **The AWS file chose "build on the box."**
3. **"Build on the box" trades reproducibility for simplicity.** No registry, no push creds, no arm64 emulation — but slower deploys, VM CPU burn, and **what ran in CI ≠ what runs in prod**.
4. **`docker image prune -f` is not optional in the AWS pattern.** Every `--build` leaves a dangling image; without pruning, the EC2 disk fills up.
5. **Everything else — networks, volumes, healthchecks, `depends_on`, `${VAR:?}` — is identical.** Only the **how do we get the image** differs. When you understand that one lever, you understand both files.

You now understand every line, every acronym, and every analogy — for **both** twins. 🎉