# Deploy to Oracle Cloud (Always Free Ampere A1 + Docker Compose)

This guide is self-contained and assumes you start with no Oracle Cloud account.
It covers registration, networking, the Ampere VM, SSH, credentials, ARM64 image
builds, GitHub secrets, deploy, and verification.

**Architecture:** one Always Free Ampere A1 (ARM64) VM runs
`docker-compose.oracle.yml`: PostgreSQL plus discovery (8761), gateway (8080),
user (8081), order (8082), batch (8083). GitHub Actions builds linux/arm64 images,
pushes them to GHCR, then SSHes into the VM and runs Compose.

**Free-tier honesty:** the Always Free Ampere A1 allowance (up to 4 OCPU / 24 GB
total) is genuinely enough for this stack and does not expire. The 200 GB block
volume total is also free. This is the only cloud target in this repository that
can run the full stack indefinitely for free.

**Architecture matters:** the Ampere VM is `linux/arm64`. Images built on a normal
x86_64 GitHub runner fail with `exec format error` unless they are built for
`linux/arm64`. The workflow in this repository does exactly that.

**Verification status:** the workflow and Compose file were verified locally
(`actionlint`, real Compose run, ARM64 build settings inspected). The Oracle
console steps and OCI-specific commands were **not executed here** because this
environment has no Oracle Cloud account. Console labels can change; the field
names are described so you can find them in the current console.

---

## 1. Files you will touch

| File / item | Location | What it contains |
|---|---|---|
| `.github/workflows/deploy-oracle.yml` | repository | tests + ARM64 build/push + SSH deploy |
| `docker-compose.oracle.yml` | repository | six-container stack; `image:` tags for GHCR |
| `scripts/smoke-test.sh` | repository | end-to-end verification |
| `.env.oracle` | **only on the VM** (`~/spring-microservices-lab/.env.oracle`) | `DB_USER`, `DB_PASSWORD` |
| GitHub secrets | GitHub UI | `ORACLE_VM_IP`, `ORACLE_SSH_KEY` |

`.env.oracle` is gitignored. Never commit it.

---

## 2. Register an Oracle Cloud account

1. Open https://signup.oraclecloud.com
2. **Country/Territory**: your country.
3. **First name**, **Last name**, **Email**.
4. **Password**.
5. **Cloud Account Name** (tenancy name): for example `microserviceslab`.
6. **Home Region**: choose the region closest to you. **This cannot be changed
   later.** Pick one where Ampere A1 capacity is usually available (for example
   `us-ashburn-1`, `eu-frankfurt-1`, `ap-mumbai-1`).
7. Verify your email address.
8. **Mobile number**: verify by SMS/call.
9. **Address**: country, street, city, state, postal code.
10. **Payment method**: card for identity verification (Always Free resources are
    not charged; a temporary authorization may appear).
11. Accept the terms and start.
12. Sign in to https://cloud.oracle.com

Create a budget alert: **Billing & Cost Management** > **Budgets** > **Create
Budget** > scope your compartment > amount (for example $1) > alert rule.

Enable MFA: avatar > **My profile** > **Security** > **Multi-factor
authentication** > **Enable**.

The Always Free resources live in your **root compartment** unless you create a
new compartment. The examples below use the root compartment.

### 2.1 GitHub account, CLI, and repository

The workflows need a GitHub repository.

1. Register at https://github.com/signup and verify the email.
2. Install the GitHub CLI:

```bash
brew install gh                 # macOS
# Ubuntu: sudo apt-get install -y gh
gh auth login                   # GitHub.com -> HTTPS -> browser
gh auth status
```

3. Create an empty repository at https://github.com/new named
   `spring-microservices-lab` (do not initialize it).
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

The image namespace and the VM clone URL use `<OWNER>/<REPO>`.

---

## 3. Create the VCN and networking

The simplest path is the VCN wizard.
The details you are looking for (Public Subnet CIDR, Private Subnet CIDR, and the DNS hostname option) are not on this specific screen. The page you are currently on is the **manual VCN creation form**, which only sets up the core VCN and its main IP address range.

In Oracle Cloud (OCI), the setup involves two main steps: creating the VCN first, and then creating the subnets. Here is how to find or configure the remaining details:

### 1. VCN CIDR Block (Already on your screen)
You have already completed this step in the screenshot. In the **"IPv4 CIDR Blocks"** section, you have entered **`10.0.0.0/16`**. Leave this as is.

### 2. Public Subnet CIDR & Private Subnet CIDR
These are not configured on the current page. You have two options to set these up:

- **Option A: Use the VCN Wizard (Recommended)**
  This is the easiest method because it creates the VCN, subnets, and internet gateway all at once. 
  - Click **Cancel** on the current page.
  - On the main Virtual Cloud Networks page, look for the button labeled **"Start VCN Wizard"**.
  - Choose **"Create VCN with Internet Connectivity"** and click **Start VCN Wizard**.
  - A new form will open where you can fill in the **Public Subnet CIDR Block** (`10.0.0.0/24`) and the **Private Subnet CIDR Block** (`10.0.1.0/24`) in their respective fields.

- **Option B: Create Subnets Manually (After creating the VCN)**
  If you click **Create VCN** at the bottom of your current screen, you will be taken to the VCN's details page.
  - On that page, look for the **"Subnets"** section under Resources and click **"Create Subnet"**.
  - Repeat this process twice to create your public subnet (`10.0.0.0/24`) and your private subnet (`10.0.1.0/24`).

### 3. Use DNS Hostnames in this VCN (Checked)
This setting is also not on your current screen; it is located in the **Advanced Options** or **DNS** section of the creation process.
- **If you use the VCN Wizard:** You will see an option labeled **"Use DNS Hostnames in this VCN"** directly on the configuration page—simply check the box.
- **If you create the VCN manually:** After you click "Create VCN" on your current screen, go to the VCN's details page, click **"Edit"** (or "Edit DNS"), and you should find the checkbox to enable DNS hostnames.

### Summary
To avoid missing any of these settings, I recommend clicking **Cancel** and using the **"Start VCN Wizard"** instead of the manual "Create VCN" button. The wizard is designed specifically to guide you through entering all these details (VCN CIDR, subnet CIDRs, and DNS options) in one single flow.

Let me know if you need help locating the VCN Wizard button or walking through the wizard steps!
Here is the easiest way to understand cloud networking terms. Let's imagine your new **VCN (Virtual Cloud Network)** as a giant, private **Island Resort**. 

Here is the story of your island:

### 1. The Big Pieces (The Island)
*   **VCN (Virtual Cloud Network):** The entire private island you just bought. No one can get on it unless you say so.
*   **CIDR Block (10.0.0.0/16):** The official postal code and street map for your island. It defines how many "houses" (IP addresses) can exist on the island.
*   **Subnets:** Neighborhoods on the island. The wizard created two for you:
    *   **Public Subnet (10.0.0.0/24):** The **Beachfront Tourist Area**. This is open to the public internet. Anyone can walk in from the ocean if the gates are open.
    *   **Private Subnet (10.0.1.0/24):** The **Staff Quarters & Safe Room**. This is hidden in the jungle. No one from the outside world can see or reach it.

### 2. The Topic: Ingress vs. Egress (The Doors)
*   **Ingress (Incoming Traffic):** Think of this as the **Front Door**. It is a set of rules deciding **who is allowed to come INTO your island or houses.** 
    *   *Example from your setup:* Your Security List says "Ingress from Port 22 is allowed." This means the guard will let in IT workers (SSH traffic) through the front door.
*   **Egress (Outgoing Traffic):** Think of this as the **Back Door**. It is a set of rules deciding **who or what is allowed to LEAVE your island.**
    *   *Example from your setup:* Your rules say "Egress to 0.0.0.0/0 (anywhere)." This means your staff is allowed to leave the island to go buy groceries in the outside world.

### 3. The Supporting Cast (How they work together)
*   **Security Lists:** These are the **Bouncers / Security Guards** standing at the doors. They hold a clipboard with the Ingress and Egress rules. If someone tries to enter, the bouncer checks the list. If they aren't on the list, they are kicked out. 
*   **Route Tables:** This is the **Island Map**. It has road signs pointing to bridges. 
    *   *Sign 1:* "Want to go to the outside internet? Take the bridge called Internet Gateway."
    *   *Sign 2:* "Want to go to the private staff area? Take this secret path called NAT Gateway."
*   **Gateways (The Bridges):**
    *   **Internet Gateway (IG):** The main, public bridge connecting your island to the rest of the world. Your **Public Subnet** uses this.
    *   **NAT Gateway:** A clever one-way secret tunnel. It lets people in the **Private Subnet** walk out to the public internet to download updates, but people on the internet CANNOT walk back in through the tunnel.
    *   **Service Gateway:** A private VIP tunnel that connects your island directly to the "Oracle Mall" (Oracle Services) without ever going on the public internet.

### 🏝️ The Real Story (Putting it together)
Imagine a tourist wants to visit your website (which lives on your **Public Subnet**). 
1. The tourist sails across the ocean and arrives at the **Internet Gateway** (the main bridge). 
2. They reach the front gate, where the **Security Bouncer (Security List)** looks at the **Ingress rules**. 
3. The bouncer says, "Yes, Port 80 (HTTP web traffic) is allowed. Come on in!"
4. The tourist explores the **Public Subnet** beachfront.

Meanwhile, in the **Private Subnet** (Staff Quarters):
1. The staff needs to download a security update from the internet. 
2. The **Route Table (Map)** tells them to use the **NAT Gateway**.
3. They walk through the secret tunnel to the outside, grab the update, and walk back inside. 
4. If a random hacker from the internet tries to follow them into the tunnel, the tunnel blocks them. The hacker can *never* reach the Private Subnet. 

**So, in short:**
*   **Ingress** = Rules for who can come IN.
*   **Egress** = Rules for who can go OUT.
*   **Security Lists** = The guards enforcing those rules.
*   **Route Tables** = The maps telling traffic where to drive.


1. Console menu > **Networking** > **Virtual Cloud Networks** >
   **Start VCN Wizard**.
2. **Create VCN with Internet Connectivity** > **Start VCN Wizard**.
3. **VCN name**: `microservices-vcn`.
4. **Compartment**: your compartment.
5. **VCN CIDR block**: `10.0.0.0/16`.
6. **Public subnet CIDR**: `10.0.0.0/24`.
7. **Private subnet CIDR**: `10.0.1.0/24`.
8. **Use DNS hostnames in this VCN**: checked.
9. Next > Create.

### 3.1 Open the ports in the VCN security list

1. Networking > Virtual Cloud Networks > `microservices-vcn` >
   **Security Lists** > **Default Security List for microservices-vcn**.
2. **Add Ingress Rules** for each row (leave egress default):
**Detailed answer:** **No, what you have in the screenshot is NOT enough.** You absolutely must do the steps listed in your text (Step 3.1) if you want your applications to work and for the smoke test to run.

Right now, your island resort has a massive problem: **The gates are locked to the outside world.** 

Here is the brutal truth: The default OCI Security List is a "lockdown" state. It only lets *you* (the IT admin) in through the SSH door (Port 22) so you can build the resort. It blocks everything else. No tourists (web traffic) can come in.

Here is the real-life story analogy to explain exactly what you need to do and why.

---

### 🏝️ The Story of the Resort Gates (Your Security List)

Imagine your VCN is the Island Resort. The **Security List** is the head bouncer at the front gate. 
Your current screenshot shows the bouncer has a list with only one rule: *"Let the IT worker in through Door 22 (SSH)."*

If you want the resort to actually function for guests, you need to add more doors to the bouncer's list (**Add Ingress Rules**). 

#### 1. Port 8080: The Main Reception Desk (Gateway)
*   **The Rule:** `0.0.0.0/0` to `TCP Port 8080`.
*   **The Analogy:** This is the **Main Lobby Front Door**. `0.0.0.0/0` means "The Entire World." You are telling the bouncer, "Let anyone from the outside world come to the Main Lobby (Port 8080) so they can check in."
*   **Why it matters:** This is your main web application (the "gateway"). If you don't open this, the smoke test will fail completely because the test can't even see the front door.

#### 2. Ports 8081, 8082, 8083: The Specialized Rooms (User, Order, Batch)
*   **The Rule:** `0.0.0.0/0` to `TCP Port 8081, 8082, 8083`.
*   **The Analogy:** 
    *   **8081 (User):** The Guest Registration Office.
    *   **8082 (Order):** The Room Service Desk.
    *   **8083 (Batch):** The Kitchen / Back-of-House Processing.
*   **Why it matters:** These are other microservices. If you don't open them, the main Reception (8080) might still work, but when a guest tries to order room service (8082), the door is locked and it fails.
*   **The "Optional" Part:** Your text says these are optional. That's because the "smoke test" (a quick check to see if the basic engine runs) mainly cares if the Main Reception (8080) is open. If you skip these, the test will say, *"14 things passed, 3 things skipped because the doors were locked."* That is a successful test, but the app is incomplete.

#### 3. The Warning: `0.0.0.0/0` vs. Your IP (`/32`)
*   **The Rule:** Change `0.0.0.0/0` to `Your IP /32` for ports 22, 8081, 8082, 8083.
*   **The Analogy:** `0.0.0.0/0` is the entire world. Do you want the Guest Registration Office (8081) open to literally anyone driving by the island? **No.** 
    *   Port 22 (IT Worker) open to the world means hackers in Russia or China can try to guess your password. 
    *   Ports 8081-8083 are internal microservices. The only person who should be able to access them directly is *you* (or your internal load balancer).
*   **Your IP /32** means: "Bouncer, only let *me* (my specific home/office IP address) through these doors. Everyone else, stay out." 
*   **Why 8080 stays public:** You leave 8080 as `0.0.0.0/0` because you want *customers* (the general public) to reach your main Gateway.

---

### 💡 The Detailed Summary

1.  **Will the current setup work?** No. It's just a blank island with locked gates.
2.  **What happens if you only open 8080?** The basic test will pass (14 passes, 3 skips). Your main webpage will load.
3.  **What happens if you follow the text exactly?** You will have all the doors open. The full smoke test will pass.
4.  **Are you safe?** If you use `0.0.0.0/0` for Port 22 and 8081-8083, you are building a very insecure demo. 

**What you MUST do right now:**
*   Stay on the screen in your screenshot (Ingress Rules).
*   Click **Add Ingress Rules**.
*   Add the rule for **Port 8080** with Source `0.0.0.0/0` (so the public can see your main app).
*   Add the rules for **8081, 8082, 8083**, but for the Source, **put your own IP address with `/32`** (so only you can test them).
*   Leave the Egress rules exactly as they are (they are already set to allow all outgoing traffic, which is what you want).

| Stateless | Source Type | Source CIDR | IP Protocol | Source Port Range | Destination Port Range | Description |
|---|---|---|---|---|---|---|
| No | CIDR | `0.0.0.0/0` | TCP | (blank) | `22` | SSH |
| No | CIDR | `0.0.0.0/0` | TCP | (blank) | `8080` | gateway |
| No | CIDR | `0.0.0.0/0` | TCP | (blank) | `8081` | user (optional) |
| No | CIDR | `0.0.0.0/0` | TCP | (blank) | `8082` | order (optional) |
| No | CIDR | `0.0.0.0/0` | TCP | (blank) | `8083` | batch (optional) |

For a safer demo, replace `0.0.0.0/0` with your own IP `/32` for ports 22, 8081,
8082, 8083 and keep 8080 public.

Opening only 8080 is enough for the main smoke test. If you skip 8081-8083, the
smoke test reports 14 passes and 3 `[SKIP]`, which is expected.

Your current ingress rules in the screenshot look correct for getting started; all the required ports (`22`, `8080`, `8081`, `8082`, `8083`) are added with the proper protocol.

### 🛡️ Is the Configuration Fine?
Yes, the **Ingress Rules** are set up correctly for testing. However, to follow the security best practice you mentioned earlier, you might want to **restrict access** to some of these ports. The current `0.0.0.0/0` means the entire internet can try to connect.

*   **Port 8080 (Gateway)**: It's generally acceptable to leave this open to `0.0.0.0/0` so anyone can access your main application.
*   **Ports 22, 8081, 8082, 8083**: For better security, it is recommended to limit the source IP to your own computer's public IP address to prevent unwanted access.

### 🔍 How to Find Your Public IP on Mac
You are seeing many IP addresses because your Mac has a **local IP** (for your home network, usually starting with `192.168.` or `10.`) and a **public IP** (how the internet sees you). You only need the **public IP** for cloud security rules.

The easiest and most accurate way to find it is by using the **Terminal** app on your Mac.

1.  **Open Terminal**: You can find it in `Applications > Utilities > Terminal`.
2.  **Type this command** and press Enter:
    ```bash
    curl ifconfig.me
    ```
3.  The terminal will then display a single number, like `203.0.113.45`. This is your public IP address.

### ⚙️ How to Restrict the Rules to Your IP
Once you have your IP address, you can go back to the OCI Console and update the rules:

1.  On the Security List page, click the **three dots (...)** on the right side of the rule you want to edit (e.g., the one for port `22` or `8080`).
2.  Select **Edit**.
3.  In the **Source CIDR** field, replace `0.0.0.0/0` with your public IP address, followed by `/32`. For example, if your IP is `203.0.113.45`, you would enter:
    ```
    203.0.113.45/32
    ```
    The `/32` tells the system that this rule applies to exactly one IP address.
4.  Click **Save Changes**.
5.  Repeat this for any other ports you wish to secure (like `8081`, `8082`, `8083`).

After making these changes, only your computer will be able to access the ports you've restricted, which is a much safer configuration.
---

## 4. Generate an SSH key pair

On your laptop:

```bash
ssh-keygen -t ed25519 -C "oracle-microservices" -f ~/.ssh/oracle-microservices
chmod 600 ~/.ssh/oracle-microservices
cat ~/.ssh/oracle-microservices.pub
```

Copy the **public** key (`~/.ssh/oracle-microservices.pub`) into the instance
creation form. Keep the private key; it becomes the `ORACLE_SSH_KEY` secret.

If you use Windows, generate the key in WSL2 or with PuTTYgen.
Here are the answers to your questions, along with a step-by-step guide and a story to make it stick.

### 1. How to Copy the Complete Public Key Directly

You don't need to use `cat` and manually highlight the text. On a Mac, you can pipe the file's contents directly into your clipboard using the `pbcopy` command. Run this in your terminal:

```bash
pbcopy < ~/.ssh/oracle-microservices.pub
```

This command copies the **entire, exact contents** of the public key file to your clipboard, ready to be pasted elsewhere.

### 2. Where to Place the Public Key in Oracle Cloud

The exact place is inside the **"Add SSH keys"** section of the **"Create Instance"** form. Here are the steps:

1.  **Navigate to Instance Creation**: In the OCI Console, go to **Compute** → **Instances** and click the **"Create Instance"** button.
2.  **Find the "Add SSH keys" Section**: Scroll down the form until you see this specific section.
3.  **Choose the "Paste" Option**: In this section, you will see a few choices. Select the radio button or option that says **"Paste the public keys"** (or "Paste SSH keys").
4.  **Paste and Create**: A text box will appear. Paste the key you copied (using `Cmd+V` or right-click → Paste) into this box. Then, proceed to click **"Create"** at the bottom of the form.

> **Alternative**: You can also use the "Upload public key files (.pub)" option to browse and select the `oracle-microservices.pub` file directly from your computer.

---

### The Detailed Analogy Story: The Key and The Lock

Imagine you are the owner of a brand-new, super-secure **clubhouse** (your cloud server).

*   **The Private Key (`oracle-microservices`)** is the **only master key** that can open the clubhouse door. You must keep this key in your pocket at all times. **Never give this to anyone.**
*   **The Public Key (`.pub` file)** is the **lock** that you will install on the clubhouse door.

**Here is how the process works:**

1.  **You made the lock (The `ssh-keygen` command)**: You created a matching pair—a lock and a master key. 
2.  **Copying the lock (`pbcopy`)**: Instead of reading the lock's description out loud (`cat`), you put the actual, physical lock into a box (your clipboard) to hand it over.
3.  **Installing the lock on the door (The OCI Console)**: You go to the clubhouse builder's website (the OCI Console). When you are filling out the form for your new clubhouse, there is a special slot that says **"Paste the public keys"**. This is where you hand over the **lock** (the public key you copied). 
4.  **The magic**: The builder installs this lock on the front door of your new clubhouse. From then on, the **only** way to open that door is with the **master key** (the private key) that is still in your pocket. 

**Summary:** You give OCI the **lock** (public key) so they can build it into the server's door. You keep the **master key** (private key) to get in.
---

## 5. Create the Always Free Ampere A1 instance

Console path: menu > **Compute** > **Instances** > **Create instance**.

### 5.1 Full field list

**Placement**
- **Name**: `microservices-vm`
- **Compartment**: your compartment
- **Availability domain**: any AD with Ampere capacity
- **Capacity type**: **On-demand**
- **Fault domain**: default
- **Image**: **Canonical Ubuntu** > **Ubuntu 22.04** or **Ubuntu 24.04**
- **Shape**: **Ampere** > **VM.Standard.A1.Flex**
- **OCPUs**: `4`
- **Memory (GB)**: `24`
  (these are the full Always Free Ampere allowance)

**Networking**
- **Primary network**: existing VCN `microservices-vcn`
- **Subnet**: the **public** subnet
- **Assign a public IPv4 address**: **Yes**
- **Private IPv4 address**: automatic
- **Hostname**: `microservices`

**Add SSH keys**
- Select **Paste public keys** and paste the contents of
  `~/.ssh/oracle-microservices.pub`
  (or upload the `.pub` file).

**Boot volume**
- **Specify a custom boot volume size**: 50 GB is plenty
  (Always Free total is 200 GB).

**Show advanced options** — leave defaults.

Click **Create**. Wait for **Provisioning** to become **Running**.

If you get **"Out of host capacity"**, try another availability domain, retry
later, or reduce to 2 OCPU / 12 GB (still Always Free).

### 5.2 Get the public IP and connect

Console: instance details > **Public IP address**.

```bash
export ORACLE_VM_IP=<PUBLIC_IP>
ssh -i ~/.ssh/oracle-microservices ubuntu@"$ORACLE_VM_IP"
```

The default user for Ubuntu images is `ubuntu`.

---

## 6. Open the ports in the VM OS firewall

Oracle's Ubuntu images ship with iptables rules that block ports other than 22,
even after you open the VCN security list. You must open the OS firewall too.

Run on the VM:

```bash
# Check whether ufw is active
sudo ufw status || true

# Oracle Ubuntu uses iptables; insert rules before the REJECT rule
sudo iptables -I INPUT 6 -m state --state NEW -p tcp --dport 8080 -j ACCEPT
sudo iptables -I INPUT 6 -m state --state NEW -p tcp --dport 8081 -j ACCEPT
sudo iptables -I INPUT 6 -m state --state NEW -p tcp --dport 8082 -j ACCEPT
sudo iptables -I INPUT 6 -m state --state NEW -p tcp --dport 8083 -j ACCEPT

# Persist across reboot
sudo DEBIAN_FRONTEND=noninteractive apt-get install -y iptables-persistent
sudo netfilter-persistent save

# Verify
sudo iptables -L INPUT -n --line-numbers | head -20
```

If `ufw` is active instead:

```bash
sudo ufw allow 22/tcp
sudo ufw allow 8080/tcp
sudo ufw allow 8081/tcp
sudo ufw allow 8082/tcp
sudo ufw allow 8083/tcp
sudo ufw reload
```

---

## 7. Install Docker and clone the repository

On the VM:

```bash
sudo apt-get update
sudo apt-get install -y docker.io docker-compose-plugin git
sudo systemctl enable --now docker
sudo usermod -aG docker ubuntu
newgrp docker

docker --version
docker compose version
```

Clone the project:

```bash
cd ~
git clone https://github.com/<OWNER>/<REPO>.git spring-microservices-lab
cd spring-microservices-lab
```

For a private repository, use a read-only deploy key or a PAT:

```bash
git clone https://x-access-token:<PAT_WITH_CONTENTS_READ>@github.com/<OWNER>/<REPO>.git \
  ~/spring-microservices-lab
```

Create `.env.oracle`:

```bash
export DB_PASSWORD=$(openssl rand -base64 32 | tr -dc 'A-Za-z0-9' | head -c 24)
echo "$DB_PASSWORD"

cat > ~/spring-microservices-lab/.env.oracle <<EOF
DB_USER=postgres
DB_PASSWORD=${DB_PASSWORD}
EOF
chmod 600 ~/spring-microservices-lab/.env.oracle
```

The exact path matters: the workflow runs `cd ~/spring-microservices-lab`.

---

## 8. Build the ARM64 images

### 8.1 What GitHub Actions does

`.github/workflows/deploy-oracle.yml` runs a matrix for all five services:
discovery, gateway, user, order, batch.

- JDK 21
- `./mvnw -B -pl <service> -am package -DskipTests`
- QEMU + Buildx
- `docker/build-push-action@v5` with `platforms: linux/arm64`, `push: true`
- tags `ghcr.io/<owner>/<repo>/<service>:latest` (lowercase)

Then it SSHes into the VM and runs:

```bash
export GHCR_IMAGE_PREFIX=<owner>/<repo>          # lowercase
docker login ghcr.io
docker compose --env-file .env.oracle -f docker-compose.oracle.yml pull
docker compose --env-file .env.oracle -f docker-compose.oracle.yml up -d --remove-orphans
docker image prune -f
```

### 8.2 Build and push manually from an ARM64 machine (the VM itself)

The VM is ARM64, so it can build natively. Install JDK 21 first:

```bash
sudo apt-get install -y openjdk-21-jdk
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-arm64
cd ~/spring-microservices-lab

export GITHUB_ACTOR="<GITHUB_USERNAME>"
read -r -s GITHUB_TOKEN            # PAT with read:packages and write:packages
export GITHUB_TOKEN
echo "$GITHUB_TOKEN" | docker login ghcr.io -u "$GITHUB_ACTOR" --password-stdin

NAMESPACE=$(echo "<OWNER>/<REPO>" | tr '[:upper:]' '[:lower:]')

for s in discovery-service gateway-service user-service order-service batch-service; do
  ./mvnw -B -pl "$s" -am package -DskipTests
  docker build -t "ghcr.io/${NAMESPACE}/${s}:latest" "./${s}"
  docker push "ghcr.io/${NAMESPACE}/${s}:latest"
done
```

The push needs a token with **write:packages** if you are doing this manually.
The workflow's built-in `GITHUB_TOKEN` has `packages: write`.

### 8.3 Build ARM64 from an x86_64 laptop

```bash
docker buildx create --use --name armbuilder
docker buildx inspect --bootstrap

./mvnw -B -pl <service> -am package -DskipTests
docker buildx build --platform linux/arm64 \
  -t "ghcr.io/<owner>/<repo>/<service>:latest" \
  --push "./<service>"
```

Repeat for all five services. Without `--platform linux/arm64` the VM fails with
`exec format error`.

---

## 9. Deploy through GitHub Actions

### 9.1 Create the two GitHub secrets

```bash
gh secret set ORACLE_VM_IP --body "$ORACLE_VM_IP"
gh secret set ORACLE_SSH_KEY < ~/.ssh/oracle-microservices
```

GitHub UI exact path:
**Repository > Settings > Secrets and variables > Actions > Secrets tab >
New repository secret**.

| Name | Value |
|---|---|
| `ORACLE_VM_IP` | the instance public IP |
| `ORACLE_SSH_KEY` | the **entire private key file**, including the `-----BEGIN...` and `-----END...` lines |

Do not put `.env.oracle` or the DB password in GitHub. They stay on the VM.

### 9.2 Trigger

```bash
git push origin main
# or
gh workflow run "Deploy Backend to Oracle"
gh run list --workflow "Deploy Backend to Oracle" --limit 3
RUN_ID=$(gh run list --workflow "Deploy Backend to Oracle" --limit 1 \
  --json databaseId --jq '.[0].databaseId')
gh run watch "$RUN_ID"
gh run view "$RUN_ID" --log
```

Jobs:
1. `test`: `./mvnw -B clean verify` (33 tests).
2. `build-and-push`: ARM64 images for the five services.
3. `deploy`: SSH as `ubuntu`; `git fetch`/`reset --hard origin/main`; checks
   `.env.oracle`; logs in to GHCR with the job's `GITHUB_TOKEN`
   (`packages: read`); pulls and starts Compose.

---

## 10. Verify

From your laptop:

```bash
curl -s "http://${ORACLE_VM_IP}:8080/actuator/health"
./scripts/smoke-test.sh "http://${ORACLE_VM_IP}:8080"
```

Expected if ports 8081-8083 are open in the VCN **and** the OS firewall:

```
PASSED: 17   FAILED: 0
```

If only 8080 is open:

```
PASSED: 14   FAILED: 0     (3 direct-port checks SKIP)
```

On the VM:

```bash
cd ~/spring-microservices-lab
docker compose --env-file .env.oracle -f docker-compose.oracle.yml ps
docker compose --env-file .env.oracle -f docker-compose.oracle.yml logs --tail=100 gateway-service

docker exec ms-postgres psql -U postgres -d batchdb \
  -c "SELECT count(*) FROM customer_staging;"
docker exec ms-postgres psql -U postgres -d batchdb \
  -c "SELECT job_execution_id,status,exit_code FROM batch_job_execution ORDER BY job_execution_id DESC LIMIT 5;"
```

Expected: 7 staging rows after the smoke test and `COMPLETED` executions.

Check that the images are ARM64:

```bash
docker image inspect ghcr.io/<owner>/<repo>/user-service:latest \
  --format '{{.Os}}/{{.Architecture}}'
# linux/arm64
```

---

## 11. Credential and value replacement matrix

| Value | Where to get it | Command | Where to put it |
|---|---|---|---|
| VM public IP | Oracle console or the VM | `curl -s https://ifconfig.me` (on the VM) | GitHub secret `ORACLE_VM_IP` |
| SSH private key | you generate it | `ssh-keygen -t ed25519 -f ~/.ssh/oracle-microservices` | GitHub secret `ORACLE_SSH_KEY` |
| SSH public key | generated with the private key | `cat ~/.ssh/oracle-microservices.pub` | instance creation form "Paste public keys" |
| DB user | your choice, default `postgres` | literal | `.env.oracle` `DB_USER` |
| DB password | generate | `openssl rand -base64 32 \| tr -dc 'A-Za-z0-9' \| head -c 24` | `.env.oracle` `DB_PASSWORD` |
| GitHub owner/repo | repository | `git remote get-url origin` | `GHCR_IMAGE_PREFIX`, image names |
| GHCR namespace | lowercase repo | `echo "<OWNER>/<REPO>" \| tr '[:upper:]' '[:lower:]'` | `GHCR_IMAGE_PREFIX`; image tags |
| GHCR token (manual push/pull) | GitHub PAT | Settings > Developer settings > PAT (classic) > `read:packages` (+`write:packages` for manual push) | `docker login ghcr.io` only |
| GitHub actor | your username | `gh api user --jq .login` | `docker login` username |
| Ubuntu user | Oracle Ubuntu image | fixed | `ubuntu` in SSH action |

GitHub UI for secrets: **Repository > Settings > Secrets and variables >
Actions > Secrets > New repository secret**.

VCN ingress rules and the OS `iptables` rules are separate; both are required for
ports 8081-8083 to be reachable from your laptop.

---

## 12. Troubleshooting

| Symptom | Cause | Fix |
|---|---|---|
| `Out of host capacity` | Ampere capacity in that AD | Try another AD, retry, or use 2 OCPU / 12 GB |
| SSH `Permission denied` | wrong key/user | User is `ubuntu`; use the matching private key |
| Port 8080 unreachable from laptop | VCN or OS firewall | Add VCN ingress **and** `iptables`/`ufw` rule |
| 8081-8083 not reachable | same | Open them in VCN and OS firewall, or accept 3 SKIPs |
| `exec format error` | amd64 image on ARM | Build `--platform linux/arm64`; this repo's workflow does |
| `pull access denied` / `unauthorized` | GHCR private and not logged in | Log in with a `read:packages` token |
| `docker compose pull` tries `microservices-oracle-*` | compose has no image names | This repo's `docker-compose.oracle.yml` has `image:` tags; export `GHCR_IMAGE_PREFIX` |
| `DB_PASSWORD is required` | `.env.oracle` missing/empty | Create `~/spring-microservices-lab/.env.oracle` |
| Postgres exits: "superuser password is not specified" | empty password | Put a non-empty `DB_PASSWORD` |
| Workflow fails at `test -f .env.oracle` | file not on the VM | Create it at the exact path |
| `iptables` changes lost after reboot | not persisted | `sudo netfilter-persistent save` |
| `git pull` fails after a forced push | divergent history | Workflow uses `git reset --hard origin/main`; run it manually if needed |
| Batch import 202 but no rows | CSV missing | Compose mounts `batch-service/data`; ensure the clone contains it |

---

## 13. Cleanup

The Always Free resources cost nothing while they stay within the allowance. To
stop the application but keep the VM:

```bash
ssh -i ~/.ssh/oracle-microservices ubuntu@"$ORACLE_VM_IP"
cd ~/spring-microservices-lab
docker compose --env-file .env.oracle -f docker-compose.oracle.yml down -v
```

To remove everything:
- Compute > Instances > `microservices-vm` > **Terminate**.
- Networking > Virtual Cloud Networks > `microservices-vcn` > **Delete**
  (after the instance is gone).
- Delete the boot volume if it was not terminated with the instance.

---

## 14. Demo checklist

1. Show Always Free eligibility and the budget.
2. Show the VCN ingress rules and the OS `iptables` rules.
3. Show the Ampere VM shape (4 OCPU / 24 GB) and ARM64 architecture.
4. Show `.env.oracle` exists with `600` permissions (do not print the password).
5. Show the two GitHub secrets.
6. Trigger the workflow: 33 tests, five ARM64 images, SSH deploy.
7. `docker compose ... ps` on the VM: six containers.
8. `./scripts/smoke-test.sh http://<IP>:8080` → `PASSED: 17 FAILED: 0`
   (or 14 / 3 SKIP if only 8080 is open).
9. Show `linux/arm64` in `docker image inspect`.
10. Show 7 staging rows and `COMPLETED` executions.
