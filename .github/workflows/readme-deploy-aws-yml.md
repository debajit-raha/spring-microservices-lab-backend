# 🧸 The Baby-Simple Story of Your `deploy-aws.yml` File

## The Big Picture First (before we touch a single line)

> **Meet the two stars of this file — they're the whole point:**

### 🛂 Star #1 — OIDC (the "temporary passport" trick)
- **Old way (your Oracle file):** You carry a **permanent house key** (a static AWS access key) in your pocket, forever. If someone steals it → they can open your house any time, forever. 😱
- **New way (this file):** You have **no key at all**. Instead, you walk into a **trusted passport office** (GitHub), show your ID, they issue you a **temporary passport** with a stamp saying *"This person really is from repo X, branch main, right now."* You hand that to the **border guard** (AWS), who **calls the passport office** to verify, and the guard issues you a **short-lived visa** (1-hour AWS credentials). When you leave, the visa expires. **Nothing to steal at rest.** ✅
- That's **OIDC (OpenID Connect)** in one sentence. The guard is **AWS STS**. The passport is a **signed JWT**. The visa is a **temporary AWS credential**.

### 📮 Star #2 — SSM (the "mail slot" vs. "drill a hole")
- **Old way (your Oracle file):** You **drill a hole through the wall** of the house (open port 22 to the internet) and slide a **key** (SSH key) through it to a messenger who walks in. If the key leaks or the hole is found → break-in.
- **New way (this file):** The house has a **full-time butler inside** (the **SSM agent**), always listening on a **mail slot** (an **outbound** HTTPS connection to AWS). You drop a **letter** into the mail slot (an SSM **command**). The butler picks it up and executes the instructions. **No hole in the wall, no key, no inbound traffic.** ✅
- That's **AWS Systems Manager (SSM) Run Command** — and it's why this design is **strictly more secure** than the SSH one.

### 🏗️ The story in 3 beats:
> *"When the head chef says 'final recipe' (push to `main`),* **Stage 1** *taste-tests the cake. Then* **Stage 2** *gets a temporary passport (OIDC), enters AWS, and **drops a letter through the mail slot** telling the butler: 'pull the latest code, install Java 21, rebuild the containers.' The robot then **waits and watches the butler's status board** until the job says* `Success` *— or it fails loudly so the chef knows."*

---

# 📜 PART 1 — LINE-BY-LINE BREAKDOWN

## Line 1
```yaml
name: Deploy Backend to AWS EC2
```
- 🏠 **Analogy:** The **label on the runbook**: *"The AWS Delivery Runbook."*
- 🔧 **Technical:** `name` = display name in the Actions tab.
- 🔑 **AWS** = **Amazon Web Services** (the cloud provider). **EC2** = **Elastic Compute Cloud** — AWS's **virtual machine** service (their equivalent of "a server you rent").

---

## Lines 3–6
```yaml
on:
  push:
    branches: [ main ]
  workflow_dispatch:
```
- 🏠 **Analogy:** The **doorbells**:
    - `push` to `main` → *"The head chef just published the final recipe — ship it!"*
    - `workflow_dispatch` → *"Or the boss presses the big red button anytime."*
- 🔧 **Technical:** Same as your Oracle file — **no `pull_request` trigger** because you never deploy from an unmerged PR. `main` is the only source of truth.
- 🔑 **`on:`** = trigger block. **`workflow_dispatch`** = manual-run button.

---

## Lines 8–10
```yaml
permissions:
  id-token: write      # required for OIDC
  contents: read
```
- 🏠 **Analogy:**
    - `id-token: write` = *"Give me the ability to **ask the passport office for a temporary ID**."* (This is the flag that **unlocks OIDC**.)
    - `contents: read` = *"And let me **read the repo** — no writing."*
- 🔧 **Technical:**
    - **`id-token: write`** is **mandatory for OIDC** — it authorizes the runner to request a **short-lived JWT** from GitHub's OIDC provider (`token.actions.githubusercontent.com`). **Without this line, `configure-aws-credentials` will fail** with *"Not authorized to perform sts:AssumeRoleWithWebIdentity."*
    - `contents: read` — least-privilege read access to repo files.
- 🔑 **OIDC** = **OpenID Connect** — an identity layer on top of OAuth 2.0. **JWT** = **JSON Web Token** — a signed, self-describing token. **STS** = **AWS Security Token Service** — issues temporary credentials.
- ⭐ **Why this is important:** This is the **entire security upgrade** over the Oracle file. **No long-lived AWS keys anywhere.**

---

## Lines 12–13
```yaml
env:
  AWS_REGION: ${{ vars.AWS_REGION || 'us-east-1' }}
```
- 🏠 **Analogy:** *"Here's a **sticky note** pinned to the **front door** of the whole warehouse: 'OUR REGION IS **us-east-1**' — unless the boss wrote a different region on the config board (`vars.AWS_REGION`), in which case use that."*
- 🔧 **Technical:**
    - **`env:` at the workflow level** = env vars available to **all jobs and all steps** in the file.
    - **`${{ vars.AWS_REGION }}`** = a **repository / organization / environment variable** — **NOT a secret**. Readable in the UI, **shown in logs**, used for non-sensitive config.
    - **`|| 'us-east-1'`** = **fallback operator** in GitHub expressions — if `vars.AWS_REGION` is empty, use `'us-east-1'`.
- 🔑 **`vars.*`** = non-secret config variables (vs. **`secrets.*`** = encrypted, masked). **Region** = the geographic AWS datacenter group (e.g., `us-east-1` = N. Virginia).
- 🎯 **Pattern:** **`vars` = public config, `secrets` = private credentials.** A common mistake is putting a **non-secret** value in `secrets` (hides it unnecessarily) or a **secret** in `vars` (leaks it!). This file gets it right.

---

## Line 14
```yaml
jobs:
```
- 🏠 **Analogy:** "Here are the two stations in the pipeline."
- 🔧 **Technical:** Map of jobs. Two here: `test` (runs first) and `deploy` (`needs: test`).

---

# 🧪 STATION 1 — The Test Kitchen

## Lines 15–21
```yaml
  # Never deploy code that does not build or pass tests.
  test:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: '21'
          cache: maven
```
- 🏠 **Analogy:** *"Before the delivery truck even starts, **taste-test every slice**. Grab the recipe, install **Oven Model 21** from the Temurin brand, stock the pantry (Maven cache)."*
- 🔧 **Technical:** Same as before — standard checkout + JDK 21 + Maven cache on a fresh Ubuntu runner.
- 🔑 **JDK** = Java Development Kit. **Temurin** = Eclipse Adoptium's OpenJDK build. **Maven cache** = `~/.m2` reuse.

## Lines 22–23
```yaml
      - name: Build & Test
        run: ./mvnw -B clean verify
```
- 🏠 **Analogy:** *"Bake from scratch and taste-test — unit + integration."*
- 🔧 **Technical:** `./mvnw` = Maven Wrapper. `-B` = batch mode. `clean` = wipe `target/`. `verify` = full test suite (unit + integration). **Fails the pipeline if anything fails.**
- 🔑 **CI gate** = this job is the **gatekeeper** — nothing reaches AWS unless this passes.

---

# 🚚 STATION 2 — The Delivery Run (via OIDC + SSM)

## Lines 25–28
```yaml
  deploy:
    needs: test
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
```
- 🏠 **Analogy:** *"The delivery truck only leaves the depot **after the tasting booth says PASS** (`needs: test`). Also, grab a **copy of the recipe** first."*
- 🔧 **Technical:**
    - `needs: test` — **dependency edge**. If tests fail, the deploy is **skipped** (not even started).
    - `runs-on: ubuntu-latest` — the truck's **dispatcher** runs on an Ubuntu VM.
    - **`actions/checkout@v4`** — ⚠️ **Quick reviewer note:** this checkout is **dead weight** in this job. The `deploy` job never reads local files — the remote script on the EC2 instance does its own `git fetch`. **You can safely delete this step.** (Kept here — common copy-paste from other workflows.) 🎯
- 🔑 **`needs:`** = job dependency. **Dead weight** = steps that don't affect outcome (slows runs, wastes minutes).

---

## Lines 30–34 (the comment)
```yaml
      # The role ARN must come from configuration, never be hardcoded.
      # Set repository variable AWS_DEPLOY_ROLE_ARN, e.g.
      #   arn:aws:iam::123456789012:role/GitHubActionsDeployRole
```
- 🏠 **Analogy:** *"The **address of the passport office** where you go to be verified must be written on the **config board**, not engraved on the recipe card. If it changes, you just update the board."*
- 🔧 **Technical:**
    - **`ARN`** = **Amazon Resource Name** — AWS's universal unique identifier for **any** resource (role, bucket, function, DB, etc.). Format: `arn:aws:<service>:<region>:<account-id>:<resource-path>`.
    - Example: `arn:aws:iam::123456789012:role/GitHubActionsDeployRole` means "the role named `GitHubActionsDeployRole` in AWS account `123456789012`."
    - **Never hardcode** — because (a) the ARN changes across environments, (b) hardcoding means PRs and forks can see it, (c) hardcoding is a smell that leads to **someone later hardcoding a secret**.
    - **`AWS_DEPLOY_ROLE_ARN`** = the **repository variable** you set in *Settings → Secrets and variables → Actions → Variables*.
- 🔑 **ARN** = Amazon Resource Name. **IAM** = **Identity and Access Management** — AWS's permissions system. **Role** = a temporary identity you **assume** (unlike a user, it has no permanent keys).
- 🎯 **Best-practice pattern:** Config (region, ARN) → `vars` → set in UI. The workflow **never** needs to be edited when moving regions/accounts. ✅

---

## Lines 35–40 ⭐ (the passport trick)
```yaml
      - name: Configure AWS credentials (OIDC)
        uses: aws-actions/configure-aws-credentials@v4
        with:
          role-to-assume: ${{ vars.AWS_DEPLOY_ROLE_ARN }}
          aws-region: ${{ env.AWS_REGION }}
```
- 🏠 **Analogy:** *"Go to the passport office. Show your stamp (**the JWT**). They say **'Yes, you really are from `main` in repo `MyUser/spring-microservices-lab`'**. The border guard calls the passport office, agrees, and hands you **a visa valid for ~1 hour** (temporary AWS credentials). You put the visa in your pocket as `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`, `AWS_SESSION_TOKEN` **env vars**."*
- 🔧 **Technical — what actually happens (7-step handshake):**
    1. GitHub Actions mints a **JWT** signed by GitHub's OIDC provider. Its claims include:
        - `sub`: `repo:MyUser/spring-microservices-lab:ref:refs/heads/main` (or `:environment:production` if using environments)
        - `aud`: `sts.amazonaws.com`
    2. The action calls **`sts:AssumeRoleWithWebIdentity`** with that JWT.
    3. AWS STS checks: **does this role's trust policy allow this issuer + subject + audience?**
    4. The IAM role's trust policy (set up **once, out-of-band**) looks like:
       ```json
       { "Effect": "Allow",
         "Principal": { "Federated": "arn:aws:iam::123456789012:oidc-provider/token.actions.githubusercontent.com" },
         "Action": "sts:AssumeRoleWithWebIdentity",
         "Condition": { "StringEquals": { "token.actions.githubusercontent.com:aud": "sts.amazonaws.com" },
                        "StringLike": { "token.actions.githubusercontent.com:sub": "repo:MyUser/spring-microservices-lab:ref:refs/heads/main" } } }
       ```
    5. STS returns **temporary credentials** (~1 hour TTL).
    6. The action **exports them as env vars**: `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`, `AWS_SESSION_TOKEN`, `AWS_REGION` — plus registers them with the **AWS CLI credential chain**.
    7. Every `aws ...` command in subsequent steps **automatically** picks them up.
- 🔑 **OIDC provider** = the `token.actions.githubusercontent.com` endpoint GitHub exposes. **Trust policy** = the role's rule for "who may assume me." **`sub` claim** = subject (the "who"). **`aud` claim** = audience ("who is allowed to consume this"). **`AssumeRoleWithWebIdentity`** = the STS API for OIDC (there's also `AssumeRole` for direct IAM users).
- ⭐ **Why `:ref:refs/heads/main` matters in the trust policy:** This is **the security lock**. It means **only a push to `main` in *your* repo** can assume the role. A fork, a PR branch, or anyone else's repo → **denied by STS**. If you used `repo:MyUser/*` (wildcard), any branch in any repo you own could deploy. Don't do that.

---

## Line 42–44
```yaml
      - name: Deploy via SSM Run Command
        run: |
          set -euo pipefail
```
- 🏠 **Analogy:** *"Now write the letter to the butler. `set -euo pipefail` = **triple safety rules** — **stop on any failure** (`-e`), **stop if you mention an undefined name** (`-u`), **stop if any part of a pipe fails** (`pipefail`)."*
- 🔧 **Technical:** The **hardened** version of `set -e`:
    - `-e` = **errexit** — exit on any non-zero exit code.
    - `-u` = **nounset** — error on reference to **unset** variable. Catches typos (`$JAVA_HOME` vs `$JAV_HOME` → error, not silent empty).
    - **`-o pipefail`** = a pipe (`cmd1 | cmd2`) fails if **any** stage fails, not just the last. `set -e` **alone** would ignore `cmd1` failing as long as `cmd2` succeeded. **`pipefail` fixes this.**
- 🔑 **`set -euo pipefail`** = the **de-facto standard header for any non-trivial shell script**. If you learn one thing from this file, learn this.

---

## Lines 45–49 ⭐⭐ (the quoted heredoc — the #1 gotcha in this file)
```yaml
          # Quoted heredoc: nothing is expanded locally, the JSON is sent verbatim
          # to the EC2 instance where the remote shell expands $(...) itself.
          SSM_PARAMS=$(cat <<'JSON'
          {"commands":["set -e","cd /opt/spring-microservices-lab","git config --global --add safe.directory /opt/spring-microservices-lab","git fetch origin main","git reset --hard origin/main","test -f .env.aws || { echo \"ERROR: /opt/spring-microservices-lab/.env.aws is missing. Create it first.\"; exit 1; }","sudo dnf install -y java-21-amazon-corretto-devel unzip","export JAVA_HOME=/usr/lib/jvm/java-21-amazon-corretto","./mvnw -B clean package -DskipTests","docker compose --env-file .env.aws -f docker-compose.aws.yml up -d --build","docker image prune -f"]}
          JSON
          )
```
- 🏠 **Analogy:**
    - `SSM_PARAMS=$(...)` = *"Put the **finished letter** (the JSON) into an envelope named `SSM_PARAMS`."*
    - `cat <<'JSON' ... JSON` = *"Here's the **letter content**, from the marker `JSON` down to the marker `JSON`."*
    - **The apostrophes around `'JSON'`** = *"**Print the letter EXACTLY as written.** Don't let the office secretary (the outer shell) **fill in blanks** (`$NAME`), **rearrange words** (`$(...)`), or **eat the backslashes** (`\"`). Just **copy it verbatim**."*
- 🔧 **Technical — the shell heredoc (here-document):**
    - `<<DELIMITER` = start a heredoc; everything until a line that **is exactly `DELIMITER`** becomes the input.
    - **Quoted delimiter (`<<'JSON'`)** = **NO expansion**. No `$VAR`, no `$(...)`, no backtick, no backslash processing.
    - **Unquoted delimiter (`<<JSON`)** = **all expansions active** — `\"` would become `"` (breaking the JSON), `$JAVA_HOME` would expand *on the runner*, etc.
- 🎯 **Why the quoted version is mandatory here:**
    1. The JSON contains `\"ERROR: ... is missing\"` — if the heredoc were unquoted, the backslash would be **consumed** and the JSON would become **invalid** (unescaped quotes inside a string).
    2. The remote script uses `$(...)` (in principle) and `$JAVA_HOME`, `$SSM_PARAMS` — those must **survive intact** and expand **on the EC2 instance**, not on the runner.
    3. **Injection safety** — nothing in your local environment (secrets!) can leak into the JSON.
- 🔑 **Heredoc** = inline multi-line string. **Quoted delimiter** = "literal mode." **JSON** = JavaScript Object Notation — the wire format SSM expects.
- ⚠️ **Watch out:** The `\"` characters **must survive** as `\"` in the final JSON string. With `<<'JSON'`, they do. With `<<JSON`, they don't. This is **the single most fragile line** in the file.

---

### 🎬 The remote commands inside the JSON (they run on the EC2 instance)

Let me break each command string in the array (this is what the **butler executes**):

```json
"set -e"
```
- Same as before — **stop on first failure** on the **remote** side. Independent of the runner's `set -euo pipefail`. The two shells are **different processes on different machines** — both need safety.

```json
"cd /opt/spring-microservices-lab"
```
- 🏠 *"Walk into the **kitchen** at the customer's house."*
- 🔧 `cd` = change directory. `/opt` = standard Linux location for **add-on/third-party software**. This folder must **already exist** on the instance (cloned during a one-time setup).

```json
"git config --global --add safe.directory /opt/spring-microservices-lab"
```
- 🏠 *"The **butler runs as a different user** than the one who owns the kitchen — Git, being paranoid after a famous break-in (CVE-2022-24765), refuses to work in a folder it thinks belongs to someone else. This line **whitelists that folder**."*
- 🔧 **Technical:** SSM runs commands as **root** (or `ssm-user`), but the git repo is often owned by `ec2-user`. Git 2.35.2+ **refuses** to operate on a repo owned by another user (to prevent privilege-escalation attacks). `safe.directory` is Git's **explicit allowlist**.
- 🔑 **CVE-2022-24765** = the CVE that triggered this. **`--global`** = apply to the current user's config. **`--add`** = append (don't replace the list).
- ⚠️ Without this line you'd get `fatal: detected dubious ownership in repository at '/opt/...'`. Very common gotcha on SSM-managed boxes.

```json
"git fetch origin main"
"git reset --hard origin/main"
```
- 🏠 Same as the Oracle file: *"Ask the warehouse for the latest blueprint, then **throw away local doodles** and copy it exactly."*
- 🔧 `fetch` = download refs only. `reset --hard` = force the working tree to match remote. **Reproducibility** > preserving local edits on a deploy target.

```json
"test -f .env.aws || { echo \"ERROR: /opt/spring-microservices-lab/.env.aws is missing. Create it first.\"; exit 1; }"
```
- 🏠 *"**Check the secret ingredient list is on the counter.** If not, **scream the exact file path and leave immediately**."*
- 🔧 `test -f` = exit 0 if file exists and is regular. `||` = run right side if left **failed**. `{ ...; }` = command group. `exit 1` = non-zero exit → propagates all the way back through SSM → **GitHub job fails**.
- 🎯 **Why `.env.aws` is not in git:** it holds **DB passwords, API keys, etc.** — you **gitignore** it. `git reset --hard` doesn't create it. If it's missing, Compose would start with **empty credentials** and crash *confusingly* — so **fail loud and early**.
- 🔑 `.env` files = key=value files for env vars. **gitignore** = files Git never tracks.

```json
"sudo dnf install -y java-21-amazon-corretto-devel unzip"
```
- 🏠 *"**Install the oven** (Java 21) and a **box cutter** (`unzip`) — but only if not already there. `sudo` = ask the butler's boss (root). `-y` = **don't ask me for confirmation**."*
- 🔧 **Technical:**
    - **`dnf`** = **Dandified YUM** — the **package manager** on **Amazon Linux 2023** / Fedora / RHEL 8+ (the replacement for `yum`). *Not* `apt` (Ubuntu).
    - **`sudo`** = run as **root** (needed to install system packages).
    - **`-y`** = auto-confirm (essential in a non-interactive script — otherwise it **hangs** waiting for Y/n).
    - **`java-21-amazon-corretto-devel`** = **Amazon Corretto 21 JDK** (the **`-devel`** suffix = **includes the JDK**, not just the JRE → you get `javac` and other dev tools).
    - **`unzip`** = the `unzip` CLI tool (sometimes needed by build tooling).
- 🔑 **`dnf` / `yum`** = RPM package managers (think "app store for Linux"). **RPM** = the `.rpm` package format. **Amazon Linux** = AWS's own RHEL-family OS. **Corretto** = Amazon's free, production-grade OpenJDK build (the AWS equivalent of **Temurin**).
- ⚠️ **Trade-off:** Reinstalling Java **on every deploy** is slow (~30–60s) but **idempotent** (safe to repeat). A faster approach uses a **pre-baked AMI** with Java already installed.

```json
"export JAVA_HOME=/usr/lib/jvm/java-21-amazon-corretto"
```
- 🏠 *"Tell everyone **where the oven lives** (`JAVA_HOME`)."*
- 🔧 `export` = env var for **this shell and its children**. `JAVA_HOME` is a **convention** many tools (Maven, Gradle, some build plugins) read to find the JDK. **`./mvnw`** in particular uses `JAVA_HOME` to find the JDK.
- 🔑 **`JAVA_HOME`** = conventional env var pointing to the JDK installation dir. **`/usr/lib/jvm/...`** = the standard Linux location for JVM installs.
- ⚠️ **Only for this shell session** — if SSM ran another command separately, you'd need to set it again. That's why it's in **the same command array**.

```json
"./mvnw -B clean package -DskipTests"
```
- 🏠 *"Build the cake here **on the kitchen counter** — **clean** the counters first, **bake and wrap** the cake (`package` → `.jar`), **skip tasting** (`-DskipTests`) because the tasting booth already did that in Stage 1."*
- 🔧 **CRITICAL DIFFERENCE from the Oracle file:** Here, the **build happens on the EC2 instance itself** (`package`), rather than being built in CI and shipped as a container image. The `Dockerfile` then uses this **local jar** inside the EC2's filesystem.
    - ✅ **Pro:** Simpler pipeline — no registry, no image build in CI, no arm64 emulation.
    - ❌ **Con:** Uses **EC2 CPU/RAM** during build (can strain small instances), and **"what was tested ≠ what was deployed"** — CI tested an artifact, EC2 builds its *own* jar. ⚠️ In principle the same commit → same result, but **reproducibility is weaker** than artifact promotion.
- 🔑 `-DskipTests` = compile but don't run tests. **`package`** = build the `.jar` into `target/`.

```json
"docker compose --env-file .env.aws -f docker-compose.aws.yml up -d --build"
```
- 🏠 *"**Rebuild each container from the freshly baked cake** (`--build` = build image **on this machine now**, not `pull` from a warehouse), using the **secret ingredient list** (`.env.aws`) and the **AWS production recipe** (`docker-compose.aws.yml`). Start them in the **background** (`-d`)."*
- 🔧 **Technical — key differences from the Oracle file:**
    - **`--build`** here (vs **`pull`** in Oracle) → **Docker builds images locally** from the `Dockerfile` and the **just-built jars**. That's why the previous line had to run `mvnw package` — the Dockerfile needs the jar on disk.
    - **`--env-file .env.aws`** = variables for `${VAR}` interpolation in the compose file (registry, DB passwords, ports).
    - **`-f docker-compose.aws.yml`** = the AWS-specific compose file.
    - **`up -d`** = create/recreate changed services, start them **detached** (background).
    - ⚠️ **No `--remove-orphans`** here (unlike Oracle) — smaller free-tier VM means orphans are less likely, but it's a **small risk** (old, removed services keep running and eat memory).
- 🔑 **`--build`** = force a rebuild on `up`. **Detached** = run in background. **Compose interpolation** = `${VAR}` substitution.

```json
"docker image prune -f"
```
- 🏠 *"Sweep up the **dangling old boxes** (`<none>` images left by rebuilds) and throw them out. `-f` = no confirmation prompt (essential in a non-interactive shell)."*
- 🔧 `-f` = force, no prompt. Without it, the command **hangs** waiting for Y/n in the SSH/SSM session (there's no TTY → it can never answer → **timeout**).
- 🔑 **Dangling image** = untagged leftover image layer.

---

## Lines 51–57 (send the command to the butler)
```yaml
          COMMAND_ID=$(aws ssm send-command \
            --document-name "AWS-RunShellScript" \
            --targets "Key=tag:Role,Values=microservices-backend" \
            --comment "Deploy from GitHub Actions" \
            --parameters "$SSM_PARAMS" \
            --query 'Command.CommandId' --output text)
```
- 🏠 **Analogy:**
    - `aws ssm send-command` = *"**Drop the letter into the mail slot.**"*
    - `--document-name "AWS-RunShellScript"` = *"Use the **standard 'execute this shell script' form template** that every butler knows."*
    - `--targets "Key=tag:Role,Values=microservices-backend"` = *"Deliver it to **any house with a green sign that says `Role=microservices-backend`**."* → **No IP, no hostname, no key.**
    - `--comment` = *"A note on the envelope for humans."*
    - `--parameters "$SSM_PARAMS"` = *"Here's the letter content."*
    - `--query 'Command.CommandId' --output text` = *"From the post office's **receipt** (a JSON reply), **only show me the tracking number** and format it as **plain text**."*
- 🔧 **Technical — each flag:**
    - **`aws`** = the **AWS CLI** (installed by default on GitHub runners).
    - **`send-command`** = the SSM API call that dispatches a document execution.
    - **`--document-name`** = the **SSM document** to run. `AWS-RunShellScript` is **AWS's built-in** document = "run these shell commands on the target." (Other docs: `AWS-RunPowerShellScript`, `AWS-ApplyPatchBaseline`, etc.)
    - **`--targets`** = targeting expression (like a SQL WHERE). `Key=tag:Role,Values=microservices-backend` = "**instances tagged with `Role=microservices-backend`**." → **No IP stored, no SSH key needed** — pure tag-driven discovery. 🎯
    - **`--parameters "$SSM_PARAMS"`** = the JSON: `{"commands": [...]}`. **⚠️ The literal JSON must contain a key called `commands`** (the `AWS-RunShellScript` schema).
    - **`--query`** = **JMESPath** — a JSON-path-like query language. `'Command.CommandId'` = *"drill into the reply object's `Command` object, then its `CommandId` field."*
    - **`--output text`** = format as **plain text** (vs. `json` or `table`). Essential here — otherwise you'd get quoted JSON and break the shell parsing.
    - **`$( )`** = **command substitution** — run the `aws` command, capture its stdout, put it into `COMMAND_ID`.
    - **`\` at end of line** = **line continuation** — the command spans multiple physical lines but is one logical command.
- 🔑 **JMESPath** = "JSON MesPath" — AWS's query language for CLI output. **`--query`** = filter. **`--output`** = format (`json` / `text` / `table`).
- ⭐ **Why tag-based, not IP-based:** You don't need to know the EC2's address. **Scale out** = add another instance with the same tag; it gets the command too. **Rotate the IP** = no workflow change. **Same tag across environments** = careful with `Values` (they're per-account/region).
- 🎯 **`CommandId`** = the **tracking number** of this dispatch. Used in every subsequent `list-command-invocations` / `get-command-invocation` call.

---

## Line 59
```yaml
          echo "SSM command id: ${COMMAND_ID}"
```
- 🏠 *"Print the **tracking number** on the runner's log so you can look it up in AWS's tracking site later."*
- 🔧 `echo` = print. **`${COMMAND_ID}`** = expand (note: **braces** — good habit, allows `${VAR}suffix`).
- 🎯 **Why log it:** Debugging. If deploy fails, you search for `CommandId` in **AWS Console → Systems Manager → Run Command** and see the full history with timestamps, exit codes, and per-instance output.

---

## Lines 61–71 (the first polling loop — find out *which instance* got it)
```yaml
          INSTANCE_ID=""
          for _ in $(seq 1 30); do
            INSTANCE_ID=$(aws ssm list-command-invocations \
              --command-id "${COMMAND_ID}" \
              --query 'CommandInvocations[0].InstanceId' --output text 2>/dev/null || true)
            if [ -n "${INSTANCE_ID}" ] && [ "${INSTANCE_ID}" != "None" ]; then break; fi
            sleep 5
          done
```
- 🏠 **Analogy:** *"After dropping the letter in the mail slot, we **don't know which butler's house** it landed in yet (the tag might match multiple, or zero). So **check the tracking board every 5 seconds, up to 30 times (150s)**. Once you see **one specific house** (instance ID), **stop looping**."*
- 🔧 **Technical — why the loop:**
    - `send-command` is **asynchronous** — it returns **immediately** with a `CommandId` but the actual **invocation(s)** (one per matched instance) may take a few seconds to appear in the API.
    - `list-command-invocations` returns an **array** — one entry per targeted instance. `[0]` = "the first one." (For a single-instance tag, that's **the** one.)
    - **`seq 1 30`** = the `seq` command → prints `1 2 3 ... 30`, **one per iteration**. The `_` = **throwaway variable** (we don't care about the number, just "iterate 30 times").
    - **`$(seq 1 30)`** = **command substitution** — the loop iterates over the output, one token per iteration.
    - **`2>/dev/null`** = **discard stderr**. The first few `list-command-invocations` calls may fail with "no invocations yet" — we don't care, we're waiting.
    - **`|| true`** = *"Even if `aws` failed, **pretend it succeeded** so `set -e` doesn't kill us."* 🎯 **Without this line, `set -e` would abort on the first 'no invocations' error.** Classic shell trick.
    - **`if [ -n "${INSTANCE_ID}" ] && [ "${INSTANCE_ID}" != "None" ]; then break; fi`** = *"If the value is **non-empty** AND **not the literal string `None`**, stop looping."*
        - `-n` = "non-empty string."
        - **`"None"`** = what the **AWS CLI prints** when JMESPath matches nothing (with `--output text`).
    - **`sleep 5`** = wait 5 seconds between polls. **Total budget: 150s.** If not found in 150s → **fail.**
- 🔑 **Polling** = repeatedly asking "is it done yet?" (vs. **event-driven** = get notified when it changes). **`seq`** = generate a sequence of numbers. **`/dev/null`** = the "black hole" device (discard). **`2>`** = redirect **stderr** (file descriptor 2). **`-n`** = "non-zero length" test.
- 🎯 **Why 30 × 5s and not infinite:** In CI, **a hang is worse than a failure**. Bounded polling gives a deterministic **max wait**, then a clean error.

---

## Lines 72–75
```yaml
          if [ -z "${INSTANCE_ID}" ] || [ "${INSTANCE_ID}" = "None" ]; then
            echo "ERROR: SSM did not target any instance tagged Role=microservices-backend"
            exit 1
          fi
          echo "Target instance: ${INSTANCE_ID}"
```
- 🏠 *"**If after the full wait the tracking board is still blank** → **shout with the exact reason** and **bail out**. Otherwise, print **which house** we delivered to."*
- 🔧 `-z` = "**zero length**" test (empty). `||` = OR. `exit 1` = **fail the workflow**.
- 🎯 **Common causes of zero matches:**
    1. **No EC2 instance has `Role=microservices-backend`** in this region (typo in tag, wrong region).
    2. The **instance isn't registered** with SSM (missing **SSM agent** or **instance profile / IAM role**).
    3. The **IAM role assuming the deploy** lacks `ssm:SendCommand` on this resource.
    4. The instance is **stopped**.
- ⭐ **The error message is deliberately verbose** — future-you will thank you. `ERROR: SSM did not target any instance tagged Role=microservices-backend` tells you **exactly** what to check.

---

## Lines 77–88 (the second polling loop — wait for the butler to finish)
```yaml
          STATUS="Pending"
          for _ in $(seq 1 80); do
            STATUS=$(aws ssm get-command-invocation \
              --command-id "${COMMAND_ID}" --instance-id "${INSTANCE_ID}" \
              --query Status --output text 2>/dev/null || echo "Pending")
            echo "status=${STATUS}"
            case "${STATUS}" in
              Success|Failed|Cancelled|TimedOut) break ;;
            esac
            sleep 15
          done
```
- 🏠 **Analogy:** *"Now **watch the butler's status board** every 15 seconds, up to **80 times = 20 minutes**. Print his status each time so we can see progress. **Stop when he reaches a final state** (`Success`, `Failed`, `Cancelled`, `TimedOut`). If we hit 20 minutes, give up."*
- 🔧 **Technical:**
    - **`STATUS="Pending"`** = initialize to the first state (so the loop works even if the first poll fails).
    - **`get-command-invocation`** = the API that returns the **per-instance status** (vs `list-command-invocations` = the array summary).
        - **`--command-id`** + **`--instance-id`** = the composite key.
        - **`--query Status`** = extract the `Status` field.
    - **`2>/dev/null || echo "Pending"`** = *"If the API errors (e.g., transient), pretend status is `Pending` and keep going."* 🎯 Again — prevents `set -e` from killing us on a transient hiccup.
    - **`case ... esac`** = shell's **switch statement**. `"${STATUS}" in Success|Failed|Cancelled|TimedOut) break ;;` = *"If status is any of these four, stop looping."*
        - **Final states** (per AWS SSM): `Success`, `Failed`, `Cancelled`, `TimedOut`.
        - **Non-final states**: `Pending`, `InProgress`, `Delayed`, `Cancelling`.
    - **`sleep 15`** = slower polling — the command will take **minutes** (build + docker), so 5s is wasteful. **80 × 15s = 1200s = 20 minutes max** for the build. Generous for a JAR build + Docker build + compose up on a small instance.
- 🔑 **Command invocation statuses:** Pending → InProgress → Success / Failed / Cancelled / TimedOut (or Delayed in edge cases). **Polling budget** = 20 minutes here.
- 🎯 **Echo each status** = useful for **debugging hangs** — you see exactly where it stopped.

---

## Lines 90–96 (pull back the logs)
```yaml
          echo "----- remote stdout -----"
          aws ssm get-command-invocation --command-id "${COMMAND_ID}" \
            --instance-id "${INSTANCE_ID}" --query StandardOutputContent --output text || true
          echo "----- remote stderr -----"
          aws ssm get-command-invocation --command-id "${COMMAND_ID}" \
            --instance-id "${INSTANCE_ID}" --query StandardErrorContent --output text || true
```
- 🏠 **Analogy:** *"**Print the butler's diary** — what he actually **wrote** (`stdout`) and what he **complained about** (`stderr`) — into the GitHub Actions log. Even if pulling the diary fails, don't crash."*
- 🔧 **Technical:**
    - **`StandardOutputContent`** / **`StandardErrorContent`** = SSM returns the **full captured stdout/stderr** of the remote script as **string fields**.
    - **`--query StandardOutputContent --output text`** = *"just the field, as plain text."*
    - **`|| true`** = *"If this API call fails (e.g., logs not available), don't kill the workflow."*
- 🎯 **Why this is critical:**
    1. **GitHub Actions logs = your only view.** Without this step, a failed deploy would just show `status=Failed` with **zero detail**. With this, you see `error: could not find the .env.aws file` or `mvnw: command not found` **right in the CI log**.
    2. **Debugging without AWS Console access** — reviewers and on-call engineers don't need AWS login.
    3. **Archival** — logs are saved with the run's artifacts (if you also upload them).
- ⭐ **Bonus — file size limits:** SSM has **~24KB limit** on captured output. For longer output, the **next step** (a real one you'd add) is to upload to S3 or a log file — this file doesn't bother, but for production, pipe big logs to S3.

---

## Lines 98–101 (the verdict)
```yaml
          if [ "${STATUS}" != "Success" ]; then
            echo "ERROR: remote deployment finished with status ${STATUS}"
            exit 1
          fi
```
- 🏠 *"**Final verdict**: if the butler's status is **not `Success`**, **shout the exact status** and **mark the delivery as failed**. Otherwise, exit quietly — the job is green."*
- 🔧 `if [ "${STATUS}" != "Success" ]` = *"not equal to `Success`"* test. `exit 1` = fail the step → **the whole `deploy` job fails** → **the whole workflow fails** → the red ❌ shows on GitHub.
- 🎯 **Why the workflow MUST fail here:**
    - `set -e` only protects the **runner-side** shell. Once the remote script starts, the runner's `aws ssm ...` calls **succeed** (the API worked!) — but the **remote command** may have failed. **This final check is the ONLY thing that propagates the remote failure back to GitHub.** ⭐
- 🔑 **Exit code 1** = "generic failure." **Red X on GitHub** = the signal for humans (and monitoring/alerting).

---

# 🗺️ PART 2 — THE FULL PIPELINE AS A PICTURE

```
   TRIGGER: push to main  OR  manual button
                     │
                     ▼
   ┌─────────────────────────────────────────────────┐
   │  JOB 1: test  (ubuntu-latest, JDK 21)            │
   │  checkout → setup-java → ./mvnw clean verify    │
   └──────────────────────┬──────────────────────────┘
              needs ✅ (fail ⇒ STOP, no deploy)
                          ▼
   ┌─────────────────────────────────────────────────┐
   │  JOB 2: deploy  (ubuntu-latest)                 │
   │                                                 │
   │  1. checkout (⚠️ unnecessary)                    │
   │  2. configure-aws-credentials via OIDC:          │
   │     GitHub JWT → AWS STS → temp creds (~1h)     │
   │  3. aws ssm send-command  ◀── letter via slot   │
   │      ├─ AWS-RunShellScript document             │
   │      ├─ targets: tag:Role=microservices-backend │
   │      ├─ quoted heredoc = literal JSON           │
   │      └─ returns COMMAND_ID (tracking number)    │
   │  4. poll list-command-invocations (30×5s)       │
   │     → INSTANCE_ID                               │
   │  5. poll get-command-invocation (80×15s)        │
   │     → STATUS (Success/Failed/Cancelled/TimedOut)│
   │  6. print stdout + stderr (always, with `|| true`)│
   │  7. if STATUS != Success: exit 1                │
   └──────────────────────┬──────────────────────────┘
                          │  (via SSM, NO SSH, NO open ports)
                          ▼
   ┌─────────────────────────────────────────────────┐
   │  EC2 INSTANCE  (tagged Role=microservices-backend)
   │  SSM agent receives command → runs shell as root│
   │  • set -e                                       │
   │  • cd /opt/spring-microservices-lab             │
   │  • git safe.directory (needed when root runs)   │
   │  • git fetch + git reset --hard origin/main     │
   │  • check .env.aws exists (else fail loud)       │
   │  • dnf install java-21-amazon-corretto + unzip  │
   │  • export JAVA_HOME                             │
   │  • ./mvnw clean package -DskipTests             │
   │  • docker compose up -d --build                 │
   │  • docker image prune -f                        │
   │  → returns StandardOutputContent / ErrorContent │
   └─────────────────────────────────────────────────┘
```

**Credential flow:** GitHub JWT → AWS STS → temporary AWS creds → used by `aws` CLI → call `ssm:SendCommand`/`GetCommandInvocation`. **No long-lived AWS keys anywhere in the repo.**

---

# 📜 PART 3 — GLOSSARY (ALL TERMS & ACRONYMS IN THIS FILE)

### 🧩 GitHub Actions / YAML
| Term | Meaning |
|---|---|
| **CI / CD** | Continuous Integration / Delivery-Deployment. |
| **Workflow** ⭐ | The whole YAML file. |
| **Job** ⭐ | `test` / `deploy` — each on a fresh VM. |
| **Step** ⭐ | One `uses:` or `run:` task. |
| **Runner** ⭐ | The VM executing a job (`ubuntu-latest`). |
| **`on:`** ⭐ | Trigger block. |
| **`push`** ⭐ | Event: commits uploaded to a branch. |
| **`workflow_dispatch`** ⭐ | Manual-run button. |
| **`needs:`** ⭐ | Job dependency. |
| **`uses:`** ⭐ | Run a pre-built action. |
| **`run:`** ⭐ | Shell command. |
| **`with:`** ⭐ | Inputs to an action. |
| **`env:`** (workflow / step) ⭐ | Env vars scoped to workflow or step. |
| **`permissions:`** ⭐ | Scopes for `GITHUB_TOKEN`. |
| **`id-token: write`** ⭐ | **Required for OIDC** — authorize JWT issuance. |
| **`contents: read`** ⭐ | Read repo files. |
| **`vars.*`** ⭐ | Repository/organization **config variables** (non-secret). |
| **`secrets.*`** ⭐ | Encrypted secrets (masked in logs). |
| **`${{ }}`** ⭐ | Expression interpolation. |
| **`\|\|` (in expressions)** ⭐ | Fallback: `A || B` = use `B` if `A` is empty. |
| **`\|` (YAML pipe)** ⭐ | Literal block scalar (multi-line string). |
| **`#`** ⭐ | YAML comment. |
| **`\` at end of line** ⭐ | Shell line continuation. |
| **Dead weight** ⭐ | Step that has no effect (the `checkout` in `deploy`). |

### ☕ Java / Build
| Term | Meaning |
|---|---|
| **JDK** ⭐ | Java Development Kit. |
| **JRE** | Java Runtime Environment (subset — no compiler). |
| **JVM** | Java Virtual Machine. |
| **Maven** ⭐ | Java build/dependency tool. |
| **`mvnw`** ⭐ | Maven Wrapper (self-downloading Maven). |
| **`-B`** ⭐ | Batch mode (non-interactive). |
| **`clean`** ⭐ | Delete `target/`. |
| **`verify`** ⭐ | Phase: unit + integration tests. |
| **`package`** ⭐ | Phase: produce `.jar`. |
| **`-DskipTests`** ⭐ | Compile but skip running tests. |
| **`-D`** ⭐ | Set a system property. |
| **`JAVA_HOME`** ⭐ | Env var pointing to the JDK install dir. |
| **Temurin** ⭐ | Eclipse Adoptium OpenJDK build (used in CI). |
| **Corretto** ⭐ | **Amazon's** free OpenJDK build (used on EC2). |
| **`java-21-amazon-corretto-devel`** ⭐ | The **-devel** RPM = includes full JDK (not just JRE). |
| **Surefire / Failsafe** | Maven unit/integration test plugins. |

### 🔐 AWS Identity / OIDC (the star of this file)
| Term | Meaning |
|---|---|
| **AWS** ⭐ | Amazon Web Services (cloud platform). |
| **IAM** ⭐ | Identity and Access Management (AWS permissions). |
| **Role** ⭐ | A temporary identity you **assume**; no permanent keys. |
| **ARN** ⭐ | **Amazon Resource Name** — unique identifier like `arn:aws:iam::123:role/X`. |
| **OIDC** ⭐ | **OpenID Connect** — identity layer on OAuth 2.0; used for "no long-lived keys" auth. |
| **OIDC provider** ⭐ | The identity source (GitHub = `token.actions.githubusercontent.com`). |
| **JWT** ⭐ | **JSON Web Token** — the signed identity assertion. |
| **STS** ⭐ | **AWS Security Token Service** — issues temporary credentials. |
| **`AssumeRoleWithWebIdentity`** ⭐ | STS API: exchange a JWT for temp credentials. |
| **Trust policy** ⭐ | The role's rule for "who may assume me." |
| **`sub` claim** ⭐ | Subject — e.g., `repo:org/repo:ref:refs/heads/main`. |
| **`aud` claim** ⭐ | Audience — e.g., `sts.amazonaws.com`. |
| **`AWS_ACCESS_KEY_ID`** | Env var auto-set by the action. |
| **`AWS_SECRET_ACCESS_KEY`** | Env var auto-set by the action. |
| **`AWS_SESSION_TOKEN`** | Env var auto-set (present for **temporary** creds). |
| **`AWS_REGION`** ⭐ | Target AWS region. |
| **`aws-actions/configure-aws-credentials@v4`** ⭐ | The action that performs the OIDC dance. |
| **Least privilege** | Grant only the minimum needed. |
| **CVE** | Common Vulnerabilities and Exposures (public security bug ID). |

### 📮 AWS SSM (Systems Manager)
| Term | Meaning |
|---|---|
| **SSM** ⭐ | **AWS Systems Manager** — fleet management. |
| **Run Command** ⭐ | SSM feature: send commands to instances. |
| **SSM agent** ⭐ | The software **pre-installed on the instance** that executes commands. |
| **Instance profile** ⭐ | IAM role attached to EC2 — lets the SSM agent register. |
| **`send-command`** ⭐ | API: dispatch a command to targets. |
| **`list-command-invocations`** ⭐ | API: which instances received the command? |
| **`get-command-invocation`** ⭐ | API: status + output for **one** instance. |
| **`AWS-RunShellScript`** ⭐ | Built-in SSM document for shell scripts. |
| **`--targets`** ⭐ | Targeting expression (`Key=tag:X,Values=Y`). |
| **Command ID** ⭐ | Tracking number for a dispatch. |
| **Invocation** ⭐ | One command × one instance. |
| **`StandardOutputContent`** ⭐ | Captured remote stdout (string field). |
| **`StandardErrorContent`** ⭐ | Captured remote stderr (string field). |
| **Status: `Pending`/`InProgress`/`Delayed`** | Non-final states. |
| **Status: `Success`/`Failed`/`Cancelled`/`TimedOut`** | **Final** states. |

### 🖥️ AWS CLI & Shell
| Term | Meaning |
|---|---|
| **AWS CLI** ⭐ | `aws` command-line tool. |
| **`--query`** ⭐ | **JMESPath** filter on JSON output. |
| **JMESPath** ⭐ | JSON query language used by AWS CLI. |
| **`--output`** ⭐ | Format: `json` / `text` / `table`. |
| **`--output text`** ⭐ | Plain text (no quotes). **Critical** for shell parsing. |
| **`$( )`** ⭐ | Command substitution. |
| **`${VAR}`** ⭐ | Variable expansion (braced). |
| **`set -euo pipefail`** ⭐ | **`-e`** exit on error · **`-u`** error on unset var · **`-o pipefail`** any pipe stage fails → fail. |
| **`errexit` / `nounset` / `pipefail`** | Names for the above options. |
| **Heredoc** ⭐ | `<<'DELIM'` = literal (no expansion) · `<<DELIM` = expanded. |
| **`cat`** ⭐ | Concatenate/print. |
| **`echo`** ⭐ | Print. |
| **`for ... done`** ⭐ | Loop. |
| **`seq 1 30`** ⭐ | Generate `1 2 … 30`. |
| **`_`** ⭐ | Throwaway variable name. |
| **`sleep 5`** ⭐ | Wait 5 seconds. |
| **`2>/dev/null`** ⭐ | Discard stderr. |
| **`\|\| true`** ⭐ | *"Don't fail `set -e` if this command fails."* |
| **`-n` / `-z`** ⭐ | **`-n`** = non-empty · **`-z`** = empty (test operators). |
| **`[ ... ]`** | POSIX test (same as `test`). |
| **`case ... esac`** ⭐ | Shell switch. |
| **`break`** ⭐ | Exit the loop. |
| **`exit 1`** ⭐ | Non-zero exit → fail. |
| **`!`** | Shell "not" (in `!=`). |
| **Polling** ⭐ | Repeatedly checking status until terminal. |
| **Budget** ⭐ | Max polling time (150s / 1200s here). |
| **`/dev/null`** ⭐ | The "black hole" device. |
| **POSIX** | Portable Unix standard (`sh`, `bash`, `dash`). |

### 🐧 Linux / EC2 / Networking
| Term | Meaning |
|---|---|
| **EC2** ⭐ | **Elastic Compute Cloud** — AWS VM service. |
| **Instance** ⭐ | One VM. |
| **AMI** | **Amazon Machine Image** — the template the instance is created from. |
| **Amazon Linux** ⭐ | AWS's own RHEL-family OS (uses `dnf`). |
| **RHEL** | Red Hat Enterprise Linux (family). |
| **`dnf`** ⭐ | Package manager on Amazon Linux 2023 / RHEL 8+ (successor to `yum`). |
| **`yum`** | Older package manager (still works on AL2). |
| **RPM** | The `.rpm` package format. |
| **`sudo`** ⭐ | Run as root. |
| **`-y`** ⭐ | Auto-confirm prompts. |
| **`unzip`** ⭐ | CLI to extract `.zip`. |
| **`/opt`** ⭐ | Standard Linux location for third-party software. |
| **`/usr/lib/jvm`** ⭐ | Standard Linux location for JDK installs. |
| **`CVE-2022-24765`** ⭐ | The Git vulnerability that led to `safe.directory`. |
| **`git config --global --add safe.directory`** ⭐ | Whitelist folder owned by a different user. |
| **`ec2-user` / `ssm-user`** | The default login accounts on Amazon Linux / SSM. |
| **Tag** ⭐ | Key=value metadata on AWS resources (`Role=microservices-backend`). |
| **No open ports** ⭐ | SSM uses **outbound** HTTPS — no inbound firewall rule needed. |

### 🐳 Docker / Compose
| Term | Meaning |
|---|---|
| **Docker** ⭐ | Containerization tool. |
| **Image** ⭐ | Read-only packaged template. |
| **Container** ⭐ | Running instance of an image. |
| **Dockerfile** ⭐ | Recipe to build an image. |
| **Docker Compose** ⭐ | Multi-container orchestrator from one YAML. |
| **`--env-file`** ⭐ | File for `${VAR}` interpolation in compose. |
| **`-f` (compose)** ⭐ | Use a specific compose file. |
| **`up -d`** ⭐ | Create/start containers, **detached**. |
| **`--build`** ⭐ | **Rebuild** the image **locally** (vs. `pull` from registry). |
| **`--remove-orphans`** | Delete containers not in the compose file (⚠️ missing here). |
| **`image prune -f`** ⭐ | Delete dangling images, no prompt. |
| **Dangling image** ⭐ | Untagged leftover image layers. |
| **Recreate** | Stop+remove+start because image/config changed. |
| **Detached** ⭐ | Background mode (`-d`). |

---

# 🎬 PART 4 — THE WHOLE FILE IN ONE BREATH

> 👶 **Baby version:** *"When the head chef publishes the final recipe to `main`, the robot first **taste-tests** the cake. If it passes, it puts on its **fancy clothes** and walks to the **passport office** (GitHub OIDC), which gives it a **temporary passport**. It takes the passport to the **AWS border guard** (STS), who gives it a **1-hour visa** (temp credentials). With the visa, it **drops a letter through the mail slot** (SSM Run Command) addressed to **'any house with the `Role=microservices-backend` sign.'** The letter says: *'Pull the latest code, install Java 21, rebuild containers, sweep the floor.'* The butler inside the house reads the letter, runs the instructions, and writes down **every word** he did (stdout) and **every complaint** (stderr). Our robot **watches the butler's status board** every 15s for up to 20 minutes. When the butler says **`Success`** → job is green. If he says **anything else** → robot **screams the actual status and fails**. It also **always copies the butler's diary** into the log, so the chef can see what really happened."*

> 🧑‍💻 **Tech version:** *"Triggers on push to `main` or manual dispatch. `permissions: id-token: write` enables OIDC; `AWS_REGION` defaults to `us-east-1` via `vars.AWS_REGION || 'us-east-1'`. **Job 1 `test`**: ubuntu + Temurin JDK 21 + Maven cache → `./mvnw -B clean verify`. **Job 2 `deploy`** (`needs: test`): `aws-actions/configure-aws-credentials@v4` exchanges a GitHub OIDC JWT for temporary AWS credentials by assuming `vars.AWS_DEPLOY_ROLE_ARN` (no long-lived keys). Then, with `set -euo pipefail`, it builds a JSON payload via a **quoted heredoc** (`<<'JSON'`) — literal, no local expansion — containing the remote script: `set -e`, `cd /opt/spring-microservices-lab`, `git safe.directory` whitelist, `git fetch` + `git reset --hard origin/main`, assert `.env.aws` exists, `dnf install java-21-amazon-corretto-devel unzip`, set `JAVA_HOME`, `./mvnw clean package -DskipTests`, `docker compose --env-file .env.aws -f docker-compose.aws.yml up -d --build`, `docker image prune -f`. It dispatches via `aws ssm send-command --document-name AWS-RunShellScript --targets Key=tag:Role,Values=microservices-backend`, captures `CommandId`, **polls `list-command-invocations`** (30×5s) to find the target `InstanceId`, **polls `get-command-invocation`** (80×15s) for the terminal `Status`, **always** prints `StandardOutputContent`/`StandardErrorContent` with `|| true`, and **fails (`exit 1`) if the status isn't `Success`**."*

---

# 🚨 PART 5 — REVIEWER NOTES (things an interviewer/reviewer will ask)

| # | Observation | Why it matters |
|---|---|---|
| 1 | **`checkout` in `deploy` is dead weight** | The remote script does its own `git fetch`. Removing saves ~5s per run. |
| 2 | **No `concurrency` block** | Two pushes → **two SSM commands** race on the same instance. Add `concurrency: {group: deploy-aws, cancel-in-progress: false}`. |
| 3 | **No `environment:` block** | Adding `environment: production` gives you **manual approval gates**, deployment history, and **environment-scoped secrets/vars**. |
| 4 | **`vars.AWS_DEPLOY_ROLE_ARN` is a `var`, not a `secret`** | ✅ **Correct** — an ARN is not a secret. **The trust policy is the real security boundary.** Don't move it to `secrets`. |
| 5 | **Q: what happens if the trust policy is too permissive?** | E.g., `repo:MyUser/*` → **any branch** can deploy. Pin to `repo:MyUser/spring-microservices-lab:ref:refs/heads/main` (or `:environment:production`). |
| 6 | **`--build` vs `pull`** | This builds **on EC2** (simple, no registry) → slower deploys, uses instance CPU, and **what was tested ≠ what was deployed** (CI tested one jar, EC2 built another). The Oracle pipeline was the "build once, deploy many" gold standard. **Trade-off is real.** |
| 7 | **Missing `--remove-orphans`** | Removed services keep running and eat memory on a small instance. Add it — cheap. |
| 8 | **`dnf install` on every deploy** | Idempotent but slow (~30-60s). Move to **a pre-baked AMI** (or use `dnf -y install --setopt=install_weak_deps=False` and check `command -v javac` first). |
| 9 | **No rollback on failure** | If `docker compose up` fails halfway → 2 new + 3 old containers. A production-grade version would keep the **previous image** and `compose up` back to it on failure. |
| 10 | **SSM log truncation (~24KB)** | For long builds, push logs to **S3** and link them. This file relies on the truncated `StandardOutputContent` — fine for small scripts, risky for big builds. |
| 11 | **Two nested shells, both need `set -e`** | The **runner shell** (`set -euo pipefail`) and the **remote shell** (`"set -e"` in the JSON) are separate processes. Forgetting one leaves a hole. This file gets it right. ✅ |
| 12 | **The quoted heredoc `<<'JSON'` is fragile** | If someone "helpfully" changes it to `<<JSON`, the `\"` escapes break → **invalid JSON → SSM error → hours of debugging**. Put a comment **and** a lint check in CI: `echo "$SSM_PARAMS" | jq . >/dev/null`. ⭐ |
| 13 | **No `aws ssm cancel-command` on timeout** | If the 20-min loop times out, the remote command **keeps running** on the instance. Add `aws ssm cancel-command --command-id "$COMMAND_ID" --instance-ids "$INSTANCE_ID" \|\| true` in the failure path. |
| 14 | **`trust policy` example is missing** | The comment shows the **ARN format** but not the **trust policy** — which is the *real* config. **Document it** next to the workflow. |
| 15 | **Tag-based targeting is a scalability win** ⭐ | Compare to Oracle (SSH to a specific IP). Here, **add 10 instances with the tag** → all get the command, **no workflow change**. **This is the modern pattern.** |

**One-line upgrades:**
```yaml
# 1. Add concurrency
concurrency: { group: deploy-aws, cancel-in-progress: false }

# 2. Environment gate (requires AWS + GitHub env setup)
environment: production

# 3. Add --remove-orphans
docker compose --env-file .env.aws -f docker-compose.aws.yml up -d --build --remove-orphans

# 4. Cancel on timeout
# ... inside the STATUS loop, if status is non-final and loop ends:
aws ssm cancel-command --command-id "${COMMAND_ID}" --instance-ids "${INSTANCE_ID}" || true
```

---

# 🆚 BONUS — ORACLE (SSH) vs AWS (OIDC + SSM) — same goal, different physics

| Aspect | Oracle file (SSH) | AWS file (OIDC + SSM) |
|---|---|---|
| **Authentication to cloud** | **Static SSH key** stored as `secret` | **OIDC → short-lived AWS creds**, no static key ⭐ |
| **Network path** | Inbound **SSH (port 22)** — must be open ⚠️ | **Outbound HTTPS** (SSM agent calls AWS) — **no open ports** ⭐ |
| **Discovery** | **Hardcoded IP** in `secret.ORACLE_VM_IP` | **Tag-based** (`tag:Role=microservices-backend`) ⭐ |
| **Image build** | Built in CI → pushed to GHCR → pulled on VM | **Built on the VM** (`--build`) |
| **Architecture** | **arm64** — needs **QEMU** in CI | Whatever EC2 runs (amd64 typical) — no QEMU |
| **Failure propagation** | SSH exit code → job fails | Must **poll** + **check status** manually ⭐ |
| **Logs** | Streamed directly in step | **Pulled after the fact** via `get-command-invocation` |
| **Wall-clock** | Faster (image already built) | Slower (build on instance) |
| **Complexity** | Simpler YAML, **worse security** | More YAML, **best-in-class security** |

**Takeaways to memorize for an interview:**
1. **OIDC = no static secrets.** This is *the* modern CI→cloud authentication pattern.
2. **SSM = no open ports, no SSH keys, tag-based targeting.** More secure and more scalable than SSH.
3. **Quoted heredoc (`<<'JSON'`) = literal payload.** Prevents local expansion from corrupting the JSON or leaking secrets.
4. **Two shells, both need `set -e`.** Runner-side and remote-side are independent processes.
5. **Asynchronous dispatch requires polling + explicit status check.** Otherwise the workflow silently "succeeds" even when the remote script fails.

You now understand every line, every acronym, and every analogy. 🎉