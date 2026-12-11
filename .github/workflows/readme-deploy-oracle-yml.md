# 🧸 The Baby-Simple Story of Your `deploy.yml` File

## The Big Picture First

> Your previous file (`ci.yml`) was the **cake factory's quality inspection** — it checked the cake but threw it away. **This file is the delivery truck.**
>
> Story: *"Every time the head chef publishes the final recipe to the `main` shelf (`on: push`), do three things in a **strict chain**:*
> 1. 🧪 **Test kitchen** — taste-test the cake (`test` job).
> 2. 📦 **Packing plant** — bake 5 flavors **in parallel**, put each in a metal box, and **ship the boxes to a shared warehouse** called GHCR (`build-and-push` job).
> 3. 🚚 **Delivery driver** — drive to the **customer's house in Oracle-land**, and tell the butler (Docker Compose) *"swap in the fresh boxes"* (`deploy` job)."
>
> **The golden rule:** each station **refuses to start** until the previous one succeeds. If the taste test fails, nothing ships. If shipping fails, nobody drives anywhere. This is called a **pipeline**.

---

# 📜 PART 1 — LINE-BY-LINE BREAKDOWN

## Lines 1–2
```yaml
name: Deploy Backend to Oracle
```
- 🏠 **Analogy:** The **label on the recipe card**: *"The Delivery Runbook."*
- 🔧 **Technical:** `name` = the workflow's display name in the **Actions** tab.
- 🔑 **Oracle** = **Oracle Cloud Infrastructure (OCI)** — here likely the **Always Free "Ampere A1"** tier (ARM-based VMs). This detail becomes *very* important later (`linux/arm64`).

---

## Lines 4–7
```yaml
on:
  push:
    branches: [ main ]
  workflow_dispatch:
```
- 🏠 **Analogy:** The **doorbells**:
    - `push` to `main` → *"The head chef just published the final recipe — start the delivery!"*
    - `workflow_dispatch` → *"Or the boss presses the big red **manual button** anytime."*
- 🔧 **Technical:**
    - **No `pull_request` trigger** — deliberate. You **never deploy from a PR**, only from merged code on `main`. This is the **single source of truth** pattern.
    - **No `develop` branch** — deploys only from production branch.
- 🔑 **Deploy** = take built artifacts and run them on a real server. **Trigger/Event** = what fires a workflow.

---

## Line 8
```yaml
jobs:
```
- 🏠 **Analogy:** "Here's the **list of stations** in the delivery chain."
- 🔧 **Technical:** A **map** of job IDs. Jobs run **in parallel by default** — but `needs` will serialize them into a chain here.

---

# 🧪 STATION 1 — The Test Kitchen

## Lines 9–10
```yaml
  test:
    runs-on: ubuntu-latest
```
- 🏠 **Analogy:** "**Station 1** = the tasting booth. We rent a **fresh Linux countertop** from the cloud for each run."
- 🔧 **Technical:**
    - `test` = the **job ID**.
    - `runs-on: ubuntu-latest` = the **runner image** (GitHub-hosted Ubuntu LTS VM).
- 🔑 **Runner** = the ephemeral VM that executes the job. **LTS** = Long Term Support.

---

## Lines 11–13
```yaml
    steps:
      - uses: actions/checkout@v4
```
- 🏠 **Analogy:** "Grab a **copy of the recipe book** from the warehouse onto the counter."
- 🔧 **Technical:** `actions/checkout@v4` clones your repo into `$GITHUB_WORKSPACE` on the runner. **Without this, the VM is empty** — it starts as a bare machine.
- 🔑 **Checkout** = *git clone* onto the runner.

---

## Lines 14–19
```yaml
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: '21'
          cache: maven
```
- 🏠 **Analogy:** "Install **Oven Model 21** from the **Temurin** brand, and stock a **reusable pantry** (`cache: maven`) so we don't re-order flour (dependencies) on every delivery."
- 🔧 **Technical:**
    - `temurin` = Eclipse Adoptium's free, production-grade **OpenJDK** build.
    - `java-version: '21'` = pin the major version (must match the app & Lombok compatibility).
    - `cache: maven` = caches **`~/.m2/repository`** between runs → huge speedup.
- 🔑 **JDK** = Java Development Kit. **Maven** = Java build/dependency tool. **`~/.m2`** = Maven's local download cache.

---

## Lines 20–21
```yaml
      - name: Build & Test
        run: ./mvnw -B clean verify
```
- 🏠 **Analogy:** "**Bake from scratch and taste-test every slice.**"
- 🔧 **Technical:**
    - `./mvnw` = **Maven Wrapper** — downloads the exact Maven version itself → **reproducible builds** everywhere.
    - `-B` = batch mode (clean, non-interactive CI logs).
    - `clean` = wipe `target/` (previous build output).
    - `verify` = runs **`compile` → `test` (unit) → `package` → `integration-test` → `verify`**. Fails the whole workflow if any test fails.
- 🔑 **Surefire** = unit-test plugin. **Failsafe** = integration-test plugin. **`target/`** = Maven's output folder.

> ⚠️ **Note:** This station is essentially a **duplicate of `ci.yml`'s job**. Many teams remove it here and rely on `ci.yml` having already passed. Keeping it is a **safety belt** (main could have been broken by a direct push, or `ci.yml` might be disabled).

---

# 📦 STATION 2 — The Packing Plant (5 parallel flavors)

## Lines 23–25
```yaml
  build-and-push:
    needs: test
    runs-on: ubuntu-latest
```
- 🏠 **Analogy:** *"Don't start packing until the **tasting booth says PASS**."*
- 🔧 **Technical:** `needs: test` creates a **dependency edge** → `build-and-push` **waits** for `test` to succeed. If `test` fails, this job is **skipped entirely**.
- 🔑 **`needs`** = job dependency. **DAG** = Directed Acyclic Graph of jobs (must be cycle-free).

---

## Lines 26–28
```yaml
    permissions:
      contents: read
      packages: write
```
- 🏠 **Analogy:** "Here's your **key card**: you can **LOOK** at the blueprint (`contents: read`) and you're **allowed to deposit boxes in the shared warehouse** (`packages: write`)."
- 🔧 **Technical:** Scopes the auto-issued **`GITHUB_TOKEN`**:
    - `contents: read` — read repo code.
    - `packages: write` — **push images to GHCR** (`ghcr.io`). ⬅️ *This is the permission that makes `push: true` work.*
    - Follows **least privilege** — nothing else granted.
- 🔑 **GHCR** = **GitHub Container Registry** (GitHub's Docker image warehouse at `ghcr.io`). **`GITHUB_TOKEN`** = ephemeral token auto-injected per run.

---

## Lines 29–31
```yaml
    strategy:
      matrix:
        service: [ discovery-service, gateway-service, user-service, order-service, batch-service ]
```
- 🏠 **Analogy:** "**Five flavors**, five **parallel packing lines**. One instruction sheet, run 5 times simultaneously."
- 🔧 **Technical:** **Matrix fan-out** → **5 parallel job copies**, each with its own fresh VM. Each gets a different `${{ matrix.service }}` value. Wall-clock time ≈ slowest single copy, **not** the sum.
- 🔑 **Matrix** = run the same job N times with different variable values. **`${{ }}`** = expression interpolation.

> ⚠️ **Cost note:** 5 VMs at once. The **first** job to finish populates the Maven cache; the other 4 reuse it.

---

## Lines 32–38 (checkout + JDK — repeated)
```yaml
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: '21'
          cache: maven
```
- 🏠 **Analogy:** "**Each packing line is a brand-new countertop** — so each one needs its **own copy of the recipe** and its **own oven**."
- 🔧 **Technical:** Fresh VM per matrix copy ⇒ no state is shared ⇒ every copy must redo checkout & JDK setup. This is normal (and why caching matters).

---

## Lines 39–40 ⭐ (clever line)
```yaml
      - name: Compute lowercase image namespace
        run: echo "IMAGE_NAMESPACE=${GITHUB_REPOSITORY,,}" >> "$GITHUB_ENV"
```
- 🏠 **Analogy:** *"The warehouse only accepts **lowercase name tags**. Our owner's name might be `JohnDoe` with capitals — so rewrite it as `johndoe` and **write the new name on a sticky note pinned to the wall** so everyone else can see it."*
- 🔧 **Technical — this line does 3 things at once:**
    1. **`${GITHUB_REPOSITORY}`** = a **default GitHub env var** = `"owner/repo"` — e.g., `MyUser/spring-microservices-lab`.
    2. **`${VAR,,}`** = **Bash 4+ lowercase expansion** — converts the whole string to lowercase. ⚠️ Works because the runner's default shell for `run:` is `bash`.
    3. **`>> "$GITHUB_ENV"`** = append to a **special file**. GitHub reads it after the step and **exports each line as an env var for all subsequent steps**.
- 🔑 **`GITHUB_ENV`** = a magic file path. **`>>`** = append (single `>` would overwrite). **`,` `,,`** = bash case-modification operators (`^`/`^^` = uppercase).
- 🎯 **WHY:** **GHCR image paths must be lowercase.** Docker/OCI registries reject uppercase repository names. `${{ github.repository }}` preserves the owner's capitalization, so it would **break the push**.
- ⚠️ **Contrast:** In the **deploy** job, they pass the *original* `${{ github.repository }}` and lowercase it *remotely* with `tr` — because `$GITHUB_ENV` is **per-job**, it doesn't carry across jobs.

---

## Lines 41–42
```yaml
      - name: Package service
        run: ./mvnw -B -pl ${{ matrix.service }} -am package -DskipTests
```
- 🏠 **Analogy:** "Bake **only this one flavor** (`-pl`), also baking any **shared base batter** it needs (`-am`), and **skip the tasting** (`-DskipTests`) because Station 1 already tasted it. Output = a **sealed cake tin** (`.jar`)."
- 🔧 **Technical:**
    - `-pl <module>` = **`--projects`** → build only this module.
    - `-am` = **`--also-make`** → also build **upstream modules** it depends on (shared libs), so the jar exists.
    - `package` = Maven phase producing `target/*.jar`.
    - `-DskipTests` = **compile** tests but **don't run** them (already ran in `test`). Saves minutes × 5 services.
- 🔑 **Module** = sub-project in a multi-module Maven build. **JAR** = Java ARchive. **`-D`** = set a system property.

---

## Lines 43–44
```yaml
      - name: Set up QEMU (build ARM64 images for the Ampere VM)
        uses: docker/setup-qemu-action@v3
```
- 🏠 **Analogy:** *"Our **kitchen countertop is an American 110V socket** (x86_64), but the **customer's house is European 220V** (ARM64). QEMU is a **universal travel adapter + interpreter** — it lets an American kitchen **build a European appliance**."*
- 🔧 **Technical:**
    - **QEMU** = an open-source **emulator/virtualizer**. In user-mode with **binfmt_misc**, it lets the kernel **transparently run ARM64 binaries on an x86_64 machine**.
    - GitHub's `ubuntu-latest` runners are **`amd64`/x86_64**. The Oracle Ampere A1 VM is **`arm64`/aarch64**. Docker image architectures are **not interchangeable** — an amd64 image **won't run** on ARM.
    - `docker/setup-qemu-action@v3` registers QEMU binfmt handlers so the arm64 base images (and their build steps) can execute during the build.
- 🔑 **QEMU** = Quick EMUlator. **ARM64 / aarch64** = 64-bit ARM CPU architecture. **amd64 / x86_64** = 64-bit Intel/AMD architecture. **Ampere A1** = Oracle Cloud's **ARM-based** CPU offering (the famous *always-free* one). **binfmt** = kernel feature mapping foreign binaries to an interpreter.
- ⚠️ **Speed cost:** QEMU emulation is **slow** (often 5–20× slower than native). That's why this job is per-service (parallel) and uses `-DskipTests`.

---

## Lines 45–46
```yaml
      - name: Set up Docker Buildx
        uses: docker/setup-buildx-action@v3
```
- 🏠 **Analogy:** *"Give the chef the **pro kitchen robot** (Buildx) instead of the basic toaster — it can **bake for multiple countries at once**, cache ingredients, and export the result."*
- 🔧 **Technical:**
    - **BuildKit** = Docker's modern build engine (replaces legacy builder). **Buildx** = a **CLI plugin** that drives BuildKit.
    - Required for **multi-platform builds** (`platforms:`), **cache export/import**, and **`docker/build-push-action`**.
    - Creates a dedicated **builder instance** (`docker-container` driver) that the next step uses.
- 🔑 **Buildx** = Docker Build extension. **BuildKit** = the underlying build engine. **Multi-platform** = one build producing images for several CPU architectures.

---

## Lines 47–52
```yaml
      - name: Login to GHCR
        uses: docker/login-action@v3
        with:
          registry: ghcr.io
          username: ${{ github.actor }}
          password: ${{ secrets.GITHUB_TOKEN }}
```
- 🏠 **Analogy:** *"Show your **ID badge at the warehouse gate**. The gate is GHCR. Your name is the person who triggered this run; your **badge** is the temporary `GITHUB_TOKEN`."*
- 🔧 **Technical:**
    - `docker/login-action@v3` runs `docker login` under the hood.
    - `registry: ghcr.io` = GitHub Container Registry host.
    - `username: ${{ github.actor }}` = **whoever triggered the run** (the pushing user or the PR author). Standard convention for GHCR.
    - `password: ${{ secrets.GITHUB_TOKEN }}` = the **auto-issued** token — *no manual secret needed*. Its ability to push comes from `permissions: packages: write`.
- 🔑 **`github.actor`** = the username that initiated the workflow. **`secrets.*`** = encrypted repository/organization secrets (here, the built-in `GITHUB_TOKEN` is exposed as a secret automatically).

---

## Lines 53–60 ⭐ (the actual shipping)
```yaml
      - name: Build and Push Image (linux/arm64)
        uses: docker/build-push-action@v5
        with:
          context: ./${{ matrix.service }}
          platforms: linux/arm64
          push: true
          tags: ghcr.io/${{ env.IMAGE_NAMESPACE }}/${{ matrix.service }}:latest
```
- 🏠 **Analogy:**
    - `context` = **which recipe folder** to follow (`./user-service` holds the `Dockerfile`).
    - `platforms: linux/arm64` = *"Bake the **European version**, not the American one."*
    - `push: true` = *"**Don't just bake it — load it onto the truck and deliver it to the warehouse.**"* (Without this, the image stays on the runner and **vanishes** when the VM dies!)
    - `tags` = the **shipping label**: `warehouse/owner/repo/service-name:latest`.
- 🔧 **Technical:**
    - `context` = the **build context folder** sent to BuildKit. `COPY`/`ADD` in the Dockerfile can only reach inside this folder. ⚠️ **Key detail:** context is `./user-service`, *not* the repo root — so the Dockerfile must `COPY` the **already-built jar** from inside that service folder.
    - `platforms: linux/arm64` → BuildKit pulls **arm64 base images** (via QEMU) and produces an **arm64-only** image.
    - `push: true` → pushes to the registry **as part of the build step** (no separate `docker push`).
    - `tags` = `ghcr.io/<owner>/<repo>/<service>:latest`.
    - `${{ env.IMAGE_NAMESPACE }}` = reads the variable written into `$GITHUB_ENV` **two steps earlier**. ✅ This is why that lowercase line existed.
- 🔑 **Image** = read-only packaged template. **Tag** = `name:version`. **Registry** = image warehouse. **Build context** = folder Docker can access during build.
- ⚠️ **`:latest` caveat:** `latest` is **mutable** — every run overwrites it. That's why the deploy uses `pull` to always fetch the newest. But it's **not rollback-friendly**; production usually also tags with `${{ github.sha }}` for traceability. (Your `ci.yml` did use the SHA! This file doesn't — a trade-off.)

---

# 🚚 STATION 3 — The Delivery Truck

## Lines 62–65
```yaml
  deploy:
    needs: build-and-push
    runs-on: ubuntu-latest
```
- 🏠 **Analogy:** *"The truck only leaves **after all 5 boxes are in the warehouse**."*
- 🔧 **Technical:** `needs: build-and-push` — the deploy waits for the **entire matrix** (all 5 services) to finish pushing. If **any one** of the 5 fails, the **whole job fails** → **deploy never runs**.
- 💡 **Why this matters:** all-or-nothing. Prevents deploying 4 new services + 1 stale one (which can cause version-mismatch bugs in microservices).

---

## Lines 66–68
```yaml
    permissions:
      contents: read
      packages: read        # required to docker login ghcr.io and pull the images
```
- 🏠 **Analogy:** *"The driver's badge is **read-only at the warehouse** — he can **TAKE boxes out** (`packages: read`) but **cannot put new ones in**."*
- 🔧 **Technical:** `packages: read` lets the `GITHUB_TOKEN` **authenticate to GHCR for pulling**. Without it, the remote `docker login` succeeds but `docker pull` → **403 Forbidden**.
- ⚠️ **Important nuance:** the **`docker login` runs on the remote VM**, using the token passed over SSH — but the token's **permissions were baked in by this job's `permissions:` block**. That's why the comment exists.

---

## Lines 69–73
```yaml
    steps:
      - name: Deploy via SSH
        uses: appleboy/ssh-action@v1
        env:
          GHCR_USERNAME: ${{ github.actor }}
          GHCR_TOKEN: ${{ secrets.GITHUB_TOKEN }}
          IMAGE_NAMESPACE: ${{ github.repository }}
```
- 🏠 **Analogy:** *"Step 1: prepare the **driver's clipboard** with three facts: **his name**, his **temporary badge**, and the **warehouse shelf address**."*
- 🔧 **Technical:**
    - **`appleboy/ssh-action`** = a **popular third-party** (community, not official) action that SSHs into a remote host and runs a script. Uses `ssh2` / Go under the hood.
    - **`env:` at step level** = environment variables for **this step**. ⚠️ These do **not** automatically travel to the remote machine — see `envs:` next.
    - `GHCR_USERNAME` = the actor.
    - `GHCR_TOKEN` = the `GITHUB_TOKEN` (scoped `packages: read` by this job).
    - `IMAGE_NAMESPACE` = **`${{ github.repository }}`** = `"Owner/repo"` — **with original capitalization**. It gets lowercased **remotely** below.
- 🔑 **SSH** = **Secure Shell** — encrypted remote login protocol (port 22). **`env:`** = step-scoped env vars.

---

## Lines 74–80
```yaml
        with:
          host: ${{ secrets.ORACLE_VM_IP }}
          username: ubuntu
          key: ${{ secrets.ORACLE_SSH_KEY }}
          envs: GHCR_USERNAME,GHCR_TOKEN,IMAGE_NAMESPACE
          script: |
```
- 🏠 **Analogy:**
    - `host` = **the customer's address** (IP).
    - `username: ubuntu` = **which keyhole** to knock on (the default user on Ubuntu cloud images).
    - `key` = **the house key** (your private SSH key).
    - `envs:` = *"These are the **only clipboard items** you're allowed to carry **through the door**."*
- 🔧 **Technical:**
    - `host` = `secrets.ORACLE_VM_IP` — the VM's **public IP**, stored as a repo secret (never hardcoded).
    - `username: ubuntu` = **default login user** on Oracle/Ubuntu cloud images.
    - `key` = the **private key** (PEM/OpenSSH). ⚠️ Must match the **public key** in `~/.ssh/authorized_keys` on the VM.
    - **`envs:`** = the action's **explicit allow-list** of variables to **forward into the remote session**. This is a **security feature** — by default nothing is forwarded.
    - `script: |` = **YAML literal block** — everything indented below is a **single multi-line shell script** run **on the remote VM**.
- 🔑 **Secret** = encrypted, masked value (shown as `***` in logs). **`|` (pipe)** = YAML block scalar. **PEM** = Privacy-Enhanced Mail (key file format).
- 🎯 **`env` vs `envs`** — the #1 confusion here:
    - **`env:`** (YAML key) = variables for the **GitHub runner** step.
    - **`envs:`** (action input) = variables **forwarded over SSH** to the **remote script**.

---

# 🖥️ The Remote Script (runs ON the Oracle VM)

```bash
set -e
```
- 🏠 **Analogy:** *"**If any step in this to-do list fails, STOP the whole thing immediately** — don't keep going and make a mess."*
- 🔧 **Technical:** `set -e` (a.k.a. `errexit`) → **the shell exits on the first non-zero exit code**. Without it, a failed `git pull` would be ignored and the deploy would continue with stale code. **This is the single most important line in any deploy script.**
- 🔑 **Exit code** = `0` = success, non-zero = failure.

---

```bash
cd ~/spring-microservices-lab
```
- 🏠 **Analogy:** *"Walk into the **kitchen** (project folder) on the customer's premises."*
- 🔧 **Technical:** `cd` = change directory. `~` = the **home directory** (`/home/ubuntu`). This folder must **already exist** on the VM (usually cloned once manually during setup).
- ⚠️ If the folder doesn't exist, `cd` fails and `set -e` aborts. Good.

---

```bash
git fetch origin main
git reset --hard origin/main
```
- 🏠 **Analogy:**
    - `fetch` = *"Go ask the warehouse **what the latest blueprint looks like** — but just **bring back the notes**, don't change anything yet."*
    - `reset --hard` = *"**Throw away whatever doodles are on our local blueprint** and **copy the official one exactly**. No arguments."*
- 🔧 **Technical:**
    - `git fetch origin main` = download the latest `main` ref **without merging**.
    - `git reset --hard origin/main` = **force** the local branch to be **byte-identical** to the remote. Discards **all local uncommitted changes**.
    - 🎯 **Why `--hard`?** The VM might have local edits (debug tweaks, old files). A deploy must be **100% reproducible** — anything not in Git shouldn't survive.
- 🔑 **`origin`** = the default remote name. **`--hard`** = also reset the working tree (deletes changed files), not just the commit pointer.
- ⚠️ **Alternative:** `git pull --ff-only` is safer in general, but `reset --hard` is the standard for **deploy targets**.

---

```bash
test -f .env.oracle || { echo "ERROR: ~/spring-microservices-lab/.env.oracle is missing"; exit 1; }
```
- 🏠 **Analogy:** *"Before we unlock the pantry, **check that the secret ingredient list is actually there**. If not — **scream loudly and leave immediately**."*
- 🔧 **Technical:**
    - `test -f <file>` = returns exit 0 if the file **exists and is a regular file**.
    - `||` = **OR** — run the right side **only if the left side failed**.
    - `{ ...; ...; }` = a **command group**.
    - `exit 1` = **non-zero exit** → propagates back through SSH → **the GitHub job fails** → you get an email. 🎯
- 🎯 **Why:** `.env.oracle` holds **secrets** (DB passwords, API keys) and is **gitignored** — so `git reset --hard` doesn't create it. If it's missing, Compose would start with **empty passwords** or crash confusingly. **Fail loud and early** is a deploy best practice.
- 🔑 **`||`** = shell OR. **gitignore** = files Git never tracks.

---

```bash
export GHCR_IMAGE_PREFIX=$(echo "$IMAGE_NAMESPACE" | tr '[:upper:]' '[:lower:]')
```
- 🏠 **Analogy:** *"Rewrite the **warehouse shelf address in lowercase** (the warehouse's rule) and stick it on your clipboard as `GHCR_IMAGE_PREFIX`."*
- 🔧 **Technical:**
    - `IMAGE_NAMESPACE` = the SSH-forwarded value (`"Owner/repo"` with capitals).
    - `echo ... | tr '[:upper:]' '[:lower:]'` = **`tr`** (translate) → lowercase.
        - `[:upper:]` / `[:lower:]` = **POSIX character classes**.
    - `$( ... )` = **command substitution** — the output becomes the value.
    - `export` = makes it available to **child processes** — importantly **`docker compose`**, which will interpolate it.
- 🔑 **`tr`** = translate characters. **`$()`** = command substitution. **`export`** = put into the shell's environment.
- 🎯 **Why here and not `$GITHUB_ENV`?** `$GITHUB_ENV` **doesn't cross job boundaries** — the deploy job is a **different VM**. So it's recomputed **on the remote**.
- 💡 **Could be shorter:** `export GHCR_IMAGE_PREFIX="${IMAGE_NAMESPACE,,}"` (bash) — but `tr` is **POSIX** and works in `sh` too. The script here is likely run with `sh`.

---

```bash
echo "$GHCR_TOKEN" | docker login ghcr.io -u "$GHCR_USERNAME" --password-stdin
```
- 🏠 **Analogy:** *"**Slide your badge under the door** at the warehouse gate — don't **shout your badge number out loud**."*
- 🔧 **Technical:**
    - `docker login ghcr.io` = authenticate to the registry and store credentials in `~/.docker/config.json`.
    - `-u "$GHCR_USERNAME"` = username.
    - **`--password-stdin`** = read the password from **stdin** instead of `--password`. 🎯 **Security critical:** `--password foo` puts the secret in the **process list** (`ps aux`) and **shell history** — visible to anyone on the box. `--password-stdin` avoids both.
    - `echo "$GHCR_TOKEN" |` = pipes the token into stdin.
- 🔑 **stdin** = standard input. **`-u`** = username flag.
- ⚠️ **Note:** credentials persist in `~/.docker/config.json` on the VM. For a hardened setup you'd `docker logout` at the end.

---

```bash
docker compose --env-file .env.oracle -f docker-compose.oracle.yml pull
```
- 🏠 **Analogy:** *"Using the **secret ingredient list** (`.env.oracle`) and the **production recipe** (`docker-compose.oracle.yml`), go to the warehouse and **fetch fresh boxes for every service**."*
- 🔧 **Technical:**
    - **`docker compose`** = Compose **V2** (plugin form; the old form was `docker-compose` with a hyphen).
    - **`--env-file .env.oracle`** = load variables for **`${VAR}` interpolation inside the compose file** (e.g., `image: ghcr.io/${GHCR_IMAGE_PREFIX}/user-service:latest`, `POSTGRES_PASSWORD: ${DB_PASS}`). ⚠️ It also sets **container** env vars if `env_file:` is used in the compose file — but `--env-file` is primarily for **interpolation**.
    - **`-f docker-compose.oracle.yml`** = use this specific compose file instead of the default `docker-compose.yml`. 🎯 **Pattern:** `docker-compose.yml` for **local dev**, `docker-compose.oracle.yml` for **the ARM VM** — same services, different config (image registry paths, resource limits, no bind mounts, etc.).
    - **`pull`** = fetch the **latest** `:latest` images for every service **in the compose file**. 🎯 **This is where the new images actually come down** — without `pull`, `up -d` would silently reuse **stale local images**.
- 🔑 **Docker Compose** = tool to define/run **multi-container** apps from one YAML file. **Image pull** = download image layers from a registry.

---

```bash
docker compose --env-file .env.oracle -f docker-compose.oracle.yml up -d --remove-orphans
```
- 🏠 **Analogy:** *"Now **swap in the new boxes** and **start every appliance**. `-d` = **let it run in the basement, don't stand there watching**. `--remove-orphans` = **throw out any old appliance that's no longer on the recipe**."*
- 🔧 **Technical:**
    - **`up`** = create/recreate and start containers. Compose **diffs** the config: if an image changed, it **recreates** that container; unchanged ones are left alone.
    - **`-d`** = **detached** — run in the background, don't stream logs (which would hang the SSH session forever).
    - **`--remove-orphans`** = remove containers belonging to services **that no longer exist** in the compose file (e.g., you deleted a service). Without it, they keep running and hog memory. 🎯 Critical on a **small free-tier VM**.
- 🔑 **Detached mode** = background. **Orphan container** = running container not defined in the current compose file. **Recreate** = stop + remove + start with new image.

---

```bash
docker image prune -f
```
- 🏠 **Analogy:** *"Sweep up the **old, unused boxes** and throw them out so the kitchen doesn't fill with trash."*
- 🔧 **Technical:** `docker image prune` removes **dangling images** (untagged `<none>:<none>` layers left behind after re-tagging/re-pulling). `-f` = force, **no interactive prompt** (essential in a non-TTY SSH session — without `-f` it would **hang waiting for input**).
- 🎯 **Why:** Every deploy pulls a new `:latest`, leaving the **old** one as a dangling image. On a **free-tier VM with limited disk**, this fills up fast → `no space left on device`. This is **not optional** in practice.
- 💡 **Stronger version:** `docker image prune -af` (all unused, not just dangling) or `docker system prune -af --volumes` (⚠️ never with `--volumes` on prod — you'd nuke your DB data).
- 🔑 **Dangling image** = untagged image layers with no reference. **`-f`** = force / no prompt.

---

# 🗺️ PART 2 — THE FULL PIPELINE AS A PICTURE

```
   ┌──────────────────────────────────────────────────────────────┐
   │  TRIGGER: push to main  OR  manual button                    │
   └───────────────────────────┬──────────────────────────────────┘
                               ▼
              ┌────────────────────────────────┐
   STATION 1  │  test  (ubuntu, JDK 21)        │
              │  checkout → setup-java →       │
              │  ./mvnw clean verify           │
              └───────────────┬────────────────┘
                    needs ✅ (fail ⇒ stop)
                              ▼
              ┌────────────────────────────────────────────┐
   STATION 2  │  build-and-push  × 5  (PARALLEL)           │
              │  checkout → JDK → lowercase ns → package   │
              │  → QEMU → Buildx → login GHCR              │
              │  → build arm64 + push :latest              │
              └───────────────┬────────────────────────────┘
                    needs ✅ (ALL 5 must pass)
                              ▼
              ┌────────────────────────────────────────────┐
   STATION 3  │  deploy  (ubuntu runner → SSH → Oracle VM) │
              │  cd repo → git reset --hard origin/main    │
              │  → check .env.oracle                       │
              │  → docker login ghcr.io                    │
              │  → compose pull                            │
              │  → compose up -d --remove-orphans          │
              │  → docker image prune -f                   │
              └────────────────────────────────────────────┘
```

**Box flow:** `source code → .jar (Maven) → Docker image (arm64) → GHCR → Oracle VM container`.

---

# 📜 PART 3 — GLOSSARY (ALL TERMS & ACRONYMS IN THIS FILE)

### 🧩 GitHub Actions / YAML
| Term | Meaning |
|---|---|
| **CI** | Continuous Integration — auto build & test. |
| **CD** | Continuous Delivery/Deployment — auto release. *(This file is CD.)* |
| **Workflow** ⭐ | The whole YAML file. |
| **Job** ⭐ | `test`, `build-and-push`, `deploy` — each on a fresh VM. |
| **Step** ⭐ | One task: `uses:` or `run:`. |
| **Runner** ⭐ | The VM executing the job (`ubuntu-latest`). |
| **`on:`** ⭐ | Trigger block. |
| **`push`** ⭐ | Event: commits uploaded to a branch. |
| **`workflow_dispatch`** ⭐ | Manual-run button. |
| **`jobs:`** ⭐ | Map of jobs. |
| **`needs:`** ⭐ | Job dependency (builds the DAG). |
| **`steps:`** ⭐ | Ordered task list. |
| **`uses:`** ⭐ | Run a pre-built action. |
| **`run:`** ⭐ | Run a shell command. |
| **`with:`** ⭐ | Inputs to an action. |
| **`env:`** ⭐ | Env vars for a step. |
| **`envs:`** ⭐ | ssh-action input: vars **forwarded over SSH**. |
| **`script: \|`** ⭐ | Multi-line shell script (block scalar). |
| **`${{ }}`** ⭐ | Expression interpolation. |
| **`matrix`** ⭐ | Run a job N times, once per value. |
| **`strategy`** ⭐ | Wrapper for `matrix`/`fail-fast`/`max-parallel`. |
| **`permissions:`** ⭐ | Scopes for `GITHUB_TOKEN`. |
| **`contents: read`** ⭐ | Read repo code. |
| **`packages: write/read`** ⭐ | Push/pull to GHCR. |
| **`secrets.*`** ⭐ | Encrypted secret values. |
| **`GITHUB_TOKEN`** ⭐ | Auto-issued per-run token. |
| **`GITHUB_ENV`** ⭐ | Magic file → export env vars to later steps. |
| **`GITHUB_REPOSITORY`** ⭐ | Built-in var = `"owner/repo"`. |
| **`github.actor`** ⭐ | Username that triggered the run. |
| **`github.repository`** ⭐ | `"owner/repo"` expression equivalent. |
| **Artifact** | File saved from a run (not used here). |
| **DAG** | Directed Acyclic Graph of jobs. |
| **Least privilege** | Grant only the minimum permissions needed. |

### ☕ Java / Build
| Term | Meaning |
|---|---|
| **JDK** ⭐ | Java Development Kit. |
| **JVM** | Java Virtual Machine. |
| **Maven** ⭐ | Java build & dependency tool. |
| **`mvnw`** ⭐ | Maven Wrapper (self-downloading Maven). |
| **`-B`** ⭐ | Batch mode (non-interactive). |
| **`clean`** ⭐ | Delete `target/`. |
| **`verify`** ⭐ | Phase: unit + integration tests. |
| **`package`** ⭐ | Phase: produce `.jar`. |
| **`-pl`** ⭐ | `--projects`: build only these modules. |
| **`-am`** ⭐ | `--also-make`: build upstream deps too. |
| **`-DskipTests`** ⭐ | Compile but don't run tests. |
| **`-D`** ⭐ | Set a system property. |
| **JAR** ⭐ | Java ARchive. |
| **`target/`** ⭐ | Maven output folder. |
| **`~/.m2`** ⭐ | Maven local dependency cache. |
| **Temurin** ⭐ | Eclipse Adoptium OpenJDK build. |
| **Surefire / Failsafe** | Unit-test / integration-test Maven plugins. |
| **Module** ⭐ | Sub-project in a multi-module build. |

### 🐳 Docker / Registry
| Term | Meaning |
|---|---|
| **Docker** ⭐ | Containerization tool. |
| **Image** ⭐ | Read-only packaged template. |
| **Container** ⭐ | Running instance of an image. |
| **Dockerfile** ⭐ | Recipe to build an image. |
| **Build context** ⭐ | Folder sent to the builder (`./service`). |
| **BuildKit** ⭐ | Modern Docker build engine. |
| **Buildx** ⭐ | CLI plugin driving BuildKit (multi-platform). |
| **QEMU** ⭐ | Emulator enabling **cross-arch** builds. |
| **binfmt** | Kernel feature mapping foreign binaries → interpreter. |
| **`linux/arm64`** ⭐ | 64-bit ARM target platform (aarch64). |
| **`linux/amd64`** | 64-bit x86 target (the runner's native arch). |
| **Ampere A1** ⭐ | Oracle Cloud's **ARM** CPU offering (free tier). |
| **GHCR** ⭐ | GitHub Container Registry (`ghcr.io`). |
| **Registry** ⭐ | Image warehouse. |
| **`docker login`** ⭐ | Authenticate to a registry. |
| **`--password-stdin`** ⭐ | Read password from stdin (secure). |
| **Tag** ⭐ | `name:version` (`:latest`). |
| **`:latest`** ⭐ | Mutable "newest" tag. |
| **`push: true`** ⭐ | Push image during build. |
| **Dangling image** ⭐ | Untagged leftover image. |
| **Docker Compose** ⭐ | Multi-container orchestrator from one YAML. |
| **`--env-file`** ⭐ | File for `${VAR}` interpolation in compose. |
| **`-f` (compose)** ⭐ | Use a specific compose file. |
| **`pull`** ⭐ | Download images from registry. |
| **`up -d`** ⭐ | Create/start containers, **detached**. |
| **`--remove-orphans`** ⭐ | Delete containers not in the compose file. |
| **Detached** ⭐ | Background mode (`-d`). |
| **Recreate** | Stop+remove+start because config/image changed. |

### 🐧 Shell / Linux / Networking
| Term | Meaning |
|---|---|
| **SSH** ⭐ | Secure Shell — encrypted remote login. |
| **`appleboy/ssh-action`** ⭐ | Third-party action to run scripts over SSH. |
| **`key:`** ⭐ | Private SSH key. |
| **`host:`** ⭐ | Target IP/hostname. |
| **`username: ubuntu`** ⭐ | Default Oracle/Ubuntu cloud user. |
| **`set -e`** ⭐ | Exit immediately on any failure. |
| **`errexit`** ⭐ | The formal name of `set -e`. |
| **`cd` / `~`** ⭐ | Change dir / home dir. |
| **`git fetch`** ⭐ | Download remote refs, don't merge. |
| **`git reset --hard`** ⭐ | Force local tree to match remote. |
| **`origin`** ⭐ | Default remote name. |
| **`test -f`** ⭐ | Check a file exists. |
| **`\|\|`** ⭐ | Shell OR (run right side on failure). |
| **`{ ...; }`** ⭐ | Command group. |
| **`exit 1`** ⭐ | Non-zero exit → fail the job. |
| **`$( )`** ⭐ | Command substitution. |
| **`\|` (pipe)** ⭐ | Send stdout → stdin of next command. |
| **`>>`** ⭐ | Append redirect. |
| **`tr`** ⭐ | Translate characters. |
| **`[:upper:]`/`[:lower:]`** ⭐ | POSIX character classes. |
| **`${VAR,,}`** ⭐ | Bash lowercase expansion. |
| **`export`** ⭐ | Put var into environment for children. |
| **`-f` (prune)** ⭐ | Force / skip confirmation prompt. |
| **POSIX** | Portable Unix standard (works in `sh`, `bash`, `dash`). |
| **PEM** | Private key file format. |
| **stdin / stdout** | Standard input / output streams. |
| **Ubuntu** ⭐ | Linux distro; `ubuntu-latest` = GitHub's runner image. |
| **LTS** | Long Term Support. |

---

# 🎬 PART 4 — THE WHOLE FILE IN ONE BREATH

> 👶 **Baby version:** *"When the head chef says 'the recipe is final' (push to `main`), the robot first **taste-tests** the cake. If it's good, it goes to the **packing plant**, where **5 workers in parallel** each bake one flavor, wrap it in a **European-style metal box** (arm64), and **deliver it to a shared warehouse** (GHCR). Only when **all 5 boxes** arrive does the **truck driver** go to the **customer's house in Oracle-land** (via SSH), **throw out the old blueprints**, **check the secret ingredient list is there**, **fetch the fresh boxes**, **swap out the old appliances** (compose up), and **sweep the floor** (prune)."*

> 🧑‍💻 **Tech version:** *"`push` to `main` (or manual dispatch) triggers a 3-stage DAG. **Job 1 `test`**: ubuntu-latest + Temurin JDK 21 + Maven cache → `./mvnw -B clean verify`. **Job 2 `build-and-push`** (needs test): 5-service matrix; per service → checkout, JDK 21, lowercase `GITHUB_REPOSITORY` into `$GITHUB_ENV`, `./mvnw -pl <svc> -am package -DskipTests`, setup QEMU + Buildx, `docker login ghcr.io` with `GITHUB_TOKEN` (`packages: write`), then `docker/build-push-action@v5` with `context=./<svc>`, `platforms=linux/arm64`, `push=true`, tag `ghcr.io/<ns>/<svc>:latest`. **Job 3 `deploy`** (needs build-and-push, `packages: read`): `appleboy/ssh-action@v1` connects to the Oracle Ampere VM as `ubuntu`, forwarding `GHCR_USERNAME`, `GHCR_TOKEN`, `IMAGE_NAMESPACE` via `envs:`; the remote script runs `set -e`, `cd ~/spring-microservices-lab`, `git fetch`+`reset --hard origin/main`, asserts `.env.oracle` exists, lowercases the namespace with `tr`, `docker login` via `--password-stdin`, `docker compose --env-file .env.oracle -f docker-compose.oracle.yml pull`, then `up -d --remove-orphans`, then `docker image prune -f`."*

---

# 🚨 PART 5 — BONUS: 8 THINGS A REVIEWER WOULD FLAG

*(Not asked, but these are the exact questions you'd get in a code review or interview.)*

| # | Observation | Why it matters |
|---|---|---|
| 1 | **`:latest` only, no SHA tag** | You can't **roll back** to a specific version, and you can't tell **which commit** is running. `ci.yml` used `:${{ github.sha }}` — do the same here (tag **both**: `:sha` and `:latest`). |
| 2 | **`packages: read` comment is subtly misleading** | The **`docker login` runs on the VM**, but the token's **scope is decided by this job's `permissions:`**. So it's correct — but the comment hides *why*. |
| 3 | **No `concurrency` block** | Two pushes in quick succession → **two deploys racing on the same VM** → `docker compose` interleaving. Add `concurrency: {group: deploy-prod, cancel-in-progress: false}`. |
| 4 | **No `environment:` block** | Adding `environment: production` gives you **manual approval gates**, **deployment history**, and **environment-scoped secrets** in the GitHub UI. |
| 5 | **`set -e` without `set -u` / `pipefail`** | An unset `$GHCR_TOKEN` would silently expand to empty. `set -euo pipefail` is the hardened standard. |
| 6 | **QEMU is slow** | Native arm64 runners exist now (`runs-on: ubuntu-24.04-arm`), or use `docker buildx` with **cross-compilation** — QEMU can be 10× slower. |
| 7 | **`git reset --hard` on the VM** | Fine for a deploy target, but any **manually patched** hotfix on the box is silently destroyed. That's intentional — but worth documenting. |
| 8 | **Third-party action `appleboy/ssh-action`** | Pin to a **commit SHA** (`@<40-char-sha>`) instead of `@v1` for supply-chain safety — a compromised tag could exfiltrate your SSH key. |

**One-line upgrade:** `tags: ghcr.io/${{ env.IMAGE_NAMESPACE }}/${{ matrix.service }}:${{ github.sha }},ghcr.io/${{ env.IMAGE_NAMESPACE }}/${{ matrix.service }}:latest` ✅

You now understand every line, every acronym, and every analogy. 🎉