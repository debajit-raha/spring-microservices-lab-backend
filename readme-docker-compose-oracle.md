# 🧸 The Baby-Simple Story of Your `docker-compose.oracle.yml`

## 🎬 The Big Picture First

> **The one analogy that explains everything:** A `docker-compose.yml` file is a **blueprint for a tiny shopping mall**.
>
> - Each **`service:`** (postgres, gateway, user-service…) is a **shop** in the mall.
> - Each shop needs a **box (container)** to live in. The **`image:`** is what goes *inside* the box (like "the recipe + already-baked cake"). The **`build:`** is the instruction *"if we don't have a box yet, make one from this recipe folder."*
> - **`networks:`** = the **hallways** connecting shops. Shops on the same hallway can **walk to each other by name**.
> - **`volumes:`** = **storage lockers outside the shops**. If a shop is demolished and rebuilt (container recreated), the locker's contents **survive**.
> - **`depends_on:`** = *"Don't open the bakery until the electricity shop (postgres) has switched on the lights (`service_healthy`)."*
> - **`restart: unless-stopped`** = the mall's **security guard**: *"If a shop's door blows shut, reopen it — unless the manager explicitly closed it."*
> - **`ports:`** = **windows onto the street** outside the mall. `"8080:8080"` means *"the mall's street-facing window #8080 → shows shop window #8080."*
> - **`${VAR:-default}`** = a **fill-in-the-blank form**: *"If the boss wrote a value, use it. Otherwise use the default in my pocket."*

That's the whole file. Now let's do line-by-line.

---

# 📜 PART 1 — LINE-BY-LINE BREAKDOWN

## Lines 1–2
```yaml
name: microservices-oracle
```
- 🏠 **Analogy:** *"Name of the **whole mall** — 'Oracle Plaza'. Every shop, every hallway, every locker belongs to this mall."*
- 🔧 **Technical:**
    - **`name:`** = the **Compose project name**. Docker uses this as a **prefix** for everything it creates: containers (`microservices-oracle-postgres-1`), networks (`microservices-oracle_platform`), volumes (`microservices-oracle_postgres-data`).
    - 🎯 **Why it matters:** If you run `docker compose down` in this project, only **this project's** resources are removed — your *other* projects on the same machine are untouched.
    - ⚠️ **Naming rules:** lowercase, letters/numbers/hyphens/underscores only. Must match `[a-z0-9][a-z0-9_-]*`.
- 🔑 **Compose project** = an isolated "namespace" for one compose file. **OCI** = not relevant here; the "-oracle" suffix just signals this file targets the **Oracle Cloud** VM.

---

## Line 3
```yaml
services:
```
- 🏠 **Analogy:** *"Here's the **list of shops** going into this mall."*
- 🔧 **Technical:** The **top-level key** that holds every container definition. Every entry under `services:` becomes **at least one container**. Compose V2 has **three** top-level keys you'll see in this file: `services:`, `volumes:`, `networks:`. (Older files also had `version: "3.8"` at the top — **now deprecated** and correctly absent here.)
- 🔑 **Service** = *a container definition* (not the running container itself — that's a **container** or **instance**).

---

# 🗄️ SHOP #1 — The Database (`postgres`)

## Lines 4–8
```yaml
  postgres:
    image: postgres:17-alpine
    container_name: ms-postgres
    restart: unless-stopped
```
- 🏠 **Analogy:**
    - `postgres` = the shop's **internal ID** (also its **DNS name** on the mall hallway — see networks).
    - `image: postgres:17-alpine` = *"Stock this shop with the **PostgreSQL 17 model**, in the **'alpine' compact edition** — small, cheap, perfect for a tiny mall."*
    - `container_name: ms-postgres` = *"Paint **'ms-postgres'** on the shop's front door"* (default would be `microservices-oracle-postgres-1`).
    - `restart: unless-stopped` = *"**Security guard rule**: if the shop catches fire (crash), re-open it automatically — but if the manager **explicitly locks the door** (`docker stop`), respect that and don't reopen."*
- 🔧 **Technical:**
    - **`image:`** = the Docker image to run. Format `name:tag`. Pulled from Docker Hub by default. **`postgres`** = official image. **`17-alpine`** = PostgreSQL **v17**, built on **Alpine Linux** (~**5 MB** base image vs ~**80 MB** for Debian-slim vs ~**400 MB** for Ubuntu). Alpine uses **musl libc** and **BusyBox** instead of glibc + coreutils. ⚠️ Slightly faster to pull, tiny attack surface — but occasionally **incompatible** with binaries compiled against glibc (rare for postgres, common for some tools).
    - **`container_name:`** = ⚠️ **overrides the default name**. Because it's **fixed**, you can **only run one** of this compose project on a host — scaling to 2 replicas would collide. That's *fine* for a single-VM deploy; **avoid `container_name`** if you ever want horizontal scaling.
    - **`restart: unless-stopped`** = **four possible values**: `no` (default), `always`, `on-failure[:N]`, `unless-stopped`.
        - **`unless-stopped`** = restart **on crash, on reboot of the host, on daemon restart** — *unless* you explicitly ran `docker stop` (or `docker compose down`). The distinction vs `always`: after a host reboot, `always` restarts even if the container was manually stopped *before* the reboot; `unless-stopped` respects the manual stop. **Best choice for production.**
- 🔑 **Docker image** = read-only template. **Tag** = version (`17-alpine`). **Alpine Linux** = minimal Linux distro. **glibc / musl** = C standard libraries. **PID 1** = the process inside a container (not a real init system — relevant for signal handling). **Container** = running instance of an image.

---

## Lines 9–12 ⭐ (the "required secret" pattern)
```yaml
    environment:
      POSTGRES_USER: ${DB_USER:-postgres}
      POSTGRES_PASSWORD: ${DB_PASSWORD:?DB_PASSWORD is required - pass --env-file .env.oracle}
```
- 🏠 **Analogy:**
    - `POSTGRES_USER: ${DB_USER:-postgres}` = *"The boss's name goes here. If the boss **didn't write one**, just use **'postgres'** (that's the `:-` pocket default)."*
    - `POSTGRES_PASSWORD: ${DB_PASSWORD:?DB_PASSWORD is required - pass --env-file .env.oracle}` = *"The **secret handshake** goes here. If the boss **forgot to write it**, **SHUT THE WHOLE MALL DOWN** and shout this exact message (`:?` = 'error out with this text')."*
- 🔧 **Technical — the four `${VAR...}` interpolation forms** (memorize these):
  | Syntax | Behavior |
  |---|---|
  | `${VAR}` | Value, or **empty string** if unset |
  | `${VAR:-default}` | Value, or **default** if unset **or empty** |
  | `${VAR-default}` | Value, or **default** only if **unset** (empty string is fine) |
  | `${VAR:?error msg}` | Value, or **fail compose** with `error msg` if unset **or empty** |
  | `${VAR?error msg}` | Same, but **only unset** triggers error |
  | `${VAR:+alt}` | **alt** if VAR is set and non-empty |
    - **`:-`** = the **"pocket default"** — perfect for non-secrets (`DB_USER` defaulting to `postgres`).
    - **`:?`** = the **"fail loud"** — perfect for **required secrets**. The error message is **exactly what the next developer sees** if they forget `--env-file .env.oracle`. This is **deliberate UX**.
- 🔧 **Inside the postgres container:**
    - `POSTGRES_USER` = the **superuser** name to create on first init. Defaults to `postgres`.
    - `POSTGRES_PASSWORD` = the **password** for that user. **⚠️ Required** — the image **refuses to start** without it (postgres cannot run with an empty password). This is why `:?` is used here.
    - (Not used here, but for reference: `POSTGRES_DB` = the database to create — defaults to `POSTGRES_USER`. `POSTGRES_INITDB_ARGS` = extra `initdb` args.)
- 🔑 **`--env-file .env.oracle`** = the `.env.oracle` file supplies `${VAR}` values to **compose interpolation**. 🔑 **`environment:`** = env vars **inside the container**. ⚠️ **These are different!** `--env-file` also sets container env **if** the service uses `env_file: .env.oracle` (a *service-level* key, not in this file). See **Part 5** for the full taxonomy.
- 🎯 **Why `${DB_USER:-postgres}` here but `environment` in the deploy scripts for the datasource?** The DB service uses **compose interpolation** to read from `.env.oracle`. The app services (`user-service`, etc.) will *also* use interpolation below. **Everything comes from the same `.env.oracle` file** — one source of truth. ✅

---

## Lines 13–15
```yaml
    volumes:
      - postgres-data:/var/lib/postgresql/data
      - ./docker/postgres/init:/docker-entrypoint-initdb.d:ro
```
- 🏠 **Analogy:**
    - **Line 1:** *"Give postgres a **permanent storage locker** named `postgres-data`, and **mount it at the shop's filing cabinet** (`/var/lib/postgresql/data`). When the shop is rebuilt (container recreated), the **data survives**."* 🎯 **This is the single most important line for your database.** Without it, `docker compose down` = **all data gone**. 😱
    - **Line 2:** *"Also mount a **small tray of pre-made recipes** (`./docker/postgres/init/`) into the kitchen, but **only read-only** (`:ro`). The chef reads them once, on **first startup only**, and never writes back."*
- 🔧 **Technical:**
    - **Volume syntax:** `SOURCE:TARGET[:MODE]`.
        - **Source** can be a **named volume** (`postgres-data`) or a **host path** (`./docker/postgres/init`).
        - **Target** = the path **inside the container**.
        - **Mode** = `:ro` (read-only) or `:rw` (read-write, default).
    - **`postgres-data`** = a **named volume** managed by Docker (stored in `/var/lib/docker/volumes/microservices-oracle_postgres-data/_data`). **Managed** = you don't know the exact path, but Docker handles permissions, backups, and cross-platform portability. **This is why you use it** — it survives container recreation.
    - **`/var/lib/postgresql/data`** = the **official** PostgreSQL data directory for the **Debian/official images** — this is what `PGDATA` points to. (Alpine images too.) **If you mount it elsewhere without setting `PGDATA`**, postgres will **ignore** your volume and write data into the container's filesystem — a classic data-loss bug.
    - **`/docker-entrypoint-initdb.d`** = the postgres image has a **bootstrap script** (`docker-entrypoint.sh`) that **executes every `.sql`, `.sh`, `.sql.gz` file** in this directory — **only on first init** (when the data directory is empty). Files ending in `.sql` → run with `psql`. `.sh` → run as an executable. **Perfect for `CREATE DATABASE userdb; CREATE DATABASE orderdb; …`** and `CREATE TABLE` seeds.
    - **`./docker/postgres/init`** = host folder, relative to the compose file. **Bind mount** (you control the files directly on the host).
    - **`:ro`** = read-only — the container **cannot** modify these files. A **security best practice** for config/init files. If an attacker breaks into postgres, they can't **corrupt** your init SQL.
- 🔑 **Volume** = persistent storage abstraction. **Named volume** = Docker-managed, named. **Bind mount** = host path mounted into container. **`PGDATA`** = env var that tells postgres where its data dir is. **`initdb`** = the process that initializes the data directory. **Entrypoint** = the container's main startup script.
- ⚠️ **Gotcha:** If you change `./docker/postgres/init/` **after first startup**, the scripts will **NOT** re-run. To re-run them, you must `docker compose down -v` (⚠️ `-v` **also deletes the volume = data loss!**) or manually `psql` the SQL files.

---

## Lines 16–19
```yaml
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U ${DB_USER:-postgres}"]
      interval: 5s
      timeout: 3s
      retries: 10
```
- 🏠 **Analogy:** *"The mall's **health inspector** visits the shop every **5 seconds**. He knocks with the question `pg_isready -U postgres`. If the chef **doesn't answer within 3 seconds**, it's a **strike**. **10 strikes** = the shop is marked `unhealthy`. Other shops that say **'wait for `service_healthy`'** won't open their doors until the inspector says the shop is healthy."*
- 🔧 **Technical — each key:**
    - **`test:`** = the command to run. Three forms:
        - **`["CMD-SHELL", "..."]`** = run the string **via `/bin/sh -c`** (allows `${VAR}`, pipes, etc.). ⭐ Used here.
        - **`["CMD", "..."]`** = **exec** the array directly (no shell). Safer, no shell injection, but no `${VAR}` interpolation *inside* the string (only compose-level interpolation before it becomes a string).
        - **`"..."`** (plain string) = shorthand for `CMD-SHELL`.
        - **Exit code `0` = healthy**, non-zero = unhealthy.
    - **`pg_isready -U ${DB_USER:-postgres}`** = postgres's own **`pg_isready`** utility — connects to the local server as user `postgres` and exits `0` if the server is **accepting connections**, `1` if still **starting**, `2` if **not accepting**.
    - **`interval: 5s`** = run the check every **5 seconds** (after the initial `start_period`, which **defaults to 0** here).
    - **`timeout: 3s`** = a single check that hangs for **more than 3 seconds** counts as **failed**.
    - **`retries: 10`** = after **10 consecutive failures**, mark `unhealthy` (each failure counts the `timeout` window, so worst case ~30s + 10×interval ≈ 80s).
    - **`start_period`** = ⚠️ **not set here** — this is a common omission! During `start_period`, **failures don't count** toward `retries`. For postgres (which takes ~5–15s to initialize on a fresh volume), a `start_period: 30s` is a **nice-to-have** — without it, a **slow first boot** might mark the container unhealthy (though `depends_on: condition: service_healthy` would still eventually work — just after more waiting).
- 🔑 **Health check** = a probe that decides "is this container actually working?" **`CMD-SHELL` vs `CMD`** = shell vs exec form. **`pg_isready`** = postgres's built-in readiness probe. **`start_period`** = grace period for startup. **`retries`** = consecutive failures before unhealthy.
- 🎯 **Why this exists:** `depends_on: condition: service_healthy` (below) is only as good as the **healthcheck** it depends on. **No healthcheck → `service_healthy` never becomes true → dependent services never start.** This block is the **key** that makes the whole startup ordering work.

---

## Lines 20–21
```yaml
    networks:
      - platform
```
- 🏠 **Analogy:** *"Attach this shop's door onto the **`platform` hallway**, so it can **walk to other shops by name**."*
- 🔧 **Technical:** Connects the container to the **user-defined bridge network** named `platform` (defined at the bottom). On a user-defined network, **containers can resolve each other by service name** via **Docker's embedded DNS** (at `127.0.0.11`). So `user-service` can reach the DB at `postgres:5432` — no IP addresses needed. ⭐
- 🔑 **Network** = isolated virtual L2/L3 segment. **User-defined bridge** = a network Docker creates; has **DNS** built in. **Embedded DNS** = Docker's internal resolver. **Service discovery** = reaching services by name instead of IP.
- 🎯 **Crucial distinction:**
    - **Default bridge network** (`docker0`): **no DNS** — you must use `--link` or IPs. 💀
    - **User-defined bridge** (like `platform` here): **automatic DNS by service name.** ✅ **Always prefer user-defined.**

---

# 🧭 SHOP #2 — Eureka Discovery Server (`discovery-service`)

## Lines 23–28
```yaml
  discovery-service:
    build: ./discovery-service
    image: ghcr.io/${GHCR_IMAGE_PREFIX:-spring-microservices-lab}/discovery-service:latest
    container_name: discovery-service
    restart: unless-stopped
```
- 🏠 **Analogy:**
    - `discovery-service` = shop ID **AND** its **announcement board** — it's the shop that **knows where every other shop is**. (Spring Eureka: *"who is the user-service today? here's the address."*)
    - **`build: ./discovery-service`** = *"If we don't already have a box for this shop, **build one from the recipe folder at `./discovery-service`**."*
    - **`image: ghcr.io/.../discovery-service:latest`** = *"The finished box should be labeled **`ghcr.io/<prefix>/discovery-service:latest`** so it can be found in the warehouse (GHCR) later."*
    - **`container_name: discovery-service`** = *"Paint **'discovery-service'** on the door — AND this name becomes the address on the hallway."* ⭐ **See networks below — the app services use this exact name in their Eureka URL.**
- 🔧 **Technical — `build:` + `image:` together (the "build-and-tag" combo):**
    - **`build: ./discovery-service`** = Docker will `docker build` using the **`Dockerfile` in that folder** if the image **doesn't exist locally**.
    - **`image: ...`** = the **tag** to give the built image (and to **pull** if it *does* exist).
    - **Combined behavior:** `docker compose up --build` → **rebuilds every time**. `docker compose up` (no `--build`) → **uses the existing image if present, builds only if missing**. `docker compose pull` (in the deploy script) → **fetches the pre-built image from GHCR**, and since it now exists locally, `up -d` **won't rebuild**. ⭐ **This is exactly what the Oracle deploy script relies on.**
    - ⚠️ **Important:** `--build` in the Oracle compose was in `docker-compose.aws.yml` (**AWS pipeline**). This Oracle file uses **`pull`**, because CI already built and pushed to GHCR. **Two different strategies, two different files, same services.**
    - **`ghcr.io/${GHCR_IMAGE_PREFIX:-spring-microservices-lab}/discovery-service:latest`** =
        - **`ghcr.io`** = GitHub Container Registry.
        - **`${GHCR_IMAGE_PREFIX:-spring-microservices-lab}`** = the repo namespace, **defaulting to the literal string** `spring-microservices-lab` if the env var isn't set. (In the Oracle deploy script, `GHCR_IMAGE_PREFIX` **is** set — lowercased `owner/repo`. So the full tag becomes `ghcr.io/owner/repo/discovery-service:latest`.)
        - **`:latest`** = the mutable "newest" tag. ⚠️ Same caveat as before — **not rollback-friendly**, but works because the deploy pulls it fresh every time.
- 🔑 **`build:`** = build context (folder with Dockerfile). **Build context** = the folder Docker packages and sends to the daemon. **Image tag** = `registry/namespace/name:version`. **GHCR** = GitHub Container Registry.
- 🎯 **The `image:` name is used in TWO places:** (1) as the tag to push/pull, (2) as the **address** other services use to reach it. The compose service name (`discovery-service`) is the **network alias** — see the Eureka URL below.

---

## Lines 29–31
```yaml
    ports:
      - "8761:8761"
    networks:
      - platform
```
- 🏠 **Analogy:** *"Open a **street-facing window** at the mall. Street window **8761** shows shop window **8761**."*
- 🔧 **Technical:** `"HOST:CONTAINER"`.
    - **Host port `8761`** = a port on the **Oracle VM**, exposed to the internet (if the firewall/security list allows it).
    - **Container port `8761`** = the port Eureka is listening on **inside the container**.
    - **Why only `discovery-service` has a public port:** the **Eureka dashboard** (`http://<VM-IP>:8761`) is meant to be visited by humans. Other services **don't** need to be publicly exposed because they're reached **internally** via the network (`user-service:8081`, etc.).
    - ⚠️ **Security:** On a cloud VM, opening `8761` to the world exposes your Eureka dashboard. **Ideally**, only `gateway-service:8080` should be publicly exposed, and everything else internal. **Consider removing this `ports:` block** unless you truly need the dashboard — the app services don't need it (they use `discovery-service:8761` internally via the network).
- 🔑 **Port mapping** = `HOST:CONTAINER`. **Bind** = attach host port to container port. **Expose** (different key, not used here) = declare a port for **internal** use only (documentation).
- 🎯 **`discovery-service:8761` (the Eureka URL used by other services)** = **container-to-container** traffic — completely unrelated to the public port. The public `ports:` mapping is **only for the host VM**.

---

# 🚪 SHOP #3 — API Gateway (`gateway-service`)

## Lines 33–38
```yaml
  gateway-service:
    build: ./gateway-service
    image: ghcr.io/${GHCR_IMAGE_PREFIX:-spring-microservices-lab}/gateway-service:latest
    container_name: gateway-service
    restart: unless-stopped
    depends_on:
      - discovery-service
```
- 🏠 **Analogy:** *"The **mall's front entrance**. All visitors come through this door. It **asks the announcement board (discovery-service)** where to send them. `depends_on: [discovery-service]` = **'wait for the announcement board to be up before opening the doors'** (but only that it *started* — not that it's *healthy*)."*
- 🔧 **Technical:**
    - **`build` + `image`** = same pattern as above.
    - **`depends_on:` (short form: `- discovery-service`)** = **startup ordering only** — Docker **starts** `discovery-service` before `gateway-service`. **It does NOT wait for it to be *healthy* or *ready*.** ⚠️ This is the **most common `depends_on` mistake**: people think short-form `depends_on` waits for the app to be ready. **It doesn't.**
    - Compare with the **long form** used by `user-service` below:
      ```yaml
      depends_on:
        postgres:
          condition: service_healthy  # ✅ waits for healthcheck
        discovery-service:
          condition: service_started  # = short form behavior
      ```
      **`condition: service_started`** = the same as short form. **`condition: service_healthy`** = **only start when the healthcheck passes** (requires the target to have a `healthcheck:`). ⭐
- 🔑 **`depends_on`** = startup dependency (not runtime readiness). **`condition: service_started`** = process is running. **`condition: service_healthy`** = healthcheck passed. **`condition: service_completed_successfully`** = exited 0 (for one-shot jobs — not used here).
- 🎯 **Why short form here?** Gateway is a **Spring Boot app** that **retries Eureka registration** on startup. It doesn't need Eureka to be *healthy* — it just needs to *exist* so it can fail gracefully and retry. **Short form is fine** for this. ✅ (If it were a **`Config Server`** that *required* configs at startup, you'd need **`service_healthy`** — that's the classic reason long form exists.)

---

## Lines 39–40
```yaml
    environment:
      EUREKA_CLIENT_SERVICEURL_DEFAULTZONE: http://discovery-service:8761/eureka/
```
- 🏠 **Analogy:** *"Give the front desk this note: **'The announcement board lives at `discovery-service:8761/eureka/` — go introduce yourself there.'**"*
- 🔧 **Technical — this is the magic string:**
    - **`EUREKA_CLIENT_SERVICEURL_DEFAULTZONE`** = **Spring Cloud Netflix Eureka**'s **auto-config property** — the URL where the **Eureka server** lives. The casing **must match exactly** (Spring's `@ConfigurationProperties` treats `EUREKA_CLIENT_SERVICEURL_DEFAULTZONE` the same as `eureka.client.service-url.defaultZone` — Spring relaxed-binding). ⚠️ **Misspell = silent default to `http://localhost:8761/eureka/`**, which will **never reach** `discovery-service` from inside another container. 💀
    - **`http://discovery-service:8761/eureka/`** =
        - **`discovery-service`** = the **compose service name** → Docker's **embedded DNS** resolves it to the container's IP on the `platform` network. ⭐ **This is why `networks: [platform]` matters.**
        - **`8761`** = Eureka's **container port** (not the host port — internal traffic uses container ports).
        - **`/eureka/`** = the **REST endpoint** the Eureka client registers to and fetches the registry from.
    - **Behavior:** On startup, `gateway-service` calls `POST /eureka/apps/GATEWAY-SERVICE` to register, then `GET /eureka/apps` every **30 seconds** to refresh the registry.
- 🔑 **Eureka** = Netflix's service discovery server (Spring Cloud wraps it). **Service registration** = app tells server "I'm alive at X". **Service discovery** = app asks server "where is Y?" **DefaultZone** = the Eureka server URL. **Spring Boot relaxed binding** = `FOO_BAR` / `foo.bar` / `foo-bar` env var names are equivalent.
- ⚠️ **The most common gotcha in this whole file:** `EUREKA_CLIENT_SERVICEURL_DEFAULTZONE` being wrong (typo, wrong host, `localhost`) → services register but **nobody can find them** → gateway returns `503 Service Unavailable` for everything.

---

## Lines 41–43
```yaml
    ports:
      - "8080:8080"
    networks:
      - platform
```
- 🏠 **Analogy:** *"Open the **main entrance** to the street at port **8080**."* This is the **only door** the outside world should use to reach your app. (Remember: `discovery-service:8761` is the **back door** — the public port is for the dashboard, not for app traffic.)
- 🔧 **Technical:** `gateway-service` on `8080` is your **single public entry point** — the classic **API Gateway** pattern. Clients call `http://<VM-IP>:8080/api/users/...` and the gateway **routes** to `user-service:8081` via Eureka-registered instances.
- 🔑 **API Gateway** = single entry point that **routes, authenticates, rate-limits, and observes** all client traffic. **Public-facing port** = the only port your **cloud firewall / security group** should allow inbound to.

---

# 👤 SHOP #4 — User Service (`user-service`)

## Lines 45–53
```yaml
  user-service:
    build: ./user-service
    image: ghcr.io/${GHCR_IMAGE_PREFIX:-spring-microservices-lab}/user-service:latest
    container_name: user-service
    restart: unless-stopped
    depends_on:
      postgres:
        condition: service_healthy
      discovery-service:
        condition: service_started
```
- 🏠 **Analogy:** *"This shop **can only open after**: (a) **the database is actually healthy** (`service_healthy` — this time it **really waits** for `pg_isready`), and (b) **the announcement board has at least started** (`service_started`)."*
- 🔧 **Technical — the **long form** of `depends_on`:**
    - **`postgres: { condition: service_healthy }`** = wait until the **healthcheck** in `postgres:` passes (that's the `pg_isready` probe we explained above). ✅ **This is what you want for any stateful dependency** (DB, message broker, cache).
    - **`discovery-service: { condition: service_started }`** = only wait for the **process** to be running. Same as short form, written explicitly for **clarity**.
    - **`condition` values (all four):**
      | Value | Waits for |
      |---|---|
      | `service_started` | process exists (default) |
      | `service_healthy` | healthcheck passing |
      | `service_completed_successfully` | exit code 0 (one-shot jobs) |
    - **⚠️ `depends_on` does NOT retry/reorder at runtime** — it only controls **startup order**. If postgres **dies after** user-service starts, `depends_on` does **nothing** at runtime. **You still need app-level retry/backoff** (Spring has HikariCP + `spring.datasource.hikari.connection-timeout` for this).
- 🔑 **`condition`** = when the dependency is "ready". **`service_healthy`** = requires the target to have `healthcheck:`. **`service_started`** = only process existence. **`service_completed_successfully`** = one-shot job finished cleanly.
- 🎯 **Why this matters in practice:** `postgres:17-alpine` takes **~5–15s** to `initdb` on first boot. Without `service_healthy`, `user-service` (Spring Boot) would **fail to connect**, retry a few times, and may **exit** if HikariCP is strict. With `service_healthy`, it waits patiently. ⭐

---

## Lines 54–58
```yaml
    environment:
      SPRING_DATASOURCE_URL: jdbc:postgresql://postgres:5432/userdb
      SPRING_DATASOURCE_USERNAME: ${DB_USER:-postgres}
      SPRING_DATASOURCE_PASSWORD: ${DB_PASSWORD:?DB_PASSWORD is required - pass --env-file .env.oracle}
      EUREKA_CLIENT_SERVICEURL_DEFAULTZONE: http://discovery-service:8761/eureka/
```
- 🏠 **Analogy:**
    - **`SPRING_DATASOURCE_URL`** = *"Here's the **address of the database** (`postgres:5432`), and **which filing cabinet** in it (`userdb`) to use."*
    - **`SPRING_DATASOURCE_USERNAME`** = *"The **name** to say at the door"* — from `${DB_USER:-postgres}`.
    - **`SPRING_DATASOURCE_PASSWORD`** = *"The **secret handshake** — **REQUIRED**"* (`:?` = hard fail with a clear message).
    - **`EUREKA_CLIENT_SERVICEURL_DEFAULTZONE`** = *"Here's where to introduce yourself"* — same as gateway.
- 🔧 **Technical:**
    - **`SPRING_DATASOURCE_URL`** = Spring Boot **auto-configures a `DataSource`** (HikariCP by default) using these three env vars. Format: `jdbc:postgresql://HOST:PORT/DATABASE`.
        - **`jdbc`** = **Java Database Connectivity** — the JDBC URL prefix that Java DB drivers recognize.
        - **`postgres`** = **compose service name** = DNS name on `platform` network. ⭐ **This is the magic.** No IPs, no hostnames — just the service name.
        - **`5432`** = postgres's **container port** (the default). **Never** the host port — internal traffic.
        - **`userdb`** = the database **inside** postgres that this app connects to. ⚠️ **This DB must exist** — either via `POSTGRES_DB` env (not set here), or created by a script in `/docker-entrypoint-initdb.d/` (which this file mounts at `./docker/postgres/init`). **Check that init folder contains `CREATE DATABASE userdb;`.**
    - **`SPRING_DATASOURCE_USERNAME` / `PASSWORD`** = Spring auto-config reads these to authenticate. **Must match** the `POSTGRES_USER`/`POSTGRES_PASSWORD` env on the `postgres` service. Since both read `${DB_USER}`/`${DB_PASSWORD}` from the **same** `.env.oracle` file, they're **guaranteed consistent.** ⭐ **(This is the "one source of truth" pattern.)**
    - **`EUREKA_CLIENT_SERVICEURL_DEFAULTZONE`** = same as gateway — **must match exactly** (casing, trailing slash).
- 🔑 **JDBC** = Java DB connectivity API. **DataSource** = Spring's DB connection factory. **HikariCP** = Spring Boot's default connection pool. **Auto-configuration** = Spring Boot reads env vars and wires beans. **Environment variable relaxed binding** = `SPRING_DATASOURCE_URL` ≡ `spring.datasource.url`.
- 🎯 **The naming pattern:** `SPRING_*` env vars are **automatically** mapped to Spring properties. `SPRING_DATASOURCE_URL` → `spring.datasource.url`. This is Spring Boot's **relaxed binding** — why you can set application config **purely via env vars**, no `application.properties` edits. ⭐

---

## Lines 59–61
```yaml
    ports:
      - "8081:8081"
    networks:
      - platform
```
- 🏠 **Analogy:** *"Open **street window 8081** and put this shop on the **`platform` hallway**."*
- 🔧 **Technical:** Same pattern. **⚠️ You probably don't need to expose `8081` publicly** — the gateway reaches `user-service:8081` **internally** via the network. Exposing `8081` publicly is a **security surface** (bypassing the gateway). **Consider removing `ports:` from internal services.**
- 🎯 **Public-vs-internal rule:** Only the **gateway** needs public ports. `discovery-service`, `user-service`, `order-service`, `batch-service`, `postgres` — all reached internally via the `platform` network. **If you remove `ports:` from them, they're still reachable** via `<service-name>:<container-port>` from other containers. ⭐

---

# 📦 SHOP #5 — Order Service (`order-service`)

## Lines 63–79
```yaml
  order-service:
    build: ./order-service
    image: ghcr.io/${GHCR_IMAGE_PREFIX:-spring-microservices-lab}/order-service:latest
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
      SPRING_DATASOURCE_PASSWORD: ${DB_PASSWORD:?DB_PASSWORD is required - pass --env-file .env.oracle}
      EUREKA_CLIENT_SERVICEURL_DEFAULTZONE: http://discovery-service:8761/eureka/
    ports:
      - "8082:8082"
    networks:
      - platform
```
- 🏠 **Analogy:** *"**Identical** to the user-service shop, but its filing cabinet is **`orderdb`** (not `userdb`) and its street window is **8082**."*
- 🔧 **Technical:** **Copy-paste with two differences:**
    1. **`/orderdb`** (vs `/userdb`) — **separate database** in the same postgres instance. **This is the classic "shared instance, separate schemas" pattern** for microservices — logical isolation, not physical. ⚠️ **Trade-off:** if postgres dies, **all three DBs die together.** For real production, you'd run **one postgres per service** (physical isolation). For a **free-tier Oracle VM**, one instance is the only realistic option.
    2. **`8082:8082`** (vs `8081`) — different host port, same container port.
- 🔑 **Schema-per-service** vs **database-per-service** vs **shared database** = the three isolation patterns. Here it's **database-per-service logically** (`orderdb`, `userdb`, `batchdb`), **shared instance physically**.
- 🎯 **Why duplicate instead of a loop?** Docker Compose has **no loops** — you must write every service explicitly. (You *can* use **YAML anchors/`extends`** to reduce duplication — this file doesn't, but a production file often uses `&defaults` / `<<: *defaults` for shared config.)
- ⚠️ **The `orderdb` database must be created** — via `/docker-entrypoint-initdb.d/` init scripts. **Check that folder.**

---

# 📥 SHOP #6 — Batch Service (`batch-service`)

## Lines 81–95
```yaml
  batch-service:
    build: ./batch-service
    image: ghcr.io/${GHCR_IMAGE_PREFIX:-spring-microservices-lab}/batch-service:latest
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
      SPRING_DATASOURCE_PASSWORD: ${DB_PASSWORD:?DB_PASSWORD is required - pass --env-file .env.oracle}
      EUREKA_CLIENT_SERVICEURL_DEFAULTZONE: http://discovery-service:8761/eureka/
      CSV_PATH: /app/data/imports/customers.csv
    ports:
      - "8083:8083"
    volumes:
      - ./batch-service/data:/app/data:ro
    networks:
      - platform
```
- 🏠 **Analogy:**
    - Same shop, but this one **reads customer data from a file** (`CSV_PATH`).
    - **`volumes: - ./batch-service/data:/app/data:ro`** = *"Mount a **tray of CSVs from the host** into the shop's `/app/data` folder, **read-only**."*
    - **`CSV_PATH: /app/data/imports/customers.csv`** = *"The specific **file on the tray** to read."*
- 🔧 **Technical — the new bits:**
    - **`CSV_PATH: /app/data/imports/customers.csv`** = a **custom env var** (not Spring-autoconfigured — your app reads it via `@Value("${CSV_PATH}")` or `@ConfigurationProperties`). **No `SPRING_` prefix** = it's **your** property. ⭐
        - The **file** must **exist on the host** at `./batch-service/data/imports/customers.csv` (relative to the compose file), otherwise the container sees an empty folder.
        - The path `/app/data/...` = **inside the container**.
    - **`volumes: - ./batch-service/data:/app/data:ro`** = **bind mount** host `./batch-service/data` → container `/app/data`, **read-only**.
        - **Why `:ro`?** The batch service only **reads** CSVs — read-only mount prevents accidental corruption and is **defense in depth**.
        - **Why a volume?** To let you update the CSV **without rebuilding the image**. ⚠️ **This is a real operational risk**: if someone uploads a bad CSV, the batch service **immediately** sees it — **no version control on the file** unless you commit the `data/` folder to git. **Consider**: keep CSVs in S3 and download on startup instead of a bind mount (more robust, audit-friendly).
    - **`ports: "8083:8083"`** = again — **internal service**, don't need public. The batch service can be triggered via gateway (`:8080`) or reached internally at `batch-service:8083`.
- 🔑 **Bind mount** = host path → container path. **`:ro`** = read-only. **Custom env var** = not Spring-prefixed, read by app code. **CSV** = Comma-Separated Values.
- 🎯 **This is the only service with a bind mount.** `batch-service` reads input data. If the CSV is **missing**, your app either skips the import (if defensive) or **crashes** (if not). **Add a `healthcheck`** to verify the file exists — you don't have one. 🎯 (See "Reviewer Notes" below.)

---

# 🔒 Lines 97–98 — Persistent Lockers

```yaml
volumes:
  postgres-data:
```
- 🏠 **Analogy:** *"Register the **storage locker** named `postgres-data` in the mall directory so Docker can create it. **This is a declaration, not a mount** — the actual mount happened at line 14."*
- 🔧 **Technical:** The **top-level `volumes:`** key **declares named volumes** to be created. Format can be:
    - **`postgres-data:`** (empty value) = use **Docker's default local driver**.
    - **`postgres-data: { driver: local, driver_opts: {...} }`** = custom storage (NFS, EBS, etc.).
    - **`postgres-data: { external: true }`** = "don't create it; it already exists (created outside compose)." Useful for **shared volumes between multiple compose projects**.
    - ⚠️ **Compose will fail at startup** if a service references a named volume that's **not declared here** (short version: if you're using `volumes:` at the top level, you must declare every named volume).
    - **Physical location:** `/var/lib/docker/volumes/microservices-oracle_postgres-data/_data` (prefix = compose project name).
- 🔑 **Named volume** = Docker-managed persistent storage. **Driver** = storage backend (local, nfs, efs, btrfs…). **External** = "don't manage it." **`_data`** = the actual folder on disk.
- 🎯 **Compose project prefix:** `microservices-oracle` (from `name:`) + `_` + volume name = `microservices-oracle_postgres-data`. ⭐ **This is why `name:` at the top matters.**

---

# 🌐 Lines 100–102 — The Mall Hallway

```yaml
networks:
  platform:
    driver: bridge
```
- 🏠 **Analogy:** *"Create the **`platform` hallway** using the **`bridge` mode** — a small private corridor connecting all shops."*
- 🔧 **Technical:**
    - **`driver: bridge`** = Docker's **default network driver** for user-defined networks. Creates a **virtual Ethernet bridge** (`docker0`-like) on the host, assigns **private IPs** (typically `172.18.0.0/16`, `172.19.0.0/16`, etc.), and provides **embedded DNS** for **service-name resolution**. ⭐
    - **Other drivers:** `host` (share host's network stack — no isolation), `overlay` (multi-host, Swarm), `macvlan` (give container a real IP on your LAN), `none` (no networking).
    - **`bridge` is the right choice for a single-VM deploy.** ✅
- 🔑 **Bridge network** = private virtual LAN. **Embedded DNS** = `127.0.0.11`, resolves service names to container IPs. **`172.x.x.x`** = Docker's private IP range. **Veth pair** = virtual Ethernet cable between the container and the bridge.
- 🎯 **What `driver: bridge` gives you here** — and why it matters:
    1. **Isolation:** containers can't reach **other** compose projects' containers or the host's network by default.
    2. **DNS:** `postgres`, `discovery-service`, `user-service`, `order-service`, `batch-service`, `gateway-service` — all resolvable **by name** from any container on this network. ⭐ **This is why the Eureka URLs and JDBC URLs use service names.**
    3. **Portability:** the IP range changes; the **names never do**. That's the whole point of Compose networking.

---

# 🗺️ PART 2 — THE STARTUP ORDER (WHO WAITS FOR WHOM)

```
┌─────────────────────────────────────────────────────────────────┐
│  docker compose up -d                                           │
│                                                                 │
│   Step 1:  postgres starts (healthcheck every 5s)               │
│                                                                 │
│   Step 2:  discovery-service starts                             │
│            (needs: none)                                        │
│                                                                 │
│   Step 3:  gateway-service starts                               │
│            (needs: discovery-service STARTED only)              │
│                                                                 │
│   Step 4:  user-service starts                                  │
│   Step 5:  order-service starts                                 │
│   Step 6:  batch-service starts                                 │
│            (all need: postgres HEALTHY + discovery STARTED)     │
│                                                                 │
│   ⚠️  All "started" containers then register with Eureka        │
│   ⚠️  Gateway routes to services once Eureka has them           │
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

---

# 📜 PART 3 — GLOSSARY (ALL TERMS & ACRONYMS IN THIS FILE)

### 🐳 Docker / Compose
| Term | Meaning |
|---|---|
| **Docker Compose** ⭐ | Tool to define & run multi-container apps from one YAML. |
| **`docker-compose.yml`** ⭐ | The file (now `compose.yaml` is the modern default name). |
| **`name:`** ⭐ | Compose **project name** (prefixes networks, volumes, containers). |
| **`services:`** ⭐ | Map of container definitions. |
| **Service** ⭐ | A container definition (not the running container). |
| **`image:`** ⭐ | Image to pull/run, or the tag of a built image. |
| **`build:`** ⭐ | Build context folder (with Dockerfile). |
| **Build context** ⭐ | Folder Docker packages for the build. |
| **`container_name:`** ⭐ | Custom container name (⚠️ prevents scaling). |
| **`restart:`** ⭐ | Restart policy: `no` / `always` / `on-failure:N` / `unless-stopped`. |
| **`depends_on:`** ⭐ | Startup dependency (⚠️ not runtime readiness). |
| **`condition: service_started`** ⭐ | Wait for process existence. |
| **`condition: service_healthy`** ⭐ | Wait for healthcheck to pass. |
| **`condition: service_completed_successfully`** | Wait for exit code 0 (one-shot job). |
| **`environment:`** ⭐ | Env vars **inside** the container. |
| **`--env-file`** ⭐ | File for `${VAR}` **interpolation** in the compose file. |
| **`${VAR}`** ⭐ | Interpolation (empty if unset). |
| **`${VAR:-default}`** ⭐ | Value, or **default** if unset/empty. |
| **`${VAR:?error}`** ⭐ | **Fail loud** with error if unset/empty. |
| **`ports:`** ⭐ | `HOST:CONTAINER` public mapping. |
| **`expose:`** | Declare container port (documentation; not published). |
| **`volumes:`** (service) ⭐ | Mount points (named volumes or bind mounts). |
| **`volumes:`** (top-level) ⭐ | Volume declarations. |
| **Named volume** ⭐ | Docker-managed persistent storage. |
| **Bind mount** ⭐ | Host path → container path. |
| **`:ro` / `:rw`** ⭐ | Read-only / read-write mount mode. |
| **`networks:`** ⭐ | Attach container to network(s). |
| **`driver: bridge`** ⭐ | Default network driver (isolated LAN + DNS). |
| **Embedded DNS** ⭐ | Docker's `127.0.0.11` resolver. |
| **Service name as hostname** ⭐ | `postgres`, `discovery-service`, etc. |
| **Container** ⭐ | A running instance of an image. |
| **Image** ⭐ | Read-only template. |
| **Tag** ⭐ | `name:version`. |
| **`:latest`** ⭐ | Mutable "newest" tag. |
| **Docker Hub** | Public registry (`postgres:17-alpine` pulled from here). |
| **GHCR** ⭐ | GitHub Container Registry (`ghcr.io`). |
| **Registry** | Image warehouse. |
| **`docker compose pull`** | Fetch images from registries. |
| **`docker compose up -d`** | Create/start, detached. |
| **`--remove-orphans`** | Remove containers not in the compose file. |
| **`docker image prune -f`** | Delete dangling images. |

### 🐘 PostgreSQL
| Term | Meaning |
|---|---|
| **PostgreSQL** ⭐ | The database engine (`postgres:17-alpine`). |
| **`17-alpine`** ⭐ | Version 17, Alpine Linux base. |
| **Alpine Linux** ⭐ | ~5 MB minimal Linux distro (musl libc, BusyBox). |
| **`musl libc`** | Lightweight C library (vs glibc). |
| **`glibc`** | GNU C Library. |
| **`PGDATA`** ⭐ | Env var pointing to postgres's data dir. |
| **`/var/lib/postgresql/data`** ⭐ | The **default** postgres data dir (that's why we mount here). |
| **`/docker-entrypoint-initdb.d`** ⭐ | Folder of SQL/shell scripts run **on first init only**. |
| **`initdb`** ⭐ | The process that initializes a fresh data directory. |
| **`pg_isready`** ⭐ | Postgres's readiness probe (`0` = ready). |
| **`POSTGRES_USER`** ⭐ | Superuser name to create. |
| **`POSTGRES_PASSWORD`** ⭐ | Superuser password (**required**). |
| **`POSTGRES_DB`** | Default DB to create (defaults to `POSTGRES_USER`). |
| **`psql`** | Postgres CLI. |
| **`psql -U <user>`** | `pg_isready` equivalent flag. |
| **DB / Database** | A named collection of tables. |
| **Schema** | A namespace inside a DB. |
| **Shared instance / schema-per-service** ⭐ | Three isolation patterns (here: logical DBs, shared instance). |

### ☕ Spring / Java
| Term | Meaning |
|---|---|
| **Spring Boot** ⭐ | Java framework (auto-config, embedded server). |
| **Spring Cloud Netflix Eureka** ⭐ | Service discovery for Spring. |
| **Eureka** ⭐ | Netflix's service discovery server. |
| **Service registration** ⭐ | App tells Eureka "I'm at X". |
| **Service discovery** ⭐ | App asks Eureka "where is Y?". |
| **`EUREKA_CLIENT_SERVICEURL_DEFAULTZONE`** ⭐ | Env var: Eureka server URL. |
| **`/eureka/`** ⭐ | Eureka REST endpoint. |
| **API Gateway** ⭐ | Single public entry point that routes to services. |
| **`SPRING_DATASOURCE_URL`** ⭐ | Env var → `spring.datasource.url`. |
| **`SPRING_DATASOURCE_USERNAME`** ⭐ | Env var → DB username. |
| **`SPRING_DATASOURCE_PASSWORD`** ⭐ | Env var → DB password. |
| **`SPRING_*` prefix** ⭐ | Spring Boot **relaxed binding**: env var → property. |
| **Relaxed binding** ⭐ | `FOO_BAR` ≡ `foo.bar` ≡ `foo-bar`. |
| **JDBC** ⭐ | Java Database Connectivity API. |
| **`jdbc:postgresql://...`** ⭐ | JDBC URL for PostgreSQL. |
| **DataSource** ⭐ | Spring's DB connection factory. |
| **HikariCP** | Spring Boot's default connection pool. |
| **`@Value("${...}")`** | Spring annotation to inject a property. |
| **`@ConfigurationProperties`** | Spring annotation to bind a properties class. |
| **`CSV_PATH`** ⭐ | Custom env var (no `SPRING_` prefix). |
| **CSV** ⭐ | Comma-Separated Values. |

### 🏗️ Infrastructure / Patterns
| Term | Meaning |
|---|---|
| **Microservices** ⭐ | Small independent services communicating over the network. |
| **Service discovery** ⭐ | Finding services by name, not IP. |
| **Startup ordering** ⭐ | `depends_on` — only affects start order, not runtime. |
| **Healthcheck** ⭐ | Probe deciding "is this container actually working?". |
| **`service_healthy`** ⭐ | Depends on healthcheck passing. |
| **`start_period`** | Grace period before failures count (⚠️ not used here). |
| **`interval` / `timeout` / `retries`** ⭐ | Healthcheck timing knobs. |
| **Readiness vs liveness** | Readiness = "can I serve traffic?" Liveness = "am I dead?". |
| **Environment variable injection** | Passing config via env (12-factor pattern). |
| **12-factor app** | 12 best practices for cloud-native apps (config in env, stateless, etc.). |
| **Principle of least privilege** | Grant only the permissions needed. |
| **Defense in depth** | Multiple layers of security (e.g., `:ro` mounts). |

### 🔧 Shell / CLI
| Term | Meaning |
|---|---|
| **`--env-file`** ⭐ | File for `${VAR}` interpolation. |
| **`-f docker-compose.oracle.yml`** ⭐ | Use this specific compose file. |
| **`pull`** ⭐ | Fetch images from registry. |
| **`up -d`** ⭐ | Create/start detached. |
| **`down`** | Stop & remove containers + networks (⚠️ keeps volumes). |
| **`down -v`** | ⚠️ Also removes **volumes** → **data loss**. |
| **`--build`** | Rebuild images before `up`. |
| **`--remove-orphans`** | Remove stale containers. |
| **`--force-recreate`** | Recreate containers even if config unchanged. |
| **`docker compose config`** | **Validate & print** the interpolated compose (great for debugging `${VAR:?}` errors). ⭐ |
| **`docker compose logs -f <svc>`** | Stream logs of a service. |
| **`docker compose ps`** | Show service status. |
| **`docker compose exec <svc> sh`** | Shell into a running container. |

---

# 🚨 PART 4 — REVIEWER NOTES (production-readiness questions)

| # | Observation | Why it matters |
|---|---|---|
| 1 | **Every internal service has `ports:`** | `discovery-service:8761`, `user-service:8081`, `order-service:8082`, `batch-service:8083` all expose **public host ports** — bypassing the gateway. **Security surface.** Only `gateway-service:8080` needs public exposure. **Remove `ports:` from the others** — they're still reachable internally by service name. |
| 2 | **`depends_on: discovery-service` uses `service_started`** | This is **correct** — Eureka clients retry registration. Don't change to `service_healthy` unless you add a `healthcheck:` on Eureka (this file doesn't define one). |
| 3 | **`postgres` has `depends_on`-esque ordering** | ✅ `service_healthy` is **the right choice** for a DB. |
| 4 | **No `start_period` on postgres healthcheck** | First `initdb` can take **10–30s**. Add `start_period: 30s` to avoid transient `unhealthy` during first boot. |
| 5 | **No `healthcheck` on any app service** | If `user-service` hangs on startup (wrong DB creds), Compose **can't know**. Add `healthcheck:` with `curl -f http://localhost:8081/actuator/health` (Spring Actuator). ⭐ **This is the single biggest production gap.** |
| 6 | **`batch-service` has no healthcheck on the CSV** | If `CSV_PATH` file is missing → the app either crashes silently or skips the import. Add a healthcheck, or validate on startup with a clear error. |
| 7 | **No resource limits (`deploy.resources.limits`)** | On a **free-tier Oracle Ampere VM** (very limited RAM), one runaway service can **OOM-kill** the whole VM. Consider limits (requires Swarm mode, or `mem_limit:` / `cpus:` in Compose V2 for local). |
| 8 | **No `logging:` config** | Docker's default `json-file` driver has **no size limit** → logs can fill the disk. Add `logging: { driver: json-file, options: { max-size: "10m", max-file: "3" } }`. ⭐ **Critical on small VMs.** |
| 9 | **`container_name:` on every service** | Prevents **horizontal scaling** (`docker compose up --scale user-service=2` will fail). Fine for single-VM, **don't do this** if you ever move to Swarm/K8s. |
| 10 | **No `version:` at the top** | ✅ **Correct** — `version:` is deprecated in Compose V2. **Don't add it back.** |
| 11 | **`.env.oracle` is mounted nowhere** | ⚠️ `.env.oracle` is **read by Compose for interpolation** — it's **not** a container file. **Never** mount it in (`:ro` on a `.env` defeats the purpose of Docker secrets — the env vars are already inside the container). If your app also reads `.env.oracle` **as a file**, then you'd add `env_file:` — **but this file doesn't**, so it's correctly not mounted. |
| 12 | **`.env.oracle` on the VM** | The deploy script asserts it exists (`test -f .env.aws` for AWS, `test -f .env.oracle` for Oracle). ✅ **Correct pattern.** |
| 13 | **`image:` name pattern is `owner/repo/service`** | In the Oracle deploy, `GHCR_IMAGE_PREFIX` is lowercased `owner/repo` — so the full tag becomes `ghcr.io/owner/repo/user-service:latest`. ✅ **Matches the CI push pattern** from `ci.yml` (`ghcr.io/<ns>/<svc>:latest`). |
| 14 | **`:latest` is mutable** | No rollback. For production, also tag with `${{ github.sha }}` and reference that in compose (via env var). **Add this to CI and compose.** ⭐ |
| 15 | **`restart: unless-stopped` on postgres** | ✅ Correct for DBs. For one-shot batch jobs, you'd **not** want this (it would loop on failure) — `on-failure:N` is better for batch. |
| 16 | **`ports:` on postgres?** | ✅ **None** — good. Database is **not** publicly exposed. Only reachable on the `platform` network by service name. **Correct security posture.** |
| 17 | **Single postgres for 3 DBs** | Logical isolation (DB-per-service) but physical single point of failure. Acceptable for free-tier; **document it.** |
| 18 | **No backup strategy** | ⚠️ `postgres-data` is a **named volume on the VM**. If the VM dies, the DB dies. **Add a cron backup** (e.g., `pg_dump` to S3 / external storage) **outside this compose file.** ⭐ **Critical for anything with real data.** |
| 19 | **No `read_only: true` on app containers** | Hardening: `read_only: true` + `tmpfs: /tmp` makes the container's filesystem immutable (except `/tmp`). **Defense in depth.** |
| 20 | **`./batch-service/data` is a bind mount** | ⚠️ Tied to the VM's filesystem. If the VM is recreated, the CSVs are gone **unless git keeps them**. Consider S3 for durable, versioned CSV storage. |

**Top 5 one-line upgrades:**

```yaml
# 1. Only expose the gateway publicly
#    (remove ports: from discovery-service, user-service, order-service, batch-service)

# 2. Add a start_period to the postgres healthcheck
      start_period: 30s

# 3. Add a healthcheck to each Spring service
    healthcheck:
      test: ["CMD-SHELL", "curl -fsS http://localhost:8081/actuator/health || exit 1"]
      interval: 10s
      timeout: 5s
      retries: 5
      start_period: 40s

# 4. Cap log file size on every service
    logging:
      driver: json-file
      options: { max-size: "10m", max-file: "3" }

# 5. Pin the image to an immutable tag (CI must also push the SHA tag)
    image: ghcr.io/${GHCR_IMAGE_PREFIX:-spring-microservices-lab}/user-service:${IMAGE_TAG:-latest}
```

---

# 🎬 PART 5 — THE WHOLE FILE IN ONE BREATH

> 👶 **Baby version:** *"Here's the plan for **Oracle Plaza**, our tiny mall. It has **6 shops**: a **filing room (postgres)** that must be **healthy** before anyone uses it, an **announcement board (discovery-service)** that tells everyone where everyone is, a **front door (gateway-service)** for visitors, and **three working shops (user, order, batch)** that **only open after the filing room is healthy and the announcement board has opened.** Each working shop knows the **filing room's address** (`postgres:5432`), **which cabinet** to use (`userdb` / `orderdb` / `batchdb`), the **secret handshake** (`${DB_PASSWORD:?}` — *required*, or the **whole mall refuses to open**), and the **announcement board's address** (`discovery-service:8761/eureka/`). The **filing room's data lives in a permanent locker** (`postgres-data` volume) so it survives a rebuild. **Only the front door (8080) and the announcement board's window (8761) face the street** — everyone else is inside. **All shops share the same hallway** (`platform` bridge network) so they can **walk to each other by name.**"*

> 🧑‍💻 **Tech version:** *"Compose project `microservices-oracle` with 6 services on a user-defined `bridge` network `platform`. **`postgres:17-alpine`** with `POSTGRES_USER` (`${DB_USER:-postgres}`) and required `POSTGRES_PASSWORD` (`${DB_PASSWORD:?...}`), persisted via named volume `postgres-data` at `/var/lib/postgresql/data`, seeded by init scripts in `./docker/postgres/init` (`:ro` at `/docker-entrypoint-initdb.d`), with a `pg_isready` healthcheck (5s/3s/10). **`discovery-service`** builds from `./discovery-service`, tagged `ghcr.io/${GHCR_IMAGE_PREFIX:-...}/discovery-service:latest`, exposed on `8761`. **`gateway-service`** depends on discovery `service_started`, with `EUREKA_CLIENT_SERVICEURL_DEFAULTZONE=http://discovery-service:8761/eureka/`, exposed on `8080`. **`user-service`**, **`order-service`**, **`batch-service`** each depend on `postgres: { condition: service_healthy }` and `discovery-service: { condition: service_started }`, each with `SPRING_DATASOURCE_URL=jdbc:postgresql://postgres:5432/<db>` (per-service DB), `${DB_USER}`/`${DB_PASSWORD:?}` from the same `.env.oracle`, the Eureka URL, exposed on `8081`/`8082`/`8083`. **`batch-service`** also mounts `./batch-service/data` `:ro` at `/app/data` and sets `CSV_PATH=/app/data/imports/customers.csv`. All services use `restart: unless-stopped` and `container_name:` for stable names. Top-level `volumes: { postgres-data }` and `networks: { platform: { driver: bridge } }`. **`--env-file .env.oracle`** supplies every `${...}` interpolation. **No `version:` key** (Compose V2)."*

---

# 🆚 BONUS — ORACLE compose vs AWS compose (same services, different physics)

| Aspect | `docker-compose.oracle.yml` (this file) | `docker-compose.aws.yml` (from your AWS file) |
|---|---|---|
| **Image build** | **CI builds → GHCR → VM pulls** (`docker compose pull`) | **VM builds locally** (`docker compose up --build`) |
| **Image source** | `ghcr.io/${GHCR_IMAGE_PREFIX}/...:latest` | `build: ./service` (local Dockerfile) |
| **JDK install** | **In CI**, baked into image | **On EC2**, via `dnf install` before `compose up` |
| **Architecture** | **arm64** (Oracle Ampere VM) | **amd64** (typical EC2) — **no QEMU needed** |
| **Deploy speed** | Faster (just pull) | Slower (build on instance) |
| **What's tested ≠ what runs?** | ✅ **Same artifact** (CI-built image) | ⚠️ **Different** (EC2 rebuilds) |
| **Disk pressure** | ⚠️ Pull = new layers; `prune` essential | ⚠️ Build = lots of layers; `prune` essential |
| **Compose invocation** | `docker compose --env-file .env.oracle -f docker-compose.oracle.yml pull` then `up -d --remove-orphans` | `docker compose --env-file .env.aws -f docker-compose.aws.yml up -d --build` |

**The 5 key takeaways for an interview:**
1. **`${VAR:-default}` vs `${VAR:?error}`** — pocket default vs fail-loud. Use `:?` for **required secrets** (it makes the missing-config error **self-documenting**).
2. **`depends_on` with `condition: service_healthy`** = real DB readiness. **Short form / `service_started` = only startup order.** This distinction is a top interview question.
3. **Named volumes (`postgres-data`) vs bind mounts (`./batch-service/data`)** — persistent DB storage vs host-provided files. **Never** mount DB data as a bind mount on a cloud VM (ownership/permission landmines).
4. **Service name = DNS name** on a user-defined bridge network. **This is why** `postgres:5432` and `discovery-service:8761` work — no IPs, no `/etc/hosts` edits.
5. **Only the gateway should be publicly exposed.** Everything else is internal on `platform`. Removing the extra `ports:` is the **single biggest security win** in this file.

You now understand every line, every acronym, and every analogy. 🎉