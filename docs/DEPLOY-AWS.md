# Deploy to AWS (EC2 + Docker Compose + SSM + GitHub OIDC)

This guide is self-contained and assumes you start with no AWS account. It covers
registration, IAM, OIDC, EC2, credentials, image build, GitHub secrets, deploy,
and verification. Nothing is skipped and there are no "see the other guide"
references.

**Architecture:** one EC2 instance runs `docker-compose.aws.yml`. That starts six
containers: PostgreSQL plus discovery (8761), gateway (8080), user (8081),
order (8082), batch (8083). GitHub Actions authenticates to AWS with OIDC (no
stored AWS keys), sends an SSM command, and the instance pulls the code, builds
the jars, and runs Compose.

**Free-tier honesty:** the free tier covers `t2.micro`/`t3.micro` (1 GB RAM).
Five JVMs plus PostgreSQL do not fit in 1 GB. Use `t3.medium` (4 GB, paid). The
12-month free tier does **not** make this stack free. Set a billing budget.

**Verification status:** the workflow file and the Compose stack were verified
locally (`actionlint`, real Compose run). The AWS CLI commands below follow the
current AWS syntax but were **not executed here** because this environment has
no AWS CLI or AWS account. Console labels can change over time; the CLI commands
are the authoritative equivalent.

---

## 1. Files you will touch

| File | Where it lives | What it contains |
|---|---|---|
| `.github/workflows/deploy-aws.yml` | repository | CI + OIDC + SSM deploy |
| `docker-compose.aws.yml` | repository | six-container stack |
| `scripts/smoke-test.sh` | repository | end-to-end verification |
| `.env.aws` | **only on the EC2 instance** (`/opt/spring-microservices-lab/.env.aws`) | `DB_USER`, `DB_PASSWORD` |
| GitHub repository variable | GitHub UI | `AWS_DEPLOY_ROLE_ARN`, optional `AWS_REGION` |

`.env.aws` is gitignored. Never commit it.

---

## 2. Register an AWS account

1. Open https://portal.aws.amazon.com/billing/signup
2. **Root user email address**: an email you control.
3. **AWS account name**: for example `microservices-lab`.
4. Verify the email with the code AWS sends.
5. **Root password**: strong password.
6. **Contact information**: account type **Personal**, full name, phone, country,
   address.
7. **Billing information**: card number, expiration, CVV, cardholder name.
   AWS charges a temporary $1 authorization (refunded).
8. **Identity verification**: phone number, SMS or voice code.
9. **Support plan**: choose **Basic support - Free**.
10. Sign in to the console: https://console.aws.amazon.com

Immediately:
- **Root account MFA**: top-right account menu > Security credentials >
  Multi-factor authentication (MFA) > Assign MFA device > Authenticator app >
  scan QR > enter two codes.
- **Billing budget**: Billing and Cost Management > Budgets > Create budget >
  Use a template > Monthly cost budget > set e.g. $10 > email.
- **Region**: top-right region selector > choose one region (for example
  `us-east-1`) and use it for everything.

**Do not use the root user for daily work.**

---

## 3. Create an IAM admin user and access key

Console path:

1. IAM > Users > **Create user**.
2. **User name**: `admin`.
3. Check **Provide user access to the AWS Management Console**.
4. Select **I want to create an IAM user**.
5. **Console password**: choose **Custom password**, enter one, uncheck
   **Users must create a new password at next sign-in** (or keep it checked if
   you prefer).
6. Next > **Attach policies directly** > search `AdministratorAccess` > check it.
7. Create user.
8. Open the user > **Security credentials** tab > **Access keys** >
   **Create access key**.
9. Use case: **Command Line Interface (CLI)** > check the confirmation >
   Next > Create access key.
10. Download the `.csv` or copy **Access key ID** and **Secret access key** now.
    The secret is shown once.

Sign out of root, sign in as `admin`, and add MFA to `admin` too.

Install the CLI:

```bash
# macOS
brew install awscli
# Ubuntu/Debian
sudo apt-get update && sudo apt-get install -y awscli
# or
pipx install awscli
```

Configure it with the values from step 10:

```bash
aws configure
# AWS Access Key ID [None]: AKIA...
# AWS Secret Access Key [None]: ...
# Default region name [None]: us-east-1
# Default output format [None]: json

aws sts get-caller-identity
```

`get-caller-identity` prints `Account`, `UserId`, `Arn`. Save the account id:

```bash
export ACCOUNT_ID=$(aws sts get-caller-identity --query Account --output text)
echo "$ACCOUNT_ID"
```

---

## 4. Generate the database password

Do this once and keep it. Use only letters/digits so it is safe in shell/JDBC:

```bash
export DB_PASSWORD=$(openssl rand -base64 32 | tr -dc 'A-Za-z0-9' | head -c 24)
echo "$DB_PASSWORD"
```

You will put this exact value into `/opt/spring-microservices-lab/.env.aws` on
the EC2 instance. Do not put it in GitHub anywhere.

---

## 5. GitHub repository and CLI

1. Register at https://github.com/signup and verify the email.
2. Create an empty repository at https://github.com/new named
   `spring-microservices-lab`. Do not initialize it with a README.
3. Push the project:

```bash
cd spring-microservices-lab
git init
git add .
git commit -m "initial commit"
git remote add origin https://github.com/<OWNER>/<REPO>.git
git branch -M main
git push -u origin main
```

4. Install the GitHub CLI:

```bash
brew install gh                 # macOS
# Ubuntu: sudo apt-get install -y gh
gh auth login                   # GitHub.com -> HTTPS -> browser
gh auth status
```

The workflows deploy on push to `main` or manually via `workflow_dispatch`.

---

## 6. Create the GitHub OIDC provider in AWS

Preferred: use the AWS Console because it retrieves the thumbprint automatically.

1. IAM > **Identity providers** > **Add provider**.
2. **Provider type**: OpenID Connect.
3. **Provider URL**: `https://token.actions.githubusercontent.com`
   (click **Get thumbprint**).
4. **Audience**: `sts.amazonaws.com`.
5. **Add provider**.

CLI equivalent (the thumbprint below is the commonly published GitHub thumbprint;
if AWS rejects it, use the value the console shows):

```bash
aws iam create-open-id-connect-provider \
  --url https://token.actions.githubusercontent.com \
  --client-id-list sts.amazonaws.com \
  --thumbprint-list 6938fd4d98bab03faadb97b34396831e3780aea1
```

### 6.1 Trust policy (note the two subject formats)

Create `trust.json`. Replace `<ACCOUNT_ID>`, `<OWNER>`, `<REPO>`.

Classic repositories (created before July 15, 2026 and not opted in to immutable
subject claims):

```json
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Effect": "Allow",
      "Principal": {
        "Federated": "arn:aws:iam::<ACCOUNT_ID>:oidc-provider/token.actions.githubusercontent.com"
      },
      "Action": "sts:AssumeRoleWithWebIdentity",
      "Condition": {
        "StringEquals": {
          "token.actions.githubusercontent.com:aud": "sts.amazonaws.com",
          "token.actions.githubusercontent.com:sub": "repo:<OWNER>/<REPO>:ref:refs/heads/main"
        }
      }
    }
  ]
}
```

Repositories created after July 15, 2026 (immutable subject claims) use IDs in the
subject. Get the IDs:

```bash
gh api repos/<OWNER>/<REPO> --jq '{owner_id: .owner.id, repo_id: .id}'
```

Then the subject looks like:

```
repo:<OWNER>@<OWNER_ID>/<REPO>@<REPO_ID>:ref:refs/heads/main
```

Put that exact string into `token.actions.githubusercontent.com:sub`.

If you are unsure which format your repository uses, run the workflow once and
read the `configure-aws-credentials` error; it prints the actual `sub` claim that
was sent. Then use that exact value. This is safer than guessing.

Create the role:

```bash
aws iam create-role \
  --role-name GitHubActionsDeployRole \
  --assume-role-policy-document file://trust.json
```

### 6.2 Permissions policy for the deploy role

The workflow uses `ssm:SendCommand`, `ssm:ListCommandInvocations`, and
`ssm:GetCommandInvocation`.

```bash
cat > ssm-policy.json <<'EOF'
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Effect": "Allow",
      "Action": [
        "ssm:SendCommand",
        "ssm:ListCommandInvocations",
        "ssm:GetCommandInvocation"
      ],
      "Resource": "*"
    }
  ]
}
EOF

aws iam put-role-policy \
  --role-name GitHubActionsDeployRole \
  --policy-name DeployViaSsm \
  --policy-document file://ssm-policy.json
```

Store the role ARN as a **GitHub repository variable** (not a secret; ARNs are not
sensitive):

```bash
gh variable set AWS_DEPLOY_ROLE_ARN \
  --body "arn:aws:iam::${ACCOUNT_ID}:role/GitHubActionsDeployRole"
gh variable set AWS_REGION --body "us-east-1"
```

GitHub UI equivalent:
- Repository > **Settings** > **Secrets and variables** > **Actions**.
- Open the **Variables** tab > **New repository variable**.
- Name: `AWS_DEPLOY_ROLE_ARN`; Value: the ARN above. Add.
- New repository variable: Name `AWS_REGION`; Value `us-east-1`. Add.

Console equivalent for the role:
- IAM > Roles > **Create role** > **Web identity**.
- Identity provider: `token.actions.githubusercontent.com`.
- Audience: `sts.amazonaws.com`.
- GitHub organization/repository/branch fields if shown; otherwise create the role
  and edit the trust policy with the JSON above.
- Next > create the role named `GitHubActionsDeployRole` > add the SSM inline
  policy above.

---

## 7. Create the EC2 instance role and instance profile

The instance needs SSM so GitHub can run commands without SSH.

1. IAM > Roles > **Create role**.
2. **Trusted entity type**: AWS service.
3. **Use case**: EC2.
4. Next > attach policy: `AmazonSSMManagedInstanceCore`.
5. Role name: `EC2SSMRole` > Create role.

The instance profile is created automatically with the role and has the same name.

CLI equivalent:

```bash
aws iam create-role --role-name EC2SSMRole \
  --assume-role-policy-document '{
    "Version":"2012-10-17",
    "Statement":[{"Effect":"Allow","Principal":{"Service":"ec2.amazonaws.com"},"Action":"sts:AssumeRole"}]
  }'

aws iam attach-role-policy --role-name EC2SSMRole \
  --policy-arn arn:aws:iam::aws:policy/AmazonSSMManagedInstanceCore

aws iam create-instance-profile --instance-profile-name EC2SSMRole
aws iam add-role-to-instance-profile \
  --instance-profile-name EC2SSMRole --role-name EC2SSMRole
```

---

## 8. Launch the EC2 instance

### 8.1 Console fields (full)

EC2 > **Instances** > **Launch an instance**:

- **Name**: `microservices`
- **Application and OS Images**: **Amazon Linux** > **Amazon Linux 2023 AMI**
  (x86_64)
- **Instance type**: `t3.medium` (4 GB). `t3.small` is the minimum; `t3.micro`
  will run out of memory.
- **Key pair**: **Create new key pair** > name `microservices-key` > RSA >
  `.pem` > Create. Keep the downloaded file; or choose **Proceed without a key
  pair** if you only use SSM.
- **Network settings** > **Edit**:
  - VPC: default
  - Subnet: a **public** subnet (Auto-assign public IP enabled)
  - **Auto-assign public IP**: Enable
  - **Firewall (security groups)**: **Create security group**
    - Name: `microservices-sg`
    - Description: `microservices lab`
    - Inbound rule 1: SSH, TCP, port `22`, source **My IP**
    - Inbound rule 2: Custom TCP, port `8080`, source **My IP** (or
      `0.0.0.0/0` if you want a public demo)
    - Outbound: leave default (all traffic)
- **Configure storage**: 20 GiB gp3 (the default 8 GiB is tight for five images).
- **Advanced details**:
  - **IAM instance profile**: `EC2SSMRole`
  - Leave the rest default.
- **Tags**: Add tag `Role` = `microservices-backend` (exact key/value; the
  workflow targets this tag).
- **Launch instance**.
- Wait until **Instance state** = Running and **Status check** = 2/2 passed.
- Copy the **Public IPv4 address**.

The instance needs outbound internet to reach Maven Central and Docker Hub. The
default public subnet plus internet gateway provides that. A private subnet
requires a NAT gateway.

### 8.2 CLI equivalent

If you prefer the CLI, fill in your default VPC/subnet IDs:

```bash
VPC_ID=$(aws ec2 describe-vpcs --filters Name=isDefault,Values=true --query 'Vpcs[0].VpcId' --output text)
SUBNET_ID=$(aws ec2 describe-subnets --filters Name=vpc-id,Values="$VPC_ID" --query 'Subnets[0].SubnetId' --output text)

SG_ID=$(aws ec2 create-security-group \
  --group-name microservices-sg --description "microservices lab" \
  --vpc-id "$VPC_ID" --query GroupId --output text)

aws ec2 authorize-security-group-ingress --group-id "$SG_ID" \
  --protocol tcp --port 22 --cidr "$(curl -s https://checkip.amazonaws.com)/32"
aws ec2 authorize-security-group-ingress --group-id "$SG_ID" \
  --protocol tcp --port 8080 --cidr 0.0.0.0/0

AMI_ID=$(aws ec2 describe-images --owners amazon \
  --filters "Name=name,Values=al2023-ami-2023.*-x86_64" "Name=state,Values=available" \
  --query 'sort_by(Images,&CreationDate)[-1].ImageId' --output text)

aws ec2 run-instances \
  --image-id "$AMI_ID" \
  --instance-type t3.medium \
  --iam-instance-profile Name=EC2SSMRole \
  --security-group-ids "$SG_ID" \
  --subnet-id "$SUBNET_ID" \
  --block-device-mappings 'DeviceName=/dev/xvda,Ebs={VolumeSize=20,VolumeType=gp3}' \
  --tag-specifications 'ResourceType=instance,Tags=[{Key=Name,Value=microservices},{Key=Role,Value=microservices-backend}]'
```

Get the instance id and public IP:

```bash
INSTANCE_ID=$(aws ec2 describe-instances \
  --filters "Name=tag:Role,Values=microservices-backend" "Name=instance-state-name,Values=running" \
  --query 'Reservations[0].Instances[0].InstanceId' --output text)
PUBLIC_IP=$(aws ec2 describe-instances --instance-ids "$INSTANCE_ID" \
  --query 'Reservations[0].Instances[0].PublicIpAddress' --output text)
echo "$INSTANCE_ID $PUBLIC_IP"
```

---

## 9. Bootstrap the instance

### 9.1 Connect

Option A — SSH (if you created a key pair):

```bash
chmod 400 ~/Downloads/microservices-key.pem
ssh -i ~/Downloads/microservices-key.pem ec2-user@"$PUBLIC_IP"
```

Option B — SSM Session Manager (no inbound SSH needed; the instance role provides
SSM):

```bash
aws ssm start-session --target "$INSTANCE_ID"
sudo su - ec2-user
```

### 9.2 Install packages

Run on the instance:

```bash
sudo dnf update -y
sudo dnf install -y docker git unzip java-21-amazon-corretto-devel
sudo systemctl enable --now docker
sudo usermod -aG docker ec2-user

sudo mkdir -p /usr/libexec/docker/cli-plugins
sudo curl -SL https://github.com/docker/compose/releases/latest/download/docker-compose-linux-x86_64 \
  -o /usr/libexec/docker/cli-plugins/docker-compose
sudo chmod +x /usr/libexec/docker/cli-plugins/docker-compose

docker --version
docker compose version
java -version          # must be 21
```

Log out and back in (or `newgrp docker`) so `ec2-user` can use Docker without sudo.

### 9.3 Clone the repository

```bash
sudo mkdir -p /opt/spring-microservices-lab
sudo chown ec2-user:ec2-user /opt/spring-microservices-lab
git clone https://github.com/<OWNER>/<REPO>.git /opt/spring-microservices-lab
cd /opt/spring-microservices-lab
```

GitHub OIDC (used by Actions) does not give the instance Git credentials. If the
repository is **private**, clone with a read-only deploy key or a PAT, for
example:

```bash
git clone https://x-access-token:<PAT_WITH_CONTENTS_READ>@github.com/<OWNER>/<REPO>.git \
  /opt/spring-microservices-lab
```

For a public repository the plain HTTPS URL works.

### 9.4 Create `.env.aws`

```bash
cat > /opt/spring-microservices-lab/.env.aws <<EOF
DB_USER=postgres
DB_PASSWORD=${DB_PASSWORD}
EOF
chmod 600 /opt/spring-microservices-lab/.env.aws
```

If you lost the shell variable, paste the password you generated in section 4.
The file must be at this exact path because the workflow runs from
`/opt/spring-microservices-lab`.

---

## 10. Build the images

### 10.1 What GitHub Actions does

`.github/workflows/deploy-aws.yml` does **not** pull images from a registry. On
the EC2 instance it runs:

```bash
./mvnw -B clean package -DskipTests
docker compose --env-file .env.aws -f docker-compose.aws.yml up -d --build
```

Each service Dockerfile copies `target/*.jar`. `target/` is gitignored, so the
Maven build above is mandatory. The workflow installs JDK 21 and `unzip` first.

### 10.2 Manual image build (same result, no GitHub)

On the instance:

```bash
cd /opt/spring-microservices-lab
export JAVA_HOME=/usr/lib/jvm/java-21-amazon-corretto
./mvnw -B clean package -DskipTests

for s in discovery-service gateway-service user-service order-service batch-service; do
  docker build -t "microservices/${s}:latest" "./${s}"
done
```

You do **not** need to push these images anywhere for AWS. They are built and
used on the same instance.

### 10.3 Manual start (no GitHub)

```bash
cd /opt/spring-microservices-lab
docker compose --env-file .env.aws -f docker-compose.aws.yml up -d --build
docker compose --env-file .env.aws -f docker-compose.aws.yml ps
```

Expected: `ms-postgres` healthy, five services Up.

---

## 11. Deploy through GitHub Actions

### 11.1 Check the GitHub configuration

Repository > **Settings** > **Secrets and variables** > **Actions** >
**Variables** tab must contain:

| Name | Value |
|---|---|
| `AWS_DEPLOY_ROLE_ARN` | `arn:aws:iam::<ACCOUNT_ID>:role/GitHubActionsDeployRole` |
| `AWS_REGION` | e.g. `us-east-1` |

No AWS secret key is stored in GitHub.

### 11.2 Trigger

```bash
git push origin main
# or
gh workflow run "Deploy Backend to AWS EC2"
gh run list --workflow "Deploy Backend to AWS EC2" --limit 3
RUN_ID=$(gh run list --workflow "Deploy Backend to AWS EC2" --limit 1 \
  --json databaseId --jq '.[0].databaseId')
gh run watch "$RUN_ID"
gh run view "$RUN_ID" --log
```

The job sequence:
1. `test` job: JDK 21, `./mvnw -B clean verify` (33 tests). Deployment stops if
   this fails.
2. `deploy` job: assumes `AWS_DEPLOY_ROLE_ARN` via OIDC.
3. Sends an SSM command to the instance tagged `Role=microservices-backend`:
   - `git reset --hard origin/main`
   - verifies `.env.aws` exists
   - installs JDK 21/unzip
   - builds the jars
   - `docker compose --env-file .env.aws -f docker-compose.aws.yml up -d --build`
4. Waits for the SSM command and **fails the workflow** if the remote command
   fails, printing remote stdout and stderr.

If the role is not configured, the job fails at
`configure-aws-credentials` and prints the actual OIDC `sub` claim. Use that value
in the trust policy (section 6.1).

---

## 12. Verify

From your laptop:

```bash
PUBLIC_IP=$(aws ec2 describe-instances \
  --filters "Name=tag:Role,Values=microservices-backend" "Name=instance-state-name,Values=running" \
  --query 'Reservations[0].Instances[0].PublicIpAddress' --output text)

curl -s "http://${PUBLIC_IP}:8080/actuator/health"
./scripts/smoke-test.sh "http://${PUBLIC_IP}:8080"
```

Expected:

```
PASSED: 17   FAILED: 0
```

All six containers publish their ports in `docker-compose.aws.yml`, so the three
direct-port checks pass when security-group rules allow 8081-8083. If you only
opened 8080, they show `[SKIP]` and you get `PASSED: 14`.

On the instance:

```bash
cd /opt/spring-microservices-lab
docker compose --env-file .env.aws -f docker-compose.aws.yml ps
docker compose --env-file .env.aws -f docker-compose.aws.yml logs --tail=100 gateway-service

docker exec ms-postgres psql -U postgres -d batchdb \
  -c "SELECT count(*) FROM customer_staging;"
docker exec ms-postgres psql -U postgres -d batchdb \
  -c "SELECT job_execution_id,status,exit_code FROM batch_job_execution ORDER BY job_execution_id DESC LIMIT 5;"
```

Expected: 7 staging rows after the smoke test, executions `COMPLETED`.

---

## 13. Credential and value replacement matrix

| Value | Example / format | Where to get it | Command to get it | Where to put it |
|---|---|---|---|---|
| AWS access key id | `AKIA...` | IAM > Users > admin > Security credentials > Access keys | created in section 3 | `aws configure` |
| AWS secret access key | 40 chars | same screen, shown once | created in section 3 | `aws configure` |
| AWS account id | 12 digits | STS | `aws sts get-caller-identity --query Account --output text` | trust policy and `AWS_DEPLOY_ROLE_ARN` |
| OIDC provider ARN | `arn:aws:iam::<id>:oidc-provider/token.actions.githubusercontent.com` | IAM > Identity providers | `aws iam list-open-id-connect-providers` | trust policy |
| Deploy role ARN | `arn:aws:iam::<id>:role/GitHubActionsDeployRole` | IAM > Roles | `aws iam get-role --role-name GitHubActionsDeployRole --query Role.Arn --output text` | GitHub variable `AWS_DEPLOY_ROLE_ARN` |
| GitHub owner/repo | `OWNER/REPO` | the repository URL | `git remote get-url origin` | trust policy `sub`, clone URL |
| OIDC subject (immutable) | `repo:OWNER@id/REPO@id:ref:refs/heads/main` | GitHub API | `gh api repos/OWNER/REPO --jq '{owner_id:.owner.id,repo_id:.id}'` | trust policy `sub` |
| DB user | `postgres` | your choice | literal | `.env.aws` `DB_USER` |
| DB password | 24 alphanumeric chars | generate | `openssl rand -base64 32 \| tr -dc 'A-Za-z0-9' \| head -c 24` | `.env.aws` `DB_PASSWORD` |
| EC2 public IP | `203.0.113.10` | EC2 console or CLI | `aws ec2 describe-instances ... PublicIpAddress` | SSH/curl/smoke test |
| EC2 instance id | `i-...` | EC2 console or CLI | `aws ec2 describe-instances ... InstanceId` | SSM session |
| Instance profile | `EC2SSMRole` | IAM > Roles | `aws iam get-instance-profile --instance-profile-name EC2SSMRole` | EC2 Advanced details |
| EC2 tag | `Role=microservices-backend` | you add it | `aws ec2 create-tags --resources <id> --tags Key=Role,Value=microservices-backend` | EC2 Tags |

GitHub UI exact path for the two variables:
**Repository > Settings > Secrets and variables > Actions > Variables tab >
New repository variable**.

---

## 14. Cost and cleanup

Stop billing when finished:

```bash
# terminate the instance
aws ec2 terminate-instances --instance-ids "$INSTANCE_ID"

# optional: delete the security group after the instance is gone
aws ec2 delete-security-group --group-id "$SG_ID"

# optional: delete the IAM role/policy/profile
aws iam remove-role-from-instance-profile --instance-profile-name EC2SSMRole --role-name EC2SSMRole
aws iam delete-instance-profile --instance-profile-name EC2SSMRole
aws iam detach-role-policy --role-name EC2SSMRole --policy-arn arn:aws:iam::aws:policy/AmazonSSMManagedInstanceCore
aws iam delete-role --role-name EC2SSMRole
```

Keep the OIDC provider and `GitHubActionsDeployRole` if you will deploy again.

---

## 15. Troubleshooting

| Symptom | Cause | Fix |
|---|---|---|
| `Not authorized to perform sts:AssumeRoleWithWebIdentity` | trust `sub` does not match | Read the actual `sub` in the action error; use the immutable format if your repo uses it |
| `Credentials could not be loaded` | missing `id-token: write` or role ARN variable | Check workflow permissions and `AWS_DEPLOY_ROLE_ARN` |
| SSM: "no instances" | instance not tagged or SSM agent not online | Tag `Role=microservices-backend`; check Systems Manager > Fleet Manager |
| SSM command fails with `dubious ownership` | root git in an `ec2-user` checkout | Workflow already adds `safe.directory`; verify the path |
| `no source files were specified` | jars missing | Workflow builds with Maven; check the Maven step in remote stdout |
| `DB_PASSWORD is required` | `.env.aws` missing/empty | Create `/opt/spring-microservices-lab/.env.aws` |
| Postgres exits: "superuser password is not specified" | empty password | Put a non-empty `DB_PASSWORD` |
| Port 8080 unreachable | security group | Allow inbound TCP 8080 from your IP |
| Instance cannot reach Maven/Docker Hub | private subnet without NAT | Use a public subnet with internet gateway, or add NAT |
| OOM / containers killed | t3.micro/t3.small | Use t3.medium or larger |
| `exec format error` on ARM | images built for arm64 | AWS workflow builds on the x86_64 instance; do not load arm64 images |

---

## 16. Demo checklist

1. Show the AWS budget and MFA.
2. Show IAM > Identity providers > GitHub OIDC.
3. Show the role trust policy and `AWS_DEPLOY_ROLE_ARN` GitHub variable.
4. Show the EC2 instance Running, tag `Role=microservices-backend`, profile
   `EC2SSMRole`.
5. Trigger the workflow and show the test job (33 tests) and SSM command output.
6. `docker compose ... ps` on the instance: six containers.
7. `./scripts/smoke-test.sh http://<PUBLIC_IP>:8080` → `PASSED: 17 FAILED: 0`
   (or 14 if only 8080 is open).
8. Show 7 staging rows and `COMPLETED` job executions.
9. Terminate the instance and show the budget.
