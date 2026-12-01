# Run the GitHub Actions CI locally with `act` (what works and what does not)

This guide is self-contained. It explains how to run this repository's GitHub
Actions workflows on your own machine with Docker and `act`, exactly what will
work, what will fail, and the commands to run each job.

**Short answer:** `act` is an emulator, not GitHub Actions. It can run the CI
build/test jobs if your environment cooperates. It **cannot** run the AWS or
Azure deploy jobs because they need GitHub OIDC tokens, which only GitHub can
mint. The Oracle deploy job uses SSH rather than OIDC, so it is the only deploy
job that could run under `act` with enough manual setup, but that is not the real
GitHub environment and is not recommended.

I ran this repository's CI job with `act` on macOS/Apple Silicon and it **failed**
at `actions/setup-java@v4`. The exact output and workarounds are below.

---

## 1. What `act` is

`act` reads `.github/workflows/*.yml` and executes the jobs inside Docker
containers, approximating a GitHub-hosted runner. It is a third-party tool
(https://github.com/nektos/act), not part of GitHub.

It does **not** provide:

- GitHub OIDC tokens (`permissions: id-token: write`)
- the real `GITHUB_TOKEN` with repository permissions
- GitHub-hosted runner images or the exact toolset
- GitHub cache/artifact services (it has partial local emulation)
- repository/environment secrets unless you pass them manually

---

## 2. Install the tools

### macOS

```bash
brew install act
act --version
```

Docker Desktop must be running:

```bash
docker version
```

### Ubuntu / Debian

```bash
curl -s https://raw.githubusercontent.com/nektos/act/master/install.sh | sudo bash
act --version
```

Or download a release binary from
https://github.com/nektos/act/releases and put it on `PATH`.

### Windows

Use WSL2 with Docker Desktop integration, then follow the Ubuntu steps.

The repository also needs JDK 21 **only if you run the workflow steps directly
instead of `act`** (the act container installs its own JDK through
`actions/setup-java`).

### 2.1 Get the repository

If you already cloned the project, skip this block. Otherwise:

```bash
# Option A: clone an existing repository
git clone https://github.com/<OWNER>/<REPO>.git spring-microservices-lab
cd spring-microservices-lab

# Option B: create a new repository from a local copy
git init
git add .
git commit -m "initial commit"
brew install gh                 # macOS; Ubuntu: sudo apt-get install -y gh
gh auth login
gh repo create spring-microservices-lab --private --source=. --remote=origin --push
```

`act` must be run from the repository root because `.github/workflows/` is
relative to it.

---

## 3. List the workflows and jobs

From the repository root:

```bash
act -l
```

Current output maps to:

| Workflow | Jobs |
|---|---|
| `ci.yml` (CI - Build & Test) | `build-and-test`, `docker-build` |
| `deploy-aws.yml` | `test`, `deploy` |
| `deploy-azure.yml` | `test`, `build-and-push`, `deploy` |
| `deploy-oracle.yml` | `test`, `build-and-push`, `deploy` |

`act -l` also warns that this repo has several jobs named `test`; always pass
`-W <workflow-file>` so `act` knows which one you mean.

---

## 4. Run the CI build-and-test job

This is the job that runs `./mvnw -B clean verify` (33 tests).

```bash
act workflow_dispatch \
  -W .github/workflows/ci.yml \
  -j build-and-test \
  -P ubuntu-latest=catthehacker/ubuntu:act-latest
```

On Apple Silicon add the architecture flag:

```bash
act workflow_dispatch \
  -W .github/workflows/ci.yml \
  -j build-and-test \
  --container-architecture linux/amd64 \
  -P ubuntu-latest=catthehacker/ubuntu:act-latest
```

### 4.1 Verified result on this machine

I ran exactly the second command on macOS/Apple Silicon with `act` 0.2.99 and
Docker 28.3.3. It failed before Maven started:

```
::error::The process '/usr/bin/tar' failed with exit code 2
tar: ... Cannot open: Function not implemented
❌ Failure - Main Set up JDK 21
Job 'Build & Test (JDK 21)' failed
```

So on this machine `act` is **not a working path** for `ci.yml`. The failure is
inside `actions/setup-java@v4` extracting the JDK under amd64 emulation.

If you are on a native Linux x86_64 host, the same command may work. That was not
verified here, so do not assume it.

### 4.2 If setup-java fails for you

Try, in this order:

1. Run on a native Linux x86_64 machine (not Apple Silicon emulation).
2. Pull the image explicitly first:
   ```bash
   docker pull catthehacker/ubuntu:act-latest
   ```
3. Use the full runner image (larger download):
   ```bash
   act workflow_dispatch -W .github/workflows/ci.yml -j build-and-test \
     -P ubuntu-latest=ghcr.io/catthehacker/ubuntu:full-latest
   ```
4. Skip `act` and run the same commands directly (section 10). This is the
   reliable option.

---

## 5. Run the CI docker-build job

This job packages each service and runs `docker build` for all five services.
It needs Docker access **inside** the act container.

```bash
docker pull catthehacker/ubuntu:act-latest

act workflow_dispatch \
  -W .github/workflows/ci.yml \
  -j docker-build \
  -P ubuntu-latest=catthehacker/ubuntu:act-latest
```

Notes:
- `act` bind-mounts the Docker daemon socket into the job container by default.
  If your Docker socket is somewhere else, pass
  `--container-daemon-socket unix:///var/run/docker.sock` (or
  `unix://$HOME/.docker/run/docker.sock` on Docker Desktop for Mac). Do not also
  add a manual `--volume` for the same socket; Docker rejects duplicate mounts.
- The matrix runs five services sequentially in `act`.
- The nested `docker build` uses that socket.
- If `actions/setup-java` fails, this job fails for the same reason as above.
- Image tags use `${{ github.sha }}`; under `act` this is a local placeholder,
  not your real commit.

---

## 6. Run the `test` jobs of the deploy workflows

Each deploy workflow starts with a `test` job that is the same Maven build. You
can run them with `act`:

```bash
act workflow_dispatch -W .github/workflows/deploy-aws.yml \
  -j test -P ubuntu-latest=catthehacker/ubuntu:act-latest

act workflow_dispatch -W .github/workflows/deploy-azure.yml \
  -j test -P ubuntu-latest=catthehacker/ubuntu:act-latest

act workflow_dispatch -W .github/workflows/deploy-oracle.yml \
  -j test -P ubuntu-latest=catthehacker/ubuntu:act-latest
```

These are the same 33-test build. If `ci.yml` fails under `act`, these will too.

---

## 7. Why the AWS and Azure deploy jobs cannot run under `act`

### AWS (`deploy-aws.yml` → `deploy`)

The job starts with:

```yaml
permissions:
  id-token: write
```

and uses `aws-actions/configure-aws-credentials@v4` with
`role-to-assume: ${{ vars.AWS_DEPLOY_ROLE_ARN }}`.

`act` cannot obtain a GitHub OIDC token, so AWS cannot exchange it for temporary
credentials. The job fails at that step. You can pass an access key manually and
rewrite the workflow, but then it is no longer the GitHub OIDC flow this repo
documents.

### Azure (`deploy-azure.yml` → `deploy`)

The job uses `azure/login@v2` with `client-id`, `tenant-id`, and `subscription-id`
and OIDC. Same problem: no GitHub OIDC token under `act`. It fails at login.

### Oracle (`deploy-oracle.yml` → `deploy`)

This job uses `appleboy/ssh-action` with `ORACLE_VM_IP` and `ORACLE_SSH_KEY`,
not OIDC. In principle it could run under `act` if you pass those secrets and the
GHCR token, but:
- the `build-and-push` job needs `packages: write` and a real registry login;
- nested Docker is required;
- it would deploy from a laptop through the emulator, not from GitHub.

Do not use `act` for a real deployment. Use the workflow on GitHub, or run the
Compose commands directly on the VM.

---

## 8. Passing secrets and variables to `act`

`act` does not read GitHub repository secrets. Supply them explicitly.

Secrets:

```bash
act workflow_dispatch -W .github/workflows/ci.yml -j build-and-test \
  -P ubuntu-latest=catthehacker/ubuntu:act-latest \
  -s MY_SECRET=value
```

From a file (one `NAME=value` per line, gitignored):

```bash
cat > .secrets <<'EOF'
ORACLE_VM_IP=203.0.113.10
GITHUB_TOKEN=ghp_xxx
EOF
chmod 600 .secrets

act workflow_dispatch -W .github/workflows/deploy-oracle.yml \
  -j test -P ubuntu-latest=catthehacker/ubuntu:act-latest \
  --secret-file .secrets
```

Variables (the `vars.*` context):

```bash
act workflow_dispatch -W .github/workflows/deploy-aws.yml \
  -j test -P ubuntu-latest=catthehacker/ubuntu:act-latest \
  --var AWS_DEPLOY_ROLE_ARN=arn:aws:iam::123456789012:role/GitHubActionsDeployRole \
  --var AWS_REGION=us-east-1
```

`.secrets` and `.vars` are listed in this repository's `.gitignore`, so they will
not be committed accidentally. Still keep their permissions at `600`.

---

## 9. Optional `.actrc`

A `.actrc` file reduces typing. Create it in the repository root (or `~/.actrc`):

```
-P ubuntu-latest=catthehacker/ubuntu:act-latest
--container-architecture linux/amd64
```

Then the commands shorten to:

```bash
act workflow_dispatch -W .github/workflows/ci.yml -j build-and-test
```

Do not commit `.actrc` if it contains machine-specific settings.

---

## 10. Reliable alternative: run the same steps directly

If `act` fails, these commands reproduce the CI work without Docker emulation.

```bash
cd spring-microservices-lab
export JAVA_HOME=$(/usr/libexec/java_home -v 21)      # macOS

# build-and-test job
./mvnw -B clean verify                                 # 33 tests

# docker-build job
for s in discovery-service gateway-service user-service order-service batch-service; do
  ./mvnw -B -pl "$s" -am package -DskipTests
  docker build -t "$s:local" "./$s"
done
```

This is exactly what `ci.yml` does, apart from uploading the surefire reports to
GitHub. It is more reliable than `act` and is what you should use to prove the
build locally.

Static checks (same as this repository's review):

```bash
actionlint .github/workflows/*.yml
shellcheck scripts/*.sh azure/*.sh docker/postgres/init/*.sh
```

---

## 11. Trigger the real GitHub Actions instead

The only way to run the real AWS/Azure/Oracle CD is to let GitHub run it.

```bash
git push origin main

gh workflow run "CI - Build & Test"
gh workflow run "Deploy Backend to AWS EC2"
gh workflow run "Deploy Backend to Azure Container Apps"
gh workflow run "Deploy Backend to Oracle"

gh run list --limit 10
RUN_ID=$(gh run list --workflow "CI - Build & Test" --limit 1 \
  --json databaseId --jq '.[0].databaseId')
gh run watch "$RUN_ID"
gh run view "$RUN_ID" --log
```

This executes on GitHub's runners. It is not local Docker. That is the honest
definition of "GitHub CI/CD".

---

## 12. If you truly need the engine on your own machine

Use a self-hosted GitHub Actions runner registered to this repository. It runs the
real engine on your machine instead of emulating it. For example, the
`myoung34/github-runner` Docker image:

```bash
docker run -d --name gh-runner --restart unless-stopped \
  -e REPO_URL="https://github.com/<OWNER>/<REPO>" \
  -e RUNNER_TOKEN="<RUNNER_REGISTRATION_TOKEN>" \
  -e RUNNER_NAME="local-docker-runner" \
  -e LABELS="self-hosted,linux,x64" \
  -v /var/run/docker.sock:/var/run/docker.sock \
  myoung34/github-runner:latest
```

Get the registration token:

```bash
gh api -X POST repos/<OWNER>/<REPO>/actions/runners/registration-token \
  --jq .token
```

Then change `runs-on: ubuntu-latest` to `runs-on: [self-hosted, linux, x64]` in
the workflows you want to run locally.

Caveats:
- This is a persistent runner, not a one-off `act` run.
- It consumes GitHub Actions minutes on private repos (self-hosted minutes are
  free, but GitHub still records the run).
- OIDC availability on self-hosted runners depends on GitHub's current behavior
  and your network; verify before relying on it for AWS/Azure.
- The runner container needs Docker socket access for image builds.

For this lab, GitHub-hosted runners plus the local Compose/kind demos are enough.

---

## 13. Troubleshooting

| Symptom | Cause | Fix |
|---|---|---|
| `tar: Cannot open: Function not implemented` during setup-java | amd64 emulation on Apple Silicon | Use native Linux x86_64, or run the commands directly (section 10) |
| `unable to find image ... locally` | image not pulled | `docker pull catthehacker/ubuntu:act-latest` |
| `Cannot connect to the Docker daemon` | Docker Desktop not running | start Docker |
| `docker: command not found` inside the job | image lacks the Docker CLI | use an image that includes Docker (the `catthehacker/ubuntu:act-latest` image does) |
| `Cannot connect to the Docker daemon` inside the job | socket not mounted | pass `--container-daemon-socket unix:///var/run/docker.sock` (or your Docker socket path) |
| `credentials could not be loaded` in AWS job | no GitHub OIDC under act | cannot be fixed without real GitHub; trigger the workflow there |
| `AADSTS...` / Azure login fails | no GitHub OIDC under act | same |
| Secrets are empty | act does not read repo secrets | pass `-s NAME=value` or `--secret-file` |
| Matrix only runs one value | act behavior/version | run on GitHub, or run the steps manually per service |
| Cache/artifact warnings | act emulation | ignore; the build still runs |
| Wrong job runs | multiple jobs named `test` | pass `-W <file>` and `-j <job>` |

---

## 14. Summary table

| Workflow job | `act` support | Reason |
|---|---|---|
| ci.yml `build-and-test` | Should work on Linux x86_64; failed on this machine | setup-java extraction under emulation |
| ci.yml `docker-build` | Works if Docker socket is mounted and setup-java works | nested Docker |
| deploy-aws.yml `test` | Same as build-and-test | no OIDC needed |
| deploy-aws.yml `deploy` | **No** | GitHub OIDC + SSM |
| deploy-azure.yml `test` | Same as build-and-test | no OIDC needed |
| deploy-azure.yml `build-and-push` | Partly; needs GHCR credentials and Docker | `GITHUB_TOKEN`/secrets |
| deploy-azure.yml `deploy` | **No** | Azure OIDC |
| deploy-oracle.yml `test` | Same as build-and-test | no OIDC needed |
| deploy-oracle.yml `build-and-push` | Partly; needs GHCR + Docker | `GITHUB_TOKEN`/secrets |
| deploy-oracle.yml `deploy` | Possible with SSH secrets, not recommended | no OIDC, but emulated and risky |

The honest recommendation: use `act` only to sanity-check the CI jobs, run the
commands directly for a reliable local build, and use GitHub for real CI/CD.
