# Deploy to Azure (Container Apps + managed Eureka + PostgreSQL Flexible Server)

This guide is self-contained and assumes you start with no Azure account. It
covers registration, service principal + GitHub OIDC, GHCR images, the
infrastructure script, GitHub secrets, deploy, and verification.

**Architecture:** four Container Apps run the gateway (external, port 8080) and
the internal user (8081), order (8082), and batch (8083) services. Service
discovery is the Azure **managed Eureka Server for Spring** Java component; the
discovery-service image is **not** deployed on Azure. Data lives in an Azure
PostgreSQL Flexible Server (`userdb`, `orderdb`, `batchdb`).

**Free-tier honesty:** the Azure free account gives credits and 12 months of
Burstable B1MS PostgreSQL (750 hours/month, 32 GB). Container Apps has a monthly
free grant, but the managed Eureka Java component is always-on and consumes part
of it. This stack is **not free forever**. Delete the resource group after the
demo.

**Verification status:** the Azure CLI flags used here were checked against the
installed `az` CLI (`az containerapp create/update/exec/logs`, `az ad app
federated-credential`, `az postgres flexible-server`). The full deployment was
**not executed here** because it creates billable resources. Portal labels can
change; the CLI commands are the authoritative equivalent.

---

## 1. Files you will touch

| File / item | Location | What it contains |
|---|---|---|
| `.github/workflows/deploy-azure.yml` | repository | test + build/push + roll images |
| `azure/deploy-azure.sh` | repository | creates every Azure resource |
| `docker-compose.aws.yml` | repository | not used by Azure; useful locally |
| `.github` secrets | GitHub UI | `AZURE_CLIENT_ID`, `AZURE_TENANT_ID`, `AZURE_SUBSCRIPTION_ID` |
| shell variables for the script | your laptop | `DB_PASSWORD`, `GITHUB_REPO`, `GITHUB_TOKEN`, `GITHUB_ACTOR` |

There is **no** `.env` file for Azure. The database password is passed to the
script and stored as a Container App secret by the script.

---

## 2. Register an Azure account

1. Open https://azure.microsoft.com/free
2. Select **Start free**.
3. Sign in with a Microsoft account, or create one.
4. **Profile**: country/region, first name, last name, email, phone.
5. **Identity verification**: phone (SMS/call) and card.
6. **Agreement**: accept the terms.
7. The free account typically includes a 30-day credit and a set of 12-month
   free services (including PostgreSQL Flexible Server B1MS). Offers vary by
   region and date; check the signup page for the current terms.
8. Sign in to the portal: https://portal.azure.com
9. Enable MFA on the account: portal top-right avatar > **View account** >
   **Security info** > **Add sign-in method** > Authenticator app.
10. Create a budget alert: **Cost Management + Billing** > **Budgets** >
    **Add** > set e.g. $20/month and an email alert.

**Region:** this repository's script uses `eastus`. Keep that unless you change
`LOCATION` in `azure/deploy-azure.sh`. Not every region supports managed Java
components.

---

## 3. Install the Azure CLI and log in

```bash
# macOS
brew install azure-cli
# Ubuntu/Debian
curl -sL https://aka.ms/InstallAzureCLIDeb | sudo bash

az version
az login
```

`az login` opens a browser. After login:

```bash
az account list --output table
az account set --subscription "<SUBSCRIPTION_ID>"
az account show --query "{name:name, id:id, tenantId:tenantId, user:user.name}" -o json
```

Save the subscription id and tenant id:

```bash
export SUBSCRIPTION_ID=$(az account show --query id -o tsv)
export TENANT_ID=$(az account show --query tenantId -o tsv)
echo "$SUBSCRIPTION_ID"
echo "$TENANT_ID"
```

### 3.1 GitHub account, CLI, and repository

The workflows and the federated credential need a GitHub repository.

1. Register at https://github.com/signup and verify the email.
2. Install the GitHub CLI:

```bash
brew install gh                 # macOS
# Ubuntu: sudo apt-get install -y gh
gh auth login                   # GitHub.com -> HTTPS -> browser
gh auth status
```

3. Create an empty repository at https://github.com/new named
   `spring-microservices-lab` (do not add a README).
4. Push the project:

```bash
cd spring-microservices-lab
git init
git add .
git commit -m "initial commit"
git remote add origin https://github.com/<OWNER>/<REPO>.git
git branch -M main
git push -u origin main
```

The federated credential subject and the GHCR image names use `<OWNER>/<REPO>`.

---

## 4. Create the service principal and federated credential

GitHub Actions uses OIDC, so no client secret is stored in GitHub.

```bash
az ad sp create-for-rbac \
  --name github-actions-aca \
  --role Contributor \
  --scopes "/subscriptions/${SUBSCRIPTION_ID}" \
  --create-password false
```

Output example:

```json
{
  "appId": "00000000-0000-0000-0000-000000000000",
  "displayName": "github-actions-aca",
  "tenant": "11111111-1111-1111-1111-111111111111"
}
```

Save the `appId`:

```bash
export AZURE_CLIENT_ID=<APP_ID>
```

`--create-password false` means no client secret exists; do not look for one.
OIDC is the only credential.

### 4.1 Federated credential

Create `gh-oidc.json`. Replace `<OWNER>`, `<REPO>`.

Classic subject format:

```json
{
  "name": "github-main",
  "issuer": "https://token.actions.githubusercontent.com",
  "subject": "repo:<OWNER>/<REPO>:ref:refs/heads/main",
  "audiences": ["api://AzureADTokenExchange"]
}
```

If your repository uses GitHub's immutable subject claims (repositories created
after July 15, 2026), the subject contains IDs instead:

```bash
gh api repos/<OWNER>/<REPO> --jq '{owner_id: .owner.id, repo_id: .id}'
```

Use:

```
repo:<OWNER>@<OWNER_ID>/<REPO>@<REPO_ID>:ref:refs/heads/main
```

If you are unsure, run the workflow once; `azure/login` prints the exact `sub`
claim that was presented. Put that exact string into `subject`.

Create the credential:

```bash
az ad app federated-credential create \
  --id "$AZURE_CLIENT_ID" \
  --parameters gh-oidc.json

az ad app federated-credential list --id "$AZURE_CLIENT_ID" -o table
```

Portal equivalent:
- Microsoft Entra ID > App registrations > `github-actions-aca` >
  **Certificates & secrets** > **Federated credentials** > **Add credential**.
- Federated credential scenario: **GitHub Actions deploying Azure resources**.
- Organization / Repository / Entity type **Branch** / Branch **main** (or use
  the exact subject JSON above).

### 4.2 Store the three GitHub secrets

```bash
gh secret set AZURE_CLIENT_ID --body "$AZURE_CLIENT_ID"
gh secret set AZURE_TENANT_ID --body "$TENANT_ID"
gh secret set AZURE_SUBSCRIPTION_ID --body "$SUBSCRIPTION_ID"
```

GitHub UI exact path:
**Repository > Settings > Secrets and variables > Actions > Secrets tab >
New repository secret**. Add each of:

| Name | Value |
|---|---|
| `AZURE_CLIENT_ID` | `appId` from step 4 |
| `AZURE_TENANT_ID` | `tenant` from step 4 / `az account show` |
| `AZURE_SUBSCRIPTION_ID` | `az account show --query id -o tsv` |

Do **not** create `AZURE_CLIENT_SECRET`; the workflow does not use one.

---

## 5. Create the GHCR token used by the infrastructure script

`azure/deploy-azure.sh` logs in to GHCR and passes registry credentials to each
Container App so the apps can pull private images.

Create a classic personal access token:

1. GitHub > your avatar > **Settings**.
2. **Developer settings** (bottom of the left menu).
3. **Personal access tokens** > **Tokens (classic)**.
4. **Generate new token (classic)**.
5. **Note**: `azure-deploy-ghcr`.
6. **Expiration**: 30 days (or your policy).
7. **Select scopes**: check **`read:packages`** only.
8. **Generate token** and copy it.

Alternative: fine-grained token > **Packages: Read** on the repository.

Do not paste the token into a file. Export it in the shell:

```bash
read -r -s GITHUB_TOKEN
export GITHUB_TOKEN
```

(GitHub Actions itself does not need this token: its built-in `GITHUB_TOKEN`
has `packages: write` because the workflow declares it.)

Your GitHub username:

```bash
export GITHUB_ACTOR="<GITHUB_USERNAME>"
export GITHUB_REPO="<OWNER>/<REPO>"          # lowercase or uppercase; script lowercases
```

---

## 6. Build and push the images

The workflow `.github/workflows/deploy-azure.yml` builds exactly four images
(discovery-service is intentionally not deployed on Azure):

```
ghcr.io/<owner>/<repo>/gateway-service:latest
ghcr.io/<owner>/<repo>/user-service:latest
ghcr.io/<owner>/<repo>/order-service:latest
ghcr.io/<owner>/<repo>/batch-service:latest
```

The image namespace is `${GITHUB_REPOSITORY,,}` (lowercased), because GHCR
requires lowercase names.

### 6.1 Build and push manually

```bash
cd spring-microservices-lab
export JAVA_HOME=$(/usr/libexec/java_home -v 21)

echo "$GITHUB_TOKEN" | docker login ghcr.io -u "$GITHUB_ACTOR" --password-stdin

NAMESPACE=$(echo "<OWNER>/<REPO>" | tr '[:upper:]' '[:lower:]')

for s in gateway-service user-service order-service batch-service; do
  ./mvnw -B -pl "$s" -am package -DskipTests
  docker build -t "ghcr.io/${NAMESPACE}/${s}:latest" "./${s}"
  docker push "ghcr.io/${NAMESPACE}/${s}:latest"
done
```

The batch image contains `/app/data/imports/customers.csv` because its Dockerfile
runs `COPY data /app/data`.

### 6.2 Let GitHub Actions build and push

Push to `main` or run the workflow (section 9). The `build-and-push` job uses
`docker/build-push-action@v5` with `push: true`.

**Ordering:** you can run `azure/deploy-azure.sh` before the images exist. The
Container Apps are created referencing the image names; the first revisions may
fail to pull until the first workflow push completes. Then the workflow's
`az containerapp update --image` rolls the real images.

---

## 7. Create the Azure infrastructure

`azure/deploy-azure.sh` creates:

1. Resource group `rg-microservices-prod` (region `eastus`).
2. Log Analytics workspace `log-microservices`.
3. Container Apps environment `aca-env-microservices` wired to that workspace.
4. Managed Eureka Java component `eureka-component` (1 replica).
5. PostgreSQL Flexible Server `psql-microservices-<random>`:
   - admin `pgadmin`, your password
   - Burstable `Standard_B1ms`, 32 GB, PostgreSQL 16
   - public access `0.0.0.0` (Azure services only)
6. Databases `userdb`, `orderdb`, `batchdb`.
7. Four Container Apps:
   - `gateway-service`: external ingress, target 8080, 0.5 CPU / 1 GiB,
     0-3 replicas, bound to Eureka.
   - `user-service`: internal, 8081, 0.5/1 GiB, 0-3, bound to Eureka,
     DB env + secret.
   - `order-service`: internal, 8082, 0.5/1 GiB, 0-3, bound to Eureka,
     DB env + secret.
   - `batch-service`: internal, 8083, 0.5/1 GiB, 0-2, bound to Eureka,
     DB env + secret, `CSV_PATH=/app/data/imports/customers.csv`.

Run it:

```bash
cd spring-microservices-lab
read -r -s DB_PASSWORD
export DB_PASSWORD
export GITHUB_REPO="<OWNER>/<REPO>"
export GITHUB_ACTOR="<GITHUB_USERNAME>"
export GITHUB_TOKEN            # already exported in section 5

chmod +x azure/deploy-azure.sh
./azure/deploy-azure.sh
```

At the end it prints the gateway FQDN. It also enables the preview `containerapp`
CLI extension because managed Java components live in it.

### 7.1 Portal equivalent (full field list)

The script is the supported path. If you must click through the portal:

**Resource group**
- Resource groups > Create > Subscription, Resource group name
  `rg-microservices-prod`, Region `East US` > Review + create.

**Log Analytics workspace**
- Create a resource > Log Analytics workspace > Subscription, resource group,
  name `log-microservices`, region `East US` > Review + create.

**Container Apps environment**
- Create a resource > Container Apps Environment > name
  `aca-env-microservices`, resource group, region East US > **Monitoring** tab >
  Log Analytics workspace `log-microservices` > Create.

**Managed Eureka Java component**
- Container Apps Environment `aca-env-microservices` > **Services** >
  **Java component** > **Configure** > type **Eureka Server for Spring** >
  name `eureka-component` > Configure. (Scaling is fixed at 1.)

**PostgreSQL Flexible Server**
- Create a resource > Azure Database for PostgreSQL flexible server.
- Subscription, resource group `rg-microservices-prod`.
- Server name `psql-microservices-<unique>`.
- Region East US, PostgreSQL version 16.
- Workload type **Development**; compute **Burstable**, size **Standard_B1ms**;
  storage 32 GiB.
- Admin username `pgadmin`, password (your generated password).
- Networking: **Public access**; allow public access from Azure services
  (`0.0.0.0`).
- Review + create.
- After creation: Databases > Add `userdb`, `orderdb`, `batchdb`.

**Container Apps**
For each app (gateway/user/order/batch):
- Create a resource > Container App > name, resource group, region.
- Container Apps Environment `aca-env-microservices`.
- **Container** tab: image `ghcr.io/<owner>/<repo>/<service>:latest`;
  CPU/memory 0.5 / 1.0 Gi.
- **Ingress** tab: enabled; gateway **Accept traffic from anywhere** (external),
  target port 8080; user/order/batch **Limited to Container Apps Environment**
  (internal), target ports 8081/8082/8083.
- **Scale** tab: min 0, max 3 (batch max 2).
- **Registry**: ghcr.io, username your GitHub username, password the GHCR token.
- **Environment variables** (user/order/batch):
  `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`,
  `SPRING_DATASOURCE_PASSWORD` (as a secret reference).
- **Services / bindings**: bind each app to `eureka-component`.

---

## 8. What each value is and where it goes

| Value | Where to get it | Command | Where to put it |
|---|---|---|---|
| Subscription id | Azure | `az account show --query id -o tsv` | GitHub secret `AZURE_SUBSCRIPTION_ID`; script scope |
| Tenant id | Azure | `az account show --query tenantId -o tsv` | GitHub secret `AZURE_TENANT_ID` |
| Client id (`appId`) | `az ad sp create-for-rbac` output | see section 4 | GitHub secret `AZURE_CLIENT_ID` |
| DB password | generate | `openssl rand -base64 32 \| tr -dc 'A-Za-z0-9' \| head -c 24` | script `DB_PASSWORD`; stored by script as Container App secret `db-password` |
| DB admin user | script constant | `pgadmin` | script `DB_ADMIN` |
| DB host | Azure | `az postgres flexible-server show -g rg-microservices-prod -n <server> --query fullyQualifiedDomainName -o tsv` | script computes it; env `SPRING_DATASOURCE_URL` |
| GHCR namespace | repository | `echo "$GITHUB_REPO" \| tr '[:upper:]' '[:lower:]'` | image names; script lowercases it |
| GHCR token | GitHub PAT | UI: Settings > Developer settings > PAT (classic) > `read:packages` | script `GITHUB_TOKEN` (shell only) |
| GitHub actor | your username | `gh api user --jq .login` | script `GITHUB_ACTOR` |
| Gateway FQDN | Azure after deploy | `az containerapp show --name gateway-service ...` | smoke-test URL |

---

## 9. Deploy through GitHub Actions

### 9.1 Check secrets

Repository > Settings > Secrets and variables > Actions > **Secrets**:
`AZURE_CLIENT_ID`, `AZURE_TENANT_ID`, `AZURE_SUBSCRIPTION_ID`.

No `AZURE_CLIENT_SECRET` is used.

### 9.2 Trigger

```bash
git push origin main
# or
gh workflow run "Deploy Backend to Azure Container Apps"
gh run list --workflow "Deploy Backend to Azure Container Apps" --limit 3
RUN_ID=$(gh run list --workflow "Deploy Backend to Azure Container Apps" --limit 1 \
  --json databaseId --jq '.[0].databaseId')
gh run watch "$RUN_ID"
gh run view "$RUN_ID" --log
```

Jobs:
1. `test`: `./mvnw -B clean verify` (33 tests).
2. `build-and-push`: builds/pushes gateway, user, order, batch to GHCR.
3. `deploy`:
   - `azure/login@v2` with OIDC
   - installs/updates the preview `containerapp` extension
   - verifies `gateway-service` exists (otherwise tells you to run
     `azure/deploy-azure.sh`)
   - `az containerapp update --image ...` for the four services, which preserves
     ingress, ports, env vars, Eureka binding, and registry credentials
   - prints the gateway FQDN

---

## 10. Verify

```bash
GATEWAY=$(az containerapp show --name gateway-service \
  --resource-group rg-microservices-prod \
  --query properties.configuration.ingress.fqdn -o tsv)
echo "https://${GATEWAY}"

curl -s "https://${GATEWAY}/actuator/health"
./scripts/smoke-test.sh "https://${GATEWAY}"
```

Expected:

```
PASSED: 14   FAILED: 0
```

The three direct-port checks (`https://<gateway-fqdn>:8081-8083`) show `[SKIP]`
because only the gateway has external ingress. That is correct.

Inspect apps and revisions:

```bash
az containerapp list --resource-group rg-microservices-prod \
  --query '[].{name:name,fqdn:properties.configuration.ingress.fqdn,min:properties.template.scale.minReplicas,max:properties.template.scale.maxReplicas}' -o table

az containerapp revision list --name gateway-service \
  --resource-group rg-microservices-prod -o table
```

Logs:

```bash
az containerapp logs show --name gateway-service \
  --resource-group rg-microservices-prod --follow
az containerapp logs show --name batch-service \
  --resource-group rg-microservices-prod --tail 100
```

Exec into an app (useful when a revision is unhealthy):

```bash
az containerapp exec --name user-service \
  --resource-group rg-microservices-prod --command "/bin/sh"
```

Check the database from your laptop (requires your client IP in the firewall):

```bash
PG=$(az postgres flexible-server list --resource-group rg-microservices-prod \
  --query '[0].fullyQualifiedDomainName' -o tsv)
psql "host=${PG} port=5432 dbname=batchdb user=pgadmin sslmode=require" \
  -c "SELECT count(*) FROM customer_staging;"
```

To allow your IP:

```bash
MYIP=$(curl -s https://ifconfig.me)
az postgres flexible-server firewall-rule create \
  --resource-group rg-microservices-prod --name "$(az postgres flexible-server list -g rg-microservices-prod --query '[0].name' -o tsv)" \
  --rule-name allow-my-ip --start-ip-address "$MYIP" --end-ip-address "$MYIP"
```

---

## 11. Troubleshooting

| Symptom | Cause | Fix |
|---|---|---|
| `AADSTS70021: No matching federated identity record found` | federated `subject` does not match | Use the exact `sub` from the error; immutable format for new repos |
| `az containerapp update` says app not found | infra not created | Run `azure/deploy-azure.sh` first |
| `unrecognized arguments: --scale-rule-http-concurrency` | old workflow used `az containerapp up` flags | This repo now uses `az containerapp update`; pull the latest workflow |
| Revision fails: image pull | GHCR private and wrong registry creds | Re-run the script with a valid `read:packages` token |
| Revision fails: DB connection | wrong `SPRING_DATASOURCE_URL` or secret | Check Container App env vars and the `db-password` secret |
| Services never register in Eureka | app not bound | `az containerapp update --name <app> -g rg-microservices-prod --bind eureka-component` |
| Batch import 202 but no rows | CSV missing | The image now bakes `/app/data/imports/customers.csv`; rebuild the image and roll it |
| 14 not 17 smoke passes | internal ports not exposed | expected in Azure |
| Cost higher than expected | Eureka always-on / apps not scaled to zero | delete the resource group when done |

---

## 12. Cleanup

```bash
az group delete --name rg-microservices-prod --yes --no-wait
az ad app federated-credential list --id "$AZURE_CLIENT_ID" -o table
# optional: delete the app registration/service principal
az ad app delete --id "$AZURE_CLIENT_ID"
```

Deleting the resource group deletes Container Apps, the environment, Eureka,
PostgreSQL, and the Log Analytics workspace.

---

## 13. Demo checklist

1. Show the Azure budget and MFA.
2. Show the app registration's federated credential and the three GitHub secrets.
3. Show the GHCR packages (private) and the `read:packages` token.
4. Run `azure/deploy-azure.sh` and show the created resources.
5. Trigger the workflow: 33 tests, four images pushed, four apps updated.
6. `az containerapp list` with ports/ingress.
7. `./scripts/smoke-test.sh https://<gateway-fqdn>` → `PASSED: 14 FAILED: 0`.
8. Show Eureka component and that all four apps are bound.
9. `az group delete` and show the budget stops growing.
