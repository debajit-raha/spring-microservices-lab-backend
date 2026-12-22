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
# 🧸 The Baby-Simple Story of `203.0.113.45/32`

## 🎬 The Big Picture First

> **One-line answer:** `203.0.113.45/32` = **"exactly one IP address — nothing more, nothing less."**
>
> 🏠 **The analogy:** Imagine a **security guard** at the door of a building holding a **list of allowed visitors**.
> - `0.0.0.0/0` → *"**EVERYONE** on the planet is allowed in."* (😱 the classic "I left my door open" security disaster)
> - `203.0.113.0/24` → *"Anyone from **this one street** (256 houses) is allowed."*
> - **`203.0.113.45/32`** → *"**Only the person living at house #45** is allowed. **Nobody else. Not even neighbors. Not even their family.**"*
>
> The `/32` is the **strictest possible** allow-list. It is the bouncer's way of saying **"precisely one address."** That's why it shows up everywhere in security groups and firewall rules: **"allow SSH from this single IP only."**

## 🎁 But there's a *twist* — and it's the most important thing in this answer

> **`203.0.113.0/24` is a *fake* IP block.** It is one of the **three** blocks reserved by **RFC 5737** specifically for **documentation, examples, and tutorials** — guaranteed **never to be routed on the real internet**. So if you see `203.0.113.45/32` in a real production config, it means **someone copy-pasted from a tutorial and forgot to change it** — and the rule is **doing nothing useful** (it will never match a real client → **lockout**, not a security hole). 🎯

That's the "aha" of this line. Now let's do the formal breakdown.

---

# 📜 PART 1 — What is this string, formally?

```
203.0.113.45/32
└─────┬─────┘└┬┘
      │       │
      │       └── prefix length: 32 bits of network address
      │           (equivalently: subnet mask 255.255.255.255)
      │
      └── IPv4 address: 203.0.113.45
```

## The three components

| Part | Value | Meaning |
|---|---|---|
| **IPv4 address** | `203.0.113.45` | A **32-bit** number, written as 4 octets (0–255 each) |
| **`/`** | separator | **CIDR notation** — "slash" introduces the prefix length |
| **`/32`** | prefix length | How many **leading bits** are the "network"; the rest are "host" bits |

- **CIDR** = **Classless Inter-Domain Routing** — the modern (1993+) way of writing subnets. Replaced the old "Class A/B/C" system. Notation: `IP/prefix-length`.
- **IPv4** = Internet Protocol version **4** — 32 bits, ~4.3 billion addresses.
- **The `/32`** means **32 out of 32 bits are network bits**, leaving **0 host bits** → **exactly one host**.

---

# 🧮 PART 2 — The CIDR math (with real binary)

Let's actually compute what `/32` means, bit by bit.

## Step 1 — Write the IP in binary

```
203.0.113.45
  │   │  │   └── 45  = 0010 1101
  │   │  └────── 113 = 0111 0001
  │   └───────── 0   = 0000 0000
  └───────────── 203 = 1100 1011

Binary:  11001011 . 00000000 . 01110001 . 00101101
```

## Step 2 — Write the `/32` mask in binary

- `/n` = the first `n` bits of the mask are **1** (network bits); the remaining bits are **0** (host bits).
- `/32` = **all 32 bits are 1**:

```
/32 mask:  11111111 . 11111111 . 11111111 . 11111111
Dotted:    255        . 255        . 255        . 255
```

## Step 3 — Network address = IP **AND** mask

```
  11001011 . 00000000 . 01110001 . 00101101   ← the IP
& 11111111 . 11111111 . 11111111 . 11111111   ← the mask
─────────────────────────────────────────────
  11001011 . 00000000 . 01110001 . 00101101   ← network address
  = 203 . 0 . 113 . 45
```

## Step 4 — What are the ranges?

| Concept | Value |
|---|---|
| **Network address** | `203.0.113.45` |
| **Broadcast address** | `203.0.113.45` (same — there's no "broadcast" for a single host) |
| **Usable host range** | `203.0.113.45` → `203.0.113.45` (**1 address**) |
| **Total addresses** | **2⁰ = 1** |
| **Subnet mask** | `255.255.255.255` |
| **Wildcard mask** | `0.0.0.0` |

> ⚠️ **Why "2ⁿ − 2 = −2" looks broken here:** The traditional "subtract 2 (network + broadcast)" formula assumes a **real subnet** with ≥2 hosts. `/31` (2 hosts, RFC 3021) and `/32` (**1 host**, "host route") are **special cases** with their own rules. **`/32` = exactly one host, period.**

---

# 🎯 PART 3 — Why *this specific IP*? (The RFC 5737 reveal)

## The three reserved "documentation" blocks

| Block | Name | RFC |
|---|---|---|
| `192.0.2.0/24` | **TEST-NET-1** | RFC 5737 (2008) — note: *the same 192.0.2.0/24 was also in RFC 3330/5737 history; commonly used in examples* |
| `198.51.100.0/24` | **TEST-NET-2** | RFC 5737 |
| **`203.0.113.0/24`** | **TEST-NET-3** | **RFC 5737** ← **this is ours** |
| `2001:db8::/32` | **IPv6 documentation prefix** | RFC 3849 |

> 🔑 **What "reserved" means:** **IANA** (the Internet Assigned Numbers Authority) has **guaranteed** these blocks are **never** allocated to any real organization and **never** routed by any real ISP. If you `ping 203.0.113.45` on the real internet, **nothing will answer — ever.** That is *by design.* That's what makes them perfect for:
> - **Tutorials** (like the one your compose files came from)
> - **Exam questions** (CCNA, AWS certifications)
> - **Documentation examples** (this IP, this config, this rule)
> - **Test fixtures** in code

## 🎯 So what does it mean if you see `203.0.113.45/32` **in production**?

| Context | What it likely means |
|---|---|
| **AWS Security Group** | The engineer meant to allow their **laptop's IP** or **GitHub Actions' IPs**, but **forgot to replace the placeholder** → the rule matches **nothing** → **nobody can SSH in** |
| **Oracle Cloud Security List** | Same — copy-paste from a tutorial |
| **`ORACLE_VM_IP` secret** | Someone set the secret to the **example value** — SSH will try to connect to a black hole |
| **`pg_hba.conf`** | Only the fake IP can connect → **no real clients connect** |
| **Learning material** | ✅ **Correct usage** — this is what the block is *for* |

> ⭐ **The lesson:** *The most dangerous copy-paste is the one that **looks plausible**.* `203.0.113.45` looks real, but it's a **documentation placeholder**. Before you ship any `203.0.113.x`, `198.51.100.x`, or `192.0.2.x` config to production, **replace it with a real value** (or a `vars`/`secrets` reference).

---

# 🏗️ PART 4 — Where this exact string appears in *your* stack

You've shared deploy files for **Oracle Cloud** and **AWS**. Here's exactly where a `/32` would live in each.

## 🅰️ AWS — Security Group inbound rule (SSH allowlist)

```bash
# CLI: allow SSH from exactly one IP
aws ec2 authorize-security-group-ingress \
  --group-id sg-0123456789abcdef0 \
  --protocol tcp \
  --port 22 \
  --cidr 203.0.113.45/32
```

**In the AWS Console**, this appears as:

| Type | Protocol | Port | **Source** |
|---|---|---|---|
| SSH | TCP | 22 | **`203.0.113.45/32`** |

- ⚠️ **If that's the *only* SSH rule**, and the real admin's IP is **not** `203.0.113.45`, they're **locked out** of the box. 🔒
- ✅ **Correct use:** replace with the **actual** admin IP or your **office/VPN IP** — not `0.0.0.0/0` (which would let the **entire internet** attempt SSH, opening you to brute-force and CVE-2024-style attacks).

## 🅱️ Oracle Cloud — Security List / NSG ingress rule

**Oracle's VCN Security List** uses the **same CIDR notation** in the **Source** field:

| Stateless | Source | IP Protocol | Source Port Range | Destination Port Range |
|---|---|---|---|---|
| No | **`203.0.113.45/32`** | TCP | All | `22` |

> This is *exactly* the format your `deploy.yml` for Oracle assumes when the SSH action tries to connect to `secrets.ORACLE_VM_IP`. **The VM must have an inbound rule allowing the SSH source.**

## 🅲 GitHub Actions — where the IP would live in *your* files

In your **Oracle deploy**:

```yaml
host: ${{ secrets.ORACLE_VM_IP }}   # ← single IP, NOT CIDR
```

> ⚠️ **`ORACLE_VM_IP` would be `203.0.113.45` — *without* `/32`.** SSH targets take a host/IP, not a CIDR. **The `/32` belongs in the *firewall*, not the SSH client.**

In your **AWS deploy**, **there is no `/32` anywhere** — because you use **SSM**, not SSH. ⭐ **This is one of the security wins of the AWS design:** *no inbound rule needed at all*, so no `/32` to get wrong.

## 🅳 Linux firewall (if you self-manage)

```bash
# iptables: allow SSH from exactly this IP
iptables -A INPUT -p tcp --dport 22 -s 203.0.113.45/32 -j ACCEPT

# ufw
ufw allow from 203.0.113.45/32 to any port 22 proto tcp

# nftables
nft add rule inet filter input ip saddr 203.0.113.45/32 tcp dport 22 accept

# /etc/hosts.allow (legacy)
sshd: 203.0.113.45/32
```

## 🅴 PostgreSQL — restrict DB access to one IP

```conf
# pg_hba.conf
host    all    all    203.0.113.45/32    scram-sha-256
```

> In your compose files, postgres is **not** exposed publicly (`ports:` absent on the `postgres` service) — so this rule **isn't needed**. ✅ The DB is only reachable on the internal `platform` network. **Correct posture.**

---

# 🆚 PART 5 — Common CIDR masks, compared (this is the table to memorize)

| CIDR | Mask | Total IPs | Usable hosts* | Typical use |
|---|---|---|---|---|
| **`/0`** | `0.0.0.0` | 4,294,967,296 | **The whole internet** | ⚠️ **`0.0.0.0/0` = "anyone"** — the classic SSH-to-the-world mistake |
| **`/8`** | `255.0.0.0` | 16,777,216 | 16,777,214 | A **Class A**; e.g. `10.0.0.0/8` (private) |
| **`/16`** | `255.255.0.0` | 65,536 | 65,534 | A **Class B**; e.g. `192.168.0.0/16` (private) |
| **`/24`** | `255.255.255.0` | **256** | **254** | **A typical LAN** — the **most common** mask |
| **`/25`** | `255.255.255.128` | 128 | 126 | Half a `/24` |
| **`/28`** | `255.255.255.240` | 16 | 14 | Small subnet (AWS reserves 5 → 11 usable) |
| **`/29`** | `255.255.255.248` | 8 | 6 | Tiny subnet |
| **`/30`** | `255.255.255.252` | 4 | **2** | Point-to-point link |
| **`/31`** | `255.255.255.254` | 2 | **2** (RFC 3021 special) | Point-to-point (no broadcast) |
| **`/32`** | `255.255.255.255` | **1** | **1** | **⭐ A single host** — *this file's subject* |

\* "Usable hosts" for real subnets subtract network + broadcast; `/31` and `/32` are **special** (no separate network/broadcast address).

## 🧠 The intuition

> **Each `/n+1` halves the address count.** `/24` = 256; `/25` = 128; `/26` = 64; ... `/32` = **1**.
> Every added bit **pins one more IP** to a fixed value. `/32` pins **all four octets** → exactly one address.

## 🆘 The three CIDRs to know by heart

| You see... | It means... |
|---|---|
| **`0.0.0.0/0`** | **"ALL IPv4 addresses — the entire internet"** ⚠️ NEVER on SSH/RDP/DB ports |
| **`x.x.x.x/32`** | **"Exactly this one IP"** ✅ The **safe**, **least-privilege** choice for admin access |
| **`x.x.x.x/24`** | **"The whole /24 block — 256 addresses"** ⚠️ Usually too broad for SSH — means anyone in that network segment can connect |

---

# 🚨 PART 6 — Security implications (why `/32` is your friend)

## 🎯 Principle: **Least Privilege** for network access

> Give the **minimum** access needed, for the **minimum** time, to the **minimum** set of people.

| Rule | Effect | Verdict |
|---|---|---|
| **`0.0.0.0/0`** on port 22 | Anybody on Earth can attempt SSH | 💀 **Never** |
| **`203.0.113.0/24`** on port 22 | Anybody in that /24 can attempt SSH | ⚠️ Usually too broad |
| **`203.0.113.45/32`** on port 22 | **Only that one IP** can attempt SSH | ✅ **Correct (if it's your real IP)** |
| **No SSH rule + SSM instead** | **Nobody** can SSH; access via AWS SSM | 🏆 **Best** — this is your AWS pipeline |

## 🎯 Why `/32` is the *right* answer in production

1. **Minimal blast radius** — one compromised IP ≠ all admin traffic.
2. **Audit clarity** — the rule **names exactly who** is allowed.
3. **Dynamic rotation is easy** — the admin's IP changes; **swap one `/32`**, not a `/24`.
4. **Compliance** — SOC 2 / CIS Benchmarks **explicitly require** "no `0.0.0.0/0` on admin ports."

## ⚠️ Common `/32` mistakes

| Mistake | Symptom | Fix |
|---|---|---|
| Used `203.0.113.x` (RFC 5737 test IP) | **Locked out** — the real admin IP doesn't match | Replace with the **actual** IP |
| Forgot `/32` and used `203.0.113.45` in a SG rule | SG **rejects** — AWS requires CIDR notation | Always include `/32` |
| Hardcoded `/32` in the workflow instead of `vars` | Can't change admin IP without editing CI | Use `vars.ADMIN_IP` → set in GitHub UI |
| Opened `0.0.0.0/0` "temporarily" | **Found by scanners within minutes** (Shodan, Censys, GreyNoise) | Never do it; use SSM/bastion/VPN |
| Used `203.0.113.45/32` in **SSH client** | SSH **rejects** the `/32` | SSH takes a **bare IP**; `/32` is for **firewalls/SGs** |

## 🎯 The right pattern in **your** workflows

**Oracle (`deploy.yml`):**
```yaml
host: ${{ secrets.ORACLE_VM_IP }}   # ← 203.0.113.45 (no /32)
# And on the Oracle Security List:
#   Source: <your-admin-IP>/32  →  port 22
```
**Better:** use a **GitHub Actions IP range** (they publish `actions.github.com/meta` — includes `api`/`web` CIDRs — but not a single `/32`), **or** a **self-hosted runner** with a fixed IP, **or** (best) — **stop using SSH** and use a **bastion / SSM / Tailscale**.

**AWS (`deploy-aws.yml`):** ✅ Already **doesn't use SSH at all.** No `/32` for SSH to leak, no port 22 open, no static IP to hardcode. **The SSM path eliminates this whole class of mistakes.** ⭐

---

# 📜 PART 7 — Glossary (all terms in this line)

| Term | Meaning |
|---|---|
| **IPv4** ⭐ | Internet Protocol v4 — 32-bit addressing (~4.3B addresses). |
| **IPv6** | 128-bit addressing (successor, not used here). |
| **Octet** ⭐ | One of the 4 numbers in an IPv4 address (0–255 = 8 bits). |
| **CIDR** ⭐ | **Classless Inter-Domain Routing** — `IP/prefix-length` notation. |
| **Prefix length** ⭐ | The `/n` — number of leading **network** bits. |
| **`/32`** ⭐ | 32 network bits, 0 host bits → **exactly one host**. |
| **Subnet mask** ⭐ | Binary mask (`/32` = `255.255.255.255`) — ANDed with IP to get network address. |
| **Wildcard mask** ⭐ | Inverse of subnet mask (`/32` → `0.0.0.0`). |
| **Network address** ⭐ | IP AND mask. For `/32`, it equals the IP. |
| **Broadcast address** ⭐ | All-ones host bits. `/32` has no broadcast (single host). |
| **Host bits** ⭐ | Bits **not** part of the network = `32 − prefix`. `/32` → 0 host bits. |
| **Host route** ⭐ | A route/rule for **exactly one IP** — that's `/32`. |
| **Usable hosts** ⭐ | `2^(32−prefix) − 2` for real subnets; **special cases**: `/31`=2, `/32`=1. |
| **RFC 5737** ⭐ | The RFC reserving `192.0.2.0/24`, `198.51.100.0/24`, `203.0.113.0/24` for **documentation**. |
| **RFC 3849** ⭐ | The IPv6 equivalent — `2001:db8::/32`. |
| **TEST-NET-1 / -2 / -3** ⭐ | The three documentation blocks (`192.0.2.0/24`, `198.51.100.0/24`, `203.0.113.0/24`). |
| **IANA** ⭐ | **Internet Assigned Numbers Authority** — global IP/registry custodian. |
| **`0.0.0.0/0`** ⭐ | "All IPv4" — the internet-wide wildcard. ⚠️ Never on admin ports. |
| **Security Group (SG)** ⭐ | AWS's stateful virtual firewall for EC2/ALB/etc. |
| **Security List / NSG** ⭐ | Oracle Cloud's firewall construct (same CIDR syntax). |
| **Ingress / Egress** ⭐ | Inbound / outbound traffic rules. |
| **Least privilege** ⭐ | Minimum access needed, for minimum time. |
| **`pg_hba.conf`** ⭐ | PostgreSQL host-based auth file (accepts CIDR). |
| **`iptables` / `nftables` / `ufw`** ⭐ | Linux firewalls (all accept `IP/32`). |
| **Shodan / Censys / GreyNoise** ⭐ | Internet-wide scanners that find open `0.0.0.0/0` ports **within minutes**. |
| **Bastion / jump host** ⭐ | A single hardened entry point (often paired with `/32` allowlists). |
| **SSM / OIDC** ⭐ | Your AWS design's alternatives to SSH — **no `/32` needed**. |
| **RFC 1918** | The private ranges: `10/8`, `172.16/12`, `192.168/16`. |
| **RFC 3021** | Allows `/31` as a 2-host point-to-point link. |

---

# 🎬 PART 8 — The whole line in one breath

> 👶 **Baby version:** *"`203.0.113.45/32` means **'exactly the person at house #45 on **Documentation Street** — and *only* them.'** The `/32` is the strictest bouncer at the door: **one house, no neighbors, no exceptions.** But **Documentation Street doesn't exist** — it's a **fake street** reserved by RFC 5737 for **teaching examples**. So if you see this rule in **real life**, it means **someone left the tutorial's placeholder in** — the bouncer is guarding a house **nobody lives in**, which means **nobody can get in.** 🔒"*

> 🧑‍💻 **Tech version:** *"`203.0.113.45/32` is a CIDR notation for an IPv4 **host route** — a subnet with **32 network bits and 0 host bits**, i.e., **exactly one address** (`203.0.113.45`, mask `255.255.255.255`). It is **valid syntax** and is the **canonical way to allow exactly one IP** in AWS Security Groups, Oracle Security Lists, iptables/nftables/ufw, and `pg_hba.conf`. **However**, `203.0.113.0/24` is **TEST-NET-3** (RFC 5737), a block **reserved for documentation** and guaranteed **never routed** — so a real config containing this value is a **copy-paste bug** (the rule matches no real client → lockout). Use `0.0.0.0/0` **never** on admin ports; use **`<real-admin-IP>/32`**, or better, **avoid inbound SSH entirely** with **AWS SSM + OIDC** (as your `deploy-aws.yml` already does)."*

---

# 🧠 The 5 things to remember

1. **`/32` = exactly one IP.** The strictest, safest allow-list. The **default choice** for admin/SSH rules.
2. **`0.0.0.0/0` = the entire internet.** ⚠️ Never on SSH/RDP/database ports. The single most common cloud security mistake.
3. **`203.0.113.x` is a *fake* IP block** (RFC 5737 / TEST-NET-3) — **documentation only**. Seeing it in a real config = **placeholder left in** = the rule does nothing useful. 🔒
4. **`/32` belongs in firewalls, not SSH clients.** `ORACLE_VM_IP` = `203.0.113.45` (no `/32`); the **Security List** rule = `203.0.113.45/32`.
5. **The best `/32` is the one you don't need.** Your **AWS pipeline uses SSM + OIDC** → **no inbound SSH**, **no `/32` to get wrong**, **no `0.0.0.0/0` temptation**. 🏆 That's the modern, safest pattern.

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

# Check whether ufw is active
sudo ufw status || true
if ubuntu@spring-microservices:~$ sudo ufw status
Status: inactive

------
# Update package information and install available updates
sudo apt update
sudo apt upgrade -y

ufw is currently inactive, so the next step depends on whether you want to secure this OCI instance. Before enabling it, allow your required traffic—especially SSH—or you may lock yourself out.

Run:
```bash
# Update package information and install available updates
sudo apt update
sudo apt upgrade -y

# Allow SSH before enabling UFW
sudo ufw allow 22/tcp

# Allow your application port only if required, for example:
# sudo ufw allow 8080/tcp

# Enable the firewall
sudo ufw enable

# Verify the rules
sudo ufw status verbose
```

# For better security, restrict SSH to your own public IP instead of allowing everyone:

sudo ufw delete allow 22/tcp
sudo ufw allow from YOUR_PUBLIC_IP to any port 22 proto tcp
# Also verify the OCI security list or Network Security Group allows the same required ports. OCI networking rules and UFW are separate layers; both must permit traffic.

Because the system reports security updates, after upgrading check whether a reboot is required:

sudo reboot
Only reboot after confirming you have console access or that SSH access is correctly permitted.

The error occurred because YOUR_PUBLIC_IP was a placeholder, not a valid IP address. Your current public IP appears to be 49.37.10.102 from the SSH login record.

The failed command did not change anything. You can now configure UFW using the real address:

# Allow SSH only from your current public IP
sudo ufw allow from 49.37.10.102 to any port 22 proto tcp

# Set safe default policies
sudo ufw default deny incoming
sudo ufw default allow outgoing

# Review the rules before enabling
sudo ufw status numbered
If the rules look correct, enable the firewall:

sudo ufw enable
sudo ufw status verbose
You should see an SSH rule allowing 49.37.10.102.

If your application needs a port, allow only the required port, for example:

sudo ufw allow 8080/tcp
Use the actual application port instead of 8080. Also make sure the same port is allowed in the instance’s OCI Security List or Network Security Group.

Important: 49.37.10.102 may be a changing residential or corporate IP. If it changes, SSH will be blocked by UFW until you update the rule. For a changing IP, you can temporarily allow SSH from anywhere:

sudo ufw allow 22/tcp
This is less restrictive, so limiting SSH to your current IP is preferable when practical.

The reboot was successful—the kernel changed from 6.8.0-1062-oracle to 6.8.0-1071-oracle. The Ubuntu 24.04 upgrade is separate; do not run do-release-upgrade until you have a backup and have checked application compatibility.


Not quite. UFW is enabled, but the current configuration has two security problems:

sudo ufw allow 22/tcp opened SSH to everyone, overriding your intended IP restriction.
You manually inserted iptables rules for ports 8080–8083 and 8761. These bypass UFW management and may not persist after reboot.
There is also an ACCEPT all rule in your INPUT chain:

14 ACCEPT all -- 0.0.0.0/0 0.0.0.0/0
If that is an actual unconditional rule, it can allow all IPv4 traffic and defeat the firewall. Check its source with:

sudo iptables -S INPUT
sudo ufw show raw
Recommended cleanup
1. Remove the unrestricted UFW rules

sudo ufw delete allow 22/tcp
sudo ufw delete allow 8080/tcp
sudo ufw delete allow 8081/tcp
sudo ufw delete allow 8082/tcp
sudo ufw delete allow 8083/tcp
sudo ufw delete allow 8761/tcp
If UFW says a rule does not exist, continue with the next command.

2. Remove the manually inserted iptables rules

for port in 8080 8081 8082 8083 8761; do
  sudo iptables -D INPUT -m state --state NEW -p tcp --dport "$port" -j ACCEPT 2>/dev/null || true
done
Check again:

sudo iptables -L INPUT -n --line-numbers
Do not remove the UFW-managed chains such as ufw-before-input, ufw-after-input, or ufw-reject-input.

3. Add SSH access only from your current public IP

sudo ufw allow from 49.37.10.102 to any port 22 proto tcp
4. Add only the application ports that must be publicly reachable

For example, if all five services genuinely need Internet access:

sudo ufw allow 8080/tcp
sudo ufw allow 8081/tcp
sudo ufw allow 8082/tcp
sudo ufw allow 8083/tcp
sudo ufw allow 8761/tcp
If they are only used internally, do not expose them publicly. Instead, restrict them to your private OCI network or to specific source IPs.

5. Reload and verify

sudo ufw reload
sudo ufw status numbered
sudo ufw status verbose
sudo ss -lntup
Your final UFW configuration should show:

Default incoming: deny
Default outgoing: allow
SSH allowed only from 49.37.10.102
Only the application ports that are actually required
Important: investigate the unconditional ACCEPT rule
Run:

sudo iptables -S INPUT
If you see this exact rule:

-A INPUT -j ACCEPT
remove it with:

sudo iptables -D INPUT -j ACCEPT
Then verify:

sudo iptables -L INPUT -n --line-numbers
sudo ufw status verbose
Do not remove it if the rule has additional conditions; first inspect the complete output.

Also verify the OCI Security List or Network Security Group. OCI must allow the port at the network layer, and UFW must allow it inside the instance. Both layers must permit traffic.


Yes—your UFW configuration is now active and mostly correct.

What is correct

UFW is active and enabled at boot.
Incoming traffic defaults to deny:
Default: deny (incoming)
Outgoing traffic is allowed.
SSH is allowed only from:
49.37.10.102
The manually added raw iptables rules for ports 8080–8083 and 8761 were successfully removed.
The apparent ACCEPT all rule is actually this rule from iptables -S INPUT:
-A INPUT -i lo -j ACCEPT
That allows only local loopback traffic and is normal. It does not allow all external traffic.

Important observation

Your ss output shows that only SSH is listening:

0.0.0.0:22
[::]:22
There are currently no services listening on ports 8080, 8081, 8082, 8083, or 8761.

Therefore, these firewall rules:

8080/tcp ALLOW IN Anywhere
8081/tcp ALLOW IN Anywhere
8082/tcp ALLOW IN Anywhere
8083/tcp ALLOW IN Anywhere
8761/tcp ALLOW IN Anywhere
do not currently expose a running application, but they will expose those ports immediately if applications later start listening on them.

Recommended next step
If these ports are not intended to be public, remove them:

sudo ufw delete allow 8080/tcp
sudo ufw delete allow 8081/tcp
sudo ufw delete allow 8082/tcp
sudo ufw delete allow 8083/tcp
sudo ufw delete allow 8761/tcp

sudo ufw reload
sudo ufw status numbered
Keep only the SSH rule for now:

22/tcp ALLOW IN 49.37.10.102
If your microservices need to be reachable publicly, add only the specific required port later. If they communicate internally, it is safer to bind them to the private address or localhost rather than expose them to the Internet.

Also ensure the corresponding OCI Security List or Network Security Group permits the required port. Both OCI networking and UFW must allow traffic.

One caution: if 49.37.10.102 changes, your current SSH rule may stop allowing new SSH connections. Keep an existing session open while testing any firewall changes.

=====
# Oracle Ubuntu uses iptables; insert rules before the REJECT rule
# sudo iptables -I INPUT 6 -m state --state NEW -p tcp --dport 8080 -j ACCEPT
# sudo iptables -I INPUT 6 -m state --state NEW -p tcp --dport 8081 -j ACCEPT
# sudo iptables -I INPUT 6 -m state --state NEW -p tcp --dport 8082 -j ACCEPT
# sudo iptables -I INPUT 6 -m state --state NEW -p tcp --dport 8083 -j ACCEPT

# Persist across reboot
sudo DEBIAN_FRONTEND=noninteractive apt-get install -y iptables-persistent
sudo netfilter-persistent save

# Verify
sudo iptables -L INPUT -n --line-numbers | head -20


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
Your plan is good, but it needs a few important corrections.
Important correction: your VM is x86_64, not ARM64
Your login banner shows:
GNU/Linux 6.8.0-1071-oracle x86_64
Verify with:
uname -m
dpkg --print-architecture
Expected result:
x86_64
amd64
Therefore:
* Use java-21-openjdk-amd64, not java-21-openjdk-arm64.
* Build Docker images for linux/amd64, not linux/arm64.
* Do not use the ARM64 build instructions unless uname -m returns aarch64.

1. Prepare Ubuntu
Run:
sudo apt update
sudo apt upgrade -y
sudo apt install -y ca-certificates curl gnupg git unzip jq
Confirm the architecture:
uname -m
dpkg --print-architecture
Install Docker from Docker's official repository:
sudo install -m 0755 -d /etc/apt/keyrings

curl -fsSL https://download.docker.com/linux/ubuntu/gpg \
  | sudo gpg --dearmor -o /etc/apt/keyrings/docker.gpg

sudo chmod a+r /etc/apt/keyrings/docker.gpg

echo \
  "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.gpg] https://download.docker.com/linux/ubuntu \
  $(. /etc/os-release && echo "$VERSION_CODENAME") stable" \
  | sudo tee /etc/apt/sources.list.d/docker.list > /dev/null

sudo apt update
Install Docker Engine and Compose:
sudo apt install -y \
  docker-ce \
  docker-ce-cli \
  containerd.io \
  docker-buildx-plugin \
  docker-compose-plugin
Start Docker and enable it at boot:
sudo systemctl enable --now docker
Allow the ubuntu user to run Docker without sudo:
sudo usermod -aG docker "$USER"
Apply the group change to the current shell:
newgrp docker
Do not skip newgrp docker, or log out and reconnect before using Docker without sudo.

2. Verify Docker installation
Run:
docker --version
docker compose version
docker buildx version
docker info
Run the official test container:
docker run --rm hello-world
You should see a message beginning with:
Hello from Docker!
Verify that Docker starts after reboot:
systemctl is-active docker
systemctl is-enabled docker
Expected:
active
enabled
Also verify that the current user has Docker access:
docker ps
If you receive a permission error, reconnect through SSH and run:
groups
docker ps

3. Install and verify JDK 21
Install Java:
sudo apt update
sudo apt install -y openjdk-21-jdk
Verify it:
java -version
javac -version
Set JAVA_HOME for the current session:
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export PATH="$JAVA_HOME/bin:$PATH"
Verify:
echo "$JAVA_HOME"
"$JAVA_HOME/bin/java" -version
To make it persistent for the ubuntu user:
cat >> ~/.bashrc <<'EOF'
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export PATH="$JAVA_HOME/bin:$PATH"
EOF

source ~/.bashrc
Confirm again:
echo "$JAVA_HOME"
java -version
If openjdk-21-jdk is unavailable, check the available packages rather than installing an ARM package:
apt-cache policy openjdk-21-jdk
apt-cache search openjdk-21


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


================
## Console Logs 
debajitraha@Debajits-MacBook-Pro ~ % ssh-keygen -t ed25519 -C "oracle-microservices" -f ~/.ssh/oracle-microservices
debajitraha@Debajits-MacBook-Pro ~ % chmod 600 ~/.ssh/oracle-microservice 
debajitraha@Debajits-MacBook-Pro ~ % pbcopy < ~/.ssh/oracle-microservices.pub

debajitraha@Debajits-MacBook-Pro ~ % pbcopy < ~/.ssh/oracle-microservices.pub

debajitraha@Debajits-MacBook-Pro ~ % export ORACLE_VM_IP=130.210.99.52
debajitraha@Debajits-MacBook-Pro ~ % ssh -i ~/.ssh/oracle-microservices ubuntu@"ORACLE_VM_IP"
ssh: Could not resolve hostname oracle_vm_ip: nodename nor servname provided, or not known
debajitraha@Debajits-MacBook-Pro ~ % chmod 400 oracle-microservices                                            
chmod: oracle-microservices: No such file or directory
debajitraha@Debajits-MacBook-Pro ~ % chmod 400 ~/.ssh/oracle-microservices
debajitraha@Debajits-MacBook-Pro ~ % ssh -i ~/.ssh/oracle-microservices ubuntu@"ORACLE_VM_IP"
ssh: Could not resolve hostname oracle_vm_ip: nodename nor servname provided, or not known
debajitraha@Debajits-MacBook-Pro ~ % ls ~/.ssh/*                                      
/Users/debajitraha/.ssh/id_ed25519			/Users/debajitraha/.ssh/known_hosts
/Users/debajitraha/.ssh/id_ed25519.pub			/Users/debajitraha/.ssh/known_hosts.old
/Users/debajitraha/.ssh/id_rsa				/Users/debajitraha/.ssh/oracle-microservices
/Users/debajitraha/.ssh/id_rsa.pub			/Users/debajitraha/.ssh/oracle-microservices.pub

/Users/debajitraha/.ssh/agent:
s.orCuzaixs7.agent.xntbHpjP2t
debajitraha@Debajits-MacBook-Pro ~ % ssh -i ~/.ssh/oracle-microservices ubuntu@130.210.99.52                           
The authenticity of host '130.210.99.52 (130.210.99.52)' can't be established.
ED25519 key fingerprint is: SHA256:Mk8e957OClFN2gpfYw6f5mw0VqDo5jSZ1b0x9A1rXnA
This key is not known by any other names.
Are you sure you want to continue connecting (yes/no/[fingerprint])? yes
Warning: Permanently added '130.210.99.52' (ED25519) to the list of known hosts.
Welcome to Ubuntu 22.04.5 LTS (GNU/Linux 6.8.0-1062-oracle x86_64)

 * Documentation:  https://help.ubuntu.com
 * Management:     https://landscape.canonical.com
 * Support:        https://ubuntu.com/pro

 System information as of Fri Dec 11 08:12:47 UTC 2026

  System load:  0.0               Processes:             127
  Usage of /:   6.2% of 48.27GB   Users logged in:       0
  Memory usage: 2%                IPv4 address for ens3: 10.0.0.220
  Swap usage:   0%

Expanded Security Maintenance for Applications is not enabled.

86 updates can be applied immediately.
83 of these updates are standard security updates.
To see these additional updates run: apt list --upgradable

Enable ESM Apps to receive additional future security updates.
See https://ubuntu.com/esm or run: sudo pro status



The programs included with the Ubuntu system are free software;
the exact distribution terms for each program are described in the
individual files in /usr/share/doc/*/copyright.

Ubuntu comes with ABSOLUTELY NO WARRANTY, to the extent permitted by
applicable law.

To run a command as administrator (user "root"), use "sudo <command>".
See "man sudo_root" for details.

ubuntu@microservices-vnic:~$ hostname -I
10.0.0.220 
ubuntu@microservices-vnic:~$ sudo ufw status || true
Status: inactive
ubuntu@microservices-vnic:~$ sudo ss -tlnp | grep ssh
LISTEN 0      128          0.0.0.0:22        0.0.0.0:*    users:(("sshd",pid=1122,fd=3))                          
LISTEN 0      128             [::]:22           [::]:*    users:(("sshd",pid=1122,fd=4))                          
ubuntu@microservices-vnic:~$ sudo ufw allow 22/tcp
Rules updated
Rules updated (v6)
ubuntu@microservices-vnic:~$ sudo ufw enable
Command may disrupt existing ssh connections. Proceed with operation (y|n)? y
Firewall is active and enabled on system startup
ubuntu@microservices-vnic:~$ sudo ufw status verbose
Status: active
Logging: on (low)
Default: deny (incoming), allow (outgoing), disabled (routed)
New profiles: skip

To                         Action      From
--                         ------      ----
22/tcp                     ALLOW IN    Anywhere                  
22/tcp (v6)                ALLOW IN    Anywhere (v6)             

ubuntu@microservices-vnic:~$ sudo ufw status || true
Status: active

To                         Action      From
--                         ------      ----
22/tcp                     ALLOW       Anywhere                  
22/tcp (v6)                ALLOW       Anywhere (v6)             

ubuntu@microservices-vnic:~$ sudo iptables -I INPUT 6 -m state --state NEW -p tcp --dport 8080 -j ACCEPT
ubuntu@microservices-vnic:~$ sudo iptables -I INPUT 6 -m state --state NEW -p tcp --dport 8081 -j ACCEPT
ubuntu@microservices-vnic:~$ sudo iptables -I INPUT 6 -m state --state NEW -p tcp --dport 8082 -j ACCEPT
ubuntu@microservices-vnic:~$ sudo iptables -I INPUT 6 -m state --state NEW -p tcp --dport 8083 -j ACCEPT
ubuntu@microservices-vnic:~$ 
ubuntu@microservices-vnic:~$ 
ubuntu@microservices-vnic:~$ sudo DEBIAN_FRONTEND=noninteractive apt-get install -y iptables-persistent
Reading package lists... Done
Building dependency tree... Done
Reading state information... Done
iptables-persistent is already the newest version (1.0.16).
0 upgraded, 0 newly installed, 0 to remove and 81 not upgraded.
ubuntu@microservices-vnic:~$ 
ubuntu@microservices-vnic:~$ 
ubuntu@microservices-vnic:~$ 
ubuntu@microservices-vnic:~$ 
ubuntu@microservices-vnic:~$ sudo iptables -L INPUT -n --line-numbers | head -20
Chain INPUT (policy DROP)
num  target     prot opt source               destination         
1    ACCEPT     all  --  0.0.0.0/0            0.0.0.0/0            state RELATED,ESTABLISHED
2    ACCEPT     icmp --  0.0.0.0/0            0.0.0.0/0           
3    ACCEPT     all  --  0.0.0.0/0            0.0.0.0/0           
4    ACCEPT     tcp  --  0.0.0.0/0            0.0.0.0/0            state NEW tcp dpt:22
5    REJECT     all  --  0.0.0.0/0            0.0.0.0/0            reject-with icmp-host-prohibited
6    ACCEPT     tcp  --  0.0.0.0/0            0.0.0.0/0            state NEW tcp dpt:8083
7    ACCEPT     tcp  --  0.0.0.0/0            0.0.0.0/0            state NEW tcp dpt:8082
8    ACCEPT     tcp  --  0.0.0.0/0            0.0.0.0/0            state NEW tcp dpt:8081
9    ACCEPT     tcp  --  0.0.0.0/0            0.0.0.0/0            state NEW tcp dpt:8080
10   ufw-before-logging-input  all  --  0.0.0.0/0            0.0.0.0/0           
11   ufw-before-input  all  --  0.0.0.0/0            0.0.0.0/0           
12   ufw-after-input  all  --  0.0.0.0/0            0.0.0.0/0           
13   ufw-after-logging-input  all  --  0.0.0.0/0            0.0.0.0/0           
14   ufw-reject-input  all  --  0.0.0.0/0            0.0.0.0/0           
15   ufw-track-input  all  --  0.0.0.0/0            0.0.0.0/0           
ubuntu@microservices-vnic:~$ Read from remote host 130.210.99.52: Connection reset by peer
Connection to 130.210.99.52 closed.
client_loop: send disconnect: Broken pipe
debajitraha@Debajits-MacBook-Pro ~ % sudo iptables-save | sudo tee ~/iptables-backup-$(date +%F-%H%M%S).rules >/dev/null
Password:
sudo: a password is required
Password:
sudo: a password is required
debajitraha@Debajits-MacBook-Pro ~ % 
debajitraha@Debajits-MacBook-Pro ~ % ssh -i ~/.ssh/oracle-microservices ubuntu@130.210.99.52                            
Welcome to Ubuntu 22.04.5 LTS (GNU/Linux 6.8.0-1062-oracle x86_64)

 * Documentation:  https://help.ubuntu.com
 * Management:     https://landscape.canonical.com
 * Support:        https://ubuntu.com/pro

 System information as of Fri Dec 11 08:29:50 UTC 2026

  System load:  0.0               Processes:             132
  Usage of /:   6.2% of 48.27GB   Users logged in:       1
  Memory usage: 2%                IPv4 address for ens3: 10.0.0.220
  Swap usage:   0%


Expanded Security Maintenance for Applications is not enabled.

86 updates can be applied immediately.
83 of these updates are standard security updates.
To see these additional updates run: apt list --upgradable

Enable ESM Apps to receive additional future security updates.
See https://ubuntu.com/esm or run: sudo pro status

New release '24.04.5 LTS' available.
Run 'do-release-upgrade' to upgrade to it.


Last login: Fri Dec 11 08:12:48 2026 from 49.37.11.70
ubuntu@microservices-vnic:~$ sudo iptables-save | sudo tee ~/iptables-backup-$(date +%F-%H%M%S).rules >/dev/null
ubuntu@microservices-vnic:~$ sudo iptables -I INPUT 5 -p tcp --dport 8083 -m conntrack --ctstate NEW -j ACCEPT
ubuntu@microservices-vnic:~$ sudo iptables -I INPUT 5 -p tcp --dport 8082 -m conntrack --ctstate NEW -j ACCEPT
ubuntu@microservices-vnic:~$ sudo iptables -I INPUT 5 -p tcp --dport 8081 -m conntrack --ctstate NEW -j ACCEPT
ubuntu@microservices-vnic:~$ sudo iptables -I INPUT 5 -p tcp --dport 8080 -m conntrack --ctstate NEW -j ACCEPT
ubuntu@microservices-vnic:~$ sudo iptables -L INPUT -n -v --line-numbers
Chain INPUT (policy DROP 0 packets, 0 bytes)
num   pkts bytes target     prot opt in     out     source               destination         
1    12324   74M ACCEPT     all  --  *      *       0.0.0.0/0            0.0.0.0/0            state RELATED,ESTABLISHED
2        0     0 ACCEPT     icmp --  *      *       0.0.0.0/0            0.0.0.0/0           
3      155 14813 ACCEPT     all  --  lo     *       0.0.0.0/0            0.0.0.0/0           
4        6   340 ACCEPT     tcp  --  *      *       0.0.0.0/0            0.0.0.0/0            state NEW tcp dpt:22
5        0     0 ACCEPT     tcp  --  *      *       0.0.0.0/0            0.0.0.0/0            tcp dpt:8080 ctstate NEW
6        0     0 ACCEPT     tcp  --  *      *       0.0.0.0/0            0.0.0.0/0            tcp dpt:8081 ctstate NEW
7        0     0 ACCEPT     tcp  --  *      *       0.0.0.0/0            0.0.0.0/0            tcp dpt:8082 ctstate NEW
8        0     0 ACCEPT     tcp  --  *      *       0.0.0.0/0            0.0.0.0/0            tcp dpt:8083 ctstate NEW
9        7   912 REJECT     all  --  *      *       0.0.0.0/0            0.0.0.0/0            reject-with icmp-host-prohibited
10       0     0 ACCEPT     tcp  --  *      *       0.0.0.0/0            0.0.0.0/0            state NEW tcp dpt:8083
11       0     0 ACCEPT     tcp  --  *      *       0.0.0.0/0            0.0.0.0/0            state NEW tcp dpt:8082
12       0     0 ACCEPT     tcp  --  *      *       0.0.0.0/0            0.0.0.0/0            state NEW tcp dpt:8081
13       0     0 ACCEPT     tcp  --  *      *       0.0.0.0/0            0.0.0.0/0            state NEW tcp dpt:8080
14       0     0 ufw-before-logging-input  all  --  *      *       0.0.0.0/0            0.0.0.0/0           
15       0     0 ufw-before-input  all  --  *      *       0.0.0.0/0            0.0.0.0/0           
16       0     0 ufw-after-input  all  --  *      *       0.0.0.0/0            0.0.0.0/0           
17       0     0 ufw-after-logging-input  all  --  *      *       0.0.0.0/0            0.0.0.0/0           
18       0     0 ufw-reject-input  all  --  *      *       0.0.0.0/0            0.0.0.0/0           
19       0     0 ufw-track-input  all  --  *      *       0.0.0.0/0            0.0.0.0/0           
ubuntu@microservices-vnic:~$ sudo iptables -D INPUT -j ACCEPT
iptables: Bad rule (does a matching rule exist in that chain?).
ubuntu@microservices-vnic:~$ 
ubuntu@microservices-vnic:~$ 
ubuntu@microservices-vnic:~$ 
ubuntu@microservices-vnic:~$ sudo iptables -L INPUT -n -v --line-numbers
Chain INPUT (policy DROP 0 packets, 0 bytes)
num   pkts bytes target     prot opt in     out     source               destination         
1    12461   74M ACCEPT     all  --  *      *       0.0.0.0/0            0.0.0.0/0            state RELATED,ESTABLISHED
2        0     0 ACCEPT     icmp --  *      *       0.0.0.0/0            0.0.0.0/0           
3      157 15021 ACCEPT     all  --  lo     *       0.0.0.0/0            0.0.0.0/0           
4        6   340 ACCEPT     tcp  --  *      *       0.0.0.0/0            0.0.0.0/0            state NEW tcp dpt:22
5        0     0 ACCEPT     tcp  --  *      *       0.0.0.0/0            0.0.0.0/0            tcp dpt:8080 ctstate NEW
6        0     0 ACCEPT     tcp  --  *      *       0.0.0.0/0            0.0.0.0/0            tcp dpt:8081 ctstate NEW
7        0     0 ACCEPT     tcp  --  *      *       0.0.0.0/0            0.0.0.0/0            tcp dpt:8082 ctstate NEW
8        0     0 ACCEPT     tcp  --  *      *       0.0.0.0/0            0.0.0.0/0            tcp dpt:8083 ctstate NEW
9        7   912 REJECT     all  --  *      *       0.0.0.0/0            0.0.0.0/0            reject-with icmp-host-prohibited
10       0     0 ACCEPT     tcp  --  *      *       0.0.0.0/0            0.0.0.0/0            state NEW tcp dpt:8083
11       0     0 ACCEPT     tcp  --  *      *       0.0.0.0/0            0.0.0.0/0            state NEW tcp dpt:8082
12       0     0 ACCEPT     tcp  --  *      *       0.0.0.0/0            0.0.0.0/0            state NEW tcp dpt:8081
13       0     0 ACCEPT     tcp  --  *      *       0.0.0.0/0            0.0.0.0/0            state NEW tcp dpt:8080
14       0     0 ufw-before-logging-input  all  --  *      *       0.0.0.0/0            0.0.0.0/0           
15       0     0 ufw-before-input  all  --  *      *       0.0.0.0/0            0.0.0.0/0           
16       0     0 ufw-after-input  all  --  *      *       0.0.0.0/0            0.0.0.0/0           
17       0     0 ufw-after-logging-input  all  --  *      *       0.0.0.0/0            0.0.0.0/0           
18       0     0 ufw-reject-input  all  --  *      *       0.0.0.0/0            0.0.0.0/0           
19       0     0 ufw-track-input  all  --  *      *       0.0.0.0/0            0.0.0.0/0           
ubuntu@microservices-vnic:~$ 
ubuntu@microservices-vnic:~$ 
ubuntu@microservices-vnic:~$ 
ubuntu@microservices-vnic:~$ 
ubuntu@microservices-vnic:~$ 
ubuntu@microservices-vnic:~$ sudo ss -lntp | grep -E ':(8080|8081|8082|8083)\b'
ubuntu@microservices-vnic:~$ 
ubuntu@microservices-vnic:~$ 
ubuntu@microservices-vnic:~$ for port in 8080 8081 8082 8083; do
  nc -vz 127.0.0.1 "$port"
done
nc: connect to 127.0.0.1 port 8080 (tcp) failed: Connection refused
nc: connect to 127.0.0.1 port 8081 (tcp) failed: Connection refused
nc: connect to 127.0.0.1 port 8082 (tcp) failed: Connection refused
nc: connect to 127.0.0.1 port 8083 (tcp) failed: Connection refused
ubuntu@microservices-vnic:~$ 
ubuntu@microservices-vnic:~$ 
ubuntu@microservices-vnic:~$ 
ubuntu@microservices-vnic:~$ 
ubuntu@microservices-vnic:~$ 
ubuntu@microservices-vnic:~$ 
ubuntu@microservices-vnic:~$ 
ubuntu@microservices-vnic:~$ sudo apt-get update
Hit:1 http://ap-mumbai-1-ad-1.clouds.archive.ubuntu.com/ubuntu jammy InRelease
Hit:2 http://security.ubuntu.com/ubuntu jammy-security InRelease
Get:3 http://ap-mumbai-1-ad-1.clouds.archive.ubuntu.com/ubuntu jammy-updates InRelease [128 kB]
Hit:4 http://ap-mumbai-1-ad-1.clouds.archive.ubuntu.com/ubuntu jammy-backports InRelease
Get:5 http://ap-mumbai-1-ad-1.clouds.archive.ubuntu.com/ubuntu jammy-updates/main amd64 Packages [4087 kB]
Get:6 http://ap-mumbai-1-ad-1.clouds.archive.ubuntu.com/ubuntu jammy-updates/universe amd64 Packages [1328 kB]
Fetched 5543 kB in 5s (1080 kB/s)                         
Reading package lists... Done
ubuntu@microservices-vnic:~$ sudo apt-get install -y docker.io docker-compose-plugin git
Reading package lists... Done
Building dependency tree... Done
Reading state information... Done
E: Unable to locate package docker-compose-plugin
ubuntu@microservices-vnic:~$ sudo systemctl enable --now docker
Failed to enable unit: Unit file docker.service does not exist.
ubuntu@microservices-vnic:~$ 
ubuntu@microservices-vnic:~$ 
ubuntu@microservices-vnic:~$ 
ubuntu@microservices-vnic:~$ sudo apt-get install -y docker.io docker-compose git
Reading package lists... Done
Building dependency tree... Done
Reading state information... Done
The following additional packages will be installed:
  bridge-utils containerd dns-root-data dnsmasq-base pigz python3-docker python3-dockerpty python3-docopt python3-dotenv
  python3-texttable python3-websocket runc ubuntu-fan
Suggested packages:
  ifupdown aufs-tools cgroupfs-mount | cgroup-lite debootstrap docker-buildx docker-compose-v2 docker-doc rinse zfs-fuse | zfsutils
  git-daemon-run | git-daemon-sysvinit git-doc git-email git-gui gitk gitweb git-cvs git-mediawiki git-svn
The following NEW packages will be installed:
  bridge-utils containerd dns-root-data dnsmasq-base docker-compose docker.io pigz python3-docker python3-dockerpty python3-docopt
  python3-dotenv python3-texttable python3-websocket runc ubuntu-fan
The following packages will be upgraded:
  git
1 upgraded, 15 newly installed, 0 to remove and 80 not upgraded.
Need to get 77.5 MB of archives.
After this operation, 280 MB of additional disk space will be used.
Get:1 http://ap-mumbai-1-ad-1.clouds.archive.ubuntu.com/ubuntu jammy/universe amd64 pigz amd64 2.6-1 [63.6 kB]
Get:2 http://ap-mumbai-1-ad-1.clouds.archive.ubuntu.com/ubuntu jammy/main amd64 bridge-utils amd64 1.7-1ubuntu3 [34.4 kB]
Get:3 http://ap-mumbai-1-ad-1.clouds.archive.ubuntu.com/ubuntu jammy-updates/main amd64 runc amd64 1.3.4-0ubuntu1~22.04.1 [9569 kB]
Get:4 http://ap-mumbai-1-ad-1.clouds.archive.ubuntu.com/ubuntu jammy-updates/main amd64 containerd amd64 2.2.1-0ubuntu1~22.04.2 [28.3 MB]
Get:5 http://ap-mumbai-1-ad-1.clouds.archive.ubuntu.com/ubuntu jammy-updates/main amd64 dns-root-data all 2024071801~ubuntu0.22.04.1 [6132 B]
Get:6 http://ap-mumbai-1-ad-1.clouds.archive.ubuntu.com/ubuntu jammy-updates/main amd64 dnsmasq-base amd64 2.91-0ubuntu0.22.04.2 [379 kB]
Get:7 http://ap-mumbai-1-ad-1.clouds.archive.ubuntu.com/ubuntu jammy/universe amd64 python3-websocket all 1.2.3-1 [34.7 kB]              
Get:8 http://ap-mumbai-1-ad-1.clouds.archive.ubuntu.com/ubuntu jammy/universe amd64 python3-docker all 5.0.3-1 [89.3 kB]                 
Get:9 http://ap-mumbai-1-ad-1.clouds.archive.ubuntu.com/ubuntu jammy/universe amd64 python3-dockerpty all 0.4.1-2 [11.1 kB]              
Get:10 http://ap-mumbai-1-ad-1.clouds.archive.ubuntu.com/ubuntu jammy/universe amd64 python3-docopt all 0.6.2-4 [26.9 kB]                
Get:11 http://ap-mumbai-1-ad-1.clouds.archive.ubuntu.com/ubuntu jammy/universe amd64 python3-dotenv all 0.19.2-1 [20.5 kB]               
Get:12 http://ap-mumbai-1-ad-1.clouds.archive.ubuntu.com/ubuntu jammy/universe amd64 python3-texttable all 1.6.4-1 [11.4 kB]             
Get:13 http://ap-mumbai-1-ad-1.clouds.archive.ubuntu.com/ubuntu jammy/universe amd64 docker-compose all 1.29.2-1 [95.8 kB]               
Get:14 http://ap-mumbai-1-ad-1.clouds.archive.ubuntu.com/ubuntu jammy-updates/universe amd64 docker.io amd64 29.1.3-0ubuntu3~22.04.2 [35.7 MB]
Get:15 http://ap-mumbai-1-ad-1.clouds.archive.ubuntu.com/ubuntu jammy-updates/main amd64 git amd64 1:2.34.1-1ubuntu1.20 [3177 kB]        
Get:16 http://ap-mumbai-1-ad-1.clouds.archive.ubuntu.com/ubuntu jammy/universe amd64 ubuntu-fan all 0.12.16 [35.2 kB]                    
Fetched 77.5 MB in 16s (4898 kB/s)                                                                                                       
Preconfiguring packages ...
Selecting previously unselected package pigz.
(Reading database ... 101518 files and directories currently installed.)
Preparing to unpack .../00-pigz_2.6-1_amd64.deb ...
Unpacking pigz (2.6-1) ...
Selecting previously unselected package bridge-utils.
Preparing to unpack .../01-bridge-utils_1.7-1ubuntu3_amd64.deb ...
Unpacking bridge-utils (1.7-1ubuntu3) ...
Selecting previously unselected package runc.
Preparing to unpack .../02-runc_1.3.4-0ubuntu1~22.04.1_amd64.deb ...
Unpacking runc (1.3.4-0ubuntu1~22.04.1) ...
Selecting previously unselected package containerd.
Preparing to unpack .../03-containerd_2.2.1-0ubuntu1~22.04.2_amd64.deb ...
Unpacking containerd (2.2.1-0ubuntu1~22.04.2) ...
Selecting previously unselected package dns-root-data.
Preparing to unpack .../04-dns-root-data_2024071801~ubuntu0.22.04.1_all.deb ...
Unpacking dns-root-data (2024071801~ubuntu0.22.04.1) ...
Selecting previously unselected package dnsmasq-base.
Preparing to unpack .../05-dnsmasq-base_2.91-0ubuntu0.22.04.2_amd64.deb ...
Unpacking dnsmasq-base (2.91-0ubuntu0.22.04.2) ...
Selecting previously unselected package python3-websocket.
Preparing to unpack .../06-python3-websocket_1.2.3-1_all.deb ...
Unpacking python3-websocket (1.2.3-1) ...
Selecting previously unselected package python3-docker.
Preparing to unpack .../07-python3-docker_5.0.3-1_all.deb ...
Unpacking python3-docker (5.0.3-1) ...
Selecting previously unselected package python3-dockerpty.
Preparing to unpack .../08-python3-dockerpty_0.4.1-2_all.deb ...
Unpacking python3-dockerpty (0.4.1-2) ...
Selecting previously unselected package python3-docopt.
Preparing to unpack .../09-python3-docopt_0.6.2-4_all.deb ...
Unpacking python3-docopt (0.6.2-4) ...
Selecting previously unselected package python3-dotenv.
Preparing to unpack .../10-python3-dotenv_0.19.2-1_all.deb ...
Unpacking python3-dotenv (0.19.2-1) ...
Selecting previously unselected package python3-texttable.
Preparing to unpack .../11-python3-texttable_1.6.4-1_all.deb ...
Unpacking python3-texttable (1.6.4-1) ...
Selecting previously unselected package docker-compose.
Preparing to unpack .../12-docker-compose_1.29.2-1_all.deb ...
Unpacking docker-compose (1.29.2-1) ...
Selecting previously unselected package docker.io.
Preparing to unpack .../13-docker.io_29.1.3-0ubuntu3~22.04.2_amd64.deb ...
Unpacking docker.io (29.1.3-0ubuntu3~22.04.2) ...
Preparing to unpack .../14-git_1%3a2.34.1-1ubuntu1.20_amd64.deb ...
Unpacking git (1:2.34.1-1ubuntu1.20) over (1:2.34.1-1ubuntu1.18) ...
Selecting previously unselected package ubuntu-fan.
Preparing to unpack .../15-ubuntu-fan_0.12.16_all.deb ...
Unpacking ubuntu-fan (0.12.16) ...
Setting up python3-dotenv (0.19.2-1) ...
Setting up python3-texttable (1.6.4-1) ...
Setting up python3-docopt (0.6.2-4) ...
Setting up dnsmasq-base (2.91-0ubuntu0.22.04.2) ...
Setting up runc (1.3.4-0ubuntu1~22.04.1) ...
Setting up dns-root-data (2024071801~ubuntu0.22.04.1) ...
Setting up git (1:2.34.1-1ubuntu1.20) ...
Setting up bridge-utils (1.7-1ubuntu3) ...
Setting up pigz (2.6-1) ...
Setting up containerd (2.2.1-0ubuntu1~22.04.2) ...
Created symlink /etc/systemd/system/multi-user.target.wants/containerd.service → /lib/systemd/system/containerd.service.
Setting up python3-websocket (1.2.3-1) ...
Setting up python3-dockerpty (0.4.1-2) ...
Setting up ubuntu-fan (0.12.16) ...
Created symlink /etc/systemd/system/multi-user.target.wants/ubuntu-fan.service → /lib/systemd/system/ubuntu-fan.service.
Setting up python3-docker (5.0.3-1) ...
Setting up docker.io (29.1.3-0ubuntu3~22.04.2) ...
Adding group `docker' (GID 120) ...
Done.
Created symlink /etc/systemd/system/multi-user.target.wants/docker.service → /lib/systemd/system/docker.service.
Created symlink /etc/systemd/system/sockets.target.wants/docker.socket → /lib/systemd/system/docker.socket.
Setting up docker-compose (1.29.2-1) ...
Processing triggers for dbus (1.12.20-2ubuntu4.1) ...
Processing triggers for man-db (2.10.2-1) ...
Scanning processes...                                                                                                                     
Scanning linux images...                                                                                                                  

Running kernel seems to be up-to-date.

No services need to be restarted.

No containers need to be restarted.

No user sessions are running outdated binaries.

No VM guests are running outdated hypervisor (qemu) binaries on this host.
ubuntu@microservices-vnic:~$ sudo systemctl enable --now docker
ubuntu@microservices-vnic:~$ sudo systemctl status docker --no-pager
● docker.service - Docker Application Container Engine
     Loaded: loaded (/lib/systemd/system/docker.service; enabled; vendor preset: enabled)
     Active: active (running) since Fri 2026-12-11 08:40:32 UTC; 14s ago
TriggeredBy: ● docker.socket
       Docs: https://docs.docker.com
   Main PID: 4473 (dockerd)
      Tasks: 9
     Memory: 22.9M
        CPU: 342ms
     CGroup: /system.slice/docker.service
             └─4473 /usr/bin/dockerd -H fd:// --containerd=/run/containerd/containerd.sock

Dec 11 08:40:32 microservices-vnic dockerd[4473]: time="2026-12-11T08:40:32.146289190Z" level=info msg="Restoring containers: start."
Dec 11 08:40:32 microservices-vnic dockerd[4473]: time="2026-12-11T08:40:32.157037540Z" level=info msg="Deleting nftables IPv4 r…status 1"
Dec 11 08:40:32 microservices-vnic dockerd[4473]: time="2026-12-11T08:40:32.161999648Z" level=info msg="Deleting nftables IPv6 r…status 1"
Dec 11 08:40:32 microservices-vnic dockerd[4473]: time="2026-12-11T08:40:32.452600096Z" level=info msg="Loading containers: done."
Dec 11 08:40:32 microservices-vnic dockerd[4473]: time="2026-12-11T08:40:32.459469508Z" level=info msg="Docker daemon" commit="2…on=29.1.3
Dec 11 08:40:32 microservices-vnic dockerd[4473]: time="2026-12-11T08:40:32.459638570Z" level=info msg="Initializing buildkit"
Dec 11 08:40:32 microservices-vnic dockerd[4473]: time="2026-12-11T08:40:32.474734911Z" level=info msg="Completed buildkit initialization"
Dec 11 08:40:32 microservices-vnic dockerd[4473]: time="2026-12-11T08:40:32.484847604Z" level=info msg="Daemon has completed ini…lization"
Dec 11 08:40:32 microservices-vnic dockerd[4473]: time="2026-12-11T08:40:32.485264757Z" level=info msg="API listen on /run/docker.sock"
Dec 11 08:40:32 microservices-vnic systemd[1]: Started Docker Application Container Engine.
Hint: Some lines were ellipsized, use -l to show in full.
ubuntu@microservices-vnic:~$ sudo docker version
Client:
 Version:           29.1.3
 API version:       1.52
 Go version:        go1.24.4
 Git commit:        29.1.3-0ubuntu3~22.04.2
 Built:             Wed Apr 29 22:18:59 2026
 OS/Arch:           linux/amd64
 Context:           default

Server:
 Engine:
  Version:          29.1.3
  API version:      1.52 (minimum version 1.44)
  Go version:       go1.24.4
  Git commit:       29.1.3-0ubuntu3~22.04.2
  Built:            Wed Apr 29 22:18:59 2026
  OS/Arch:          linux/amd64
  Experimental:     false
 containerd:
  Version:          2.2.1
  GitCommit:        
 runc:
  Version:          1.3.4-0ubuntu1~22.04.1
  GitCommit:        
 docker-init:
  Version:          0.19.0
  GitCommit:        
ubuntu@microservices-vnic:~$ docker-compose version
docker-compose version 1.29.2, build unknown
docker-py version: 5.0.3
CPython version: 3.10.12
OpenSSL version: OpenSSL 3.0.2 15 Mar 2022
ubuntu@microservices-vnic:~$ 
ubuntu@microservices-vnic:~$ 
ubuntu@microservices-vnic:~$ 
ubuntu@microservices-vnic:~$ cd ~
ubuntu@microservices-vnic:~$ git clone https://github.com/debajit-raha/spring-microservices-lab-backend.git
Cloning into 'spring-microservices-lab-backend'...
Username for 'https://github.com': debajit-raha
Password for 'https://debajit-raha@github.com': 
remote: Invalid username or token. Password authentication is not supported for Git operations.
fatal: Authentication failed for 'https://github.com/debajit-raha/spring-microservices-lab-backend.git/'
ubuntu@microservices-vnic:~$ git clone https://github.com/debajit-raha/spring-microservices-lab-backend.git
Cloning into 'spring-microservices-lab-backend'...
Username for 'https://github.com': debajit.raha@gmail.com
Password for 'https://debajit.raha%40gmail.com@github.com': 
remote: Invalid username or token. Password authentication is not supported for Git operations.
fatal: Authentication failed for 'https://github.com/debajit-raha/spring-microservices-lab-backend.git/'
ubuntu@microservices-vnic:~$ git clone https://github.com/debajit-raha/spring-microservices-lab-backend.git
Cloning into 'spring-microservices-lab-backend'...
remote: Enumerating objects: 502, done.
remote: Counting objects: 100% (502/502), done.
remote: Compressing objects: 100% (276/276), done.
remote: Total 502 (delta 113), reused 491 (delta 102), pack-reused 0 (from 0)
Receiving objects: 100% (502/502), 6.00 MiB | 4.73 MiB/s, done.
Resolving deltas: 100% (113/113), done.
ubuntu@microservices-vnic:~$ cd spring-microservices-lab-backend/
ubuntu@microservices-vnic:~/spring-microservices-lab-backend$ ls
README.md          docker                     examples         mvnw.cmd       readme-docker-compose-aws.md
azure              docker-compose.aws.yml     gateway-service  observability  readme-docker-compose-oracle.md
batch-service      docker-compose.oracle.yml  k8s              order-service  scripts
discovery-service  docs                       mvnw             pom.xml        user-service
ubuntu@microservices-vnic:~/spring-microservices-lab-backend$ 
ubuntu@microservices-vnic:~/spring-microservices-lab-backend$ 
ubuntu@microservices-vnic:~/spring-microservices-lab-backend$ 
ubuntu@microservices-vnic:~/spring-microservices-lab-backend$ 
ubuntu@microservices-vnic:~/spring-microservices-lab-backend$ 
ubuntu@microservices-vnic:~/spring-microservices-lab-backend$ 
ubuntu@microservices-vnic:~/spring-microservices-lab-backend$ 
ubuntu@microservices-vnic:~/spring-microservices-lab-backend$ 
ubuntu@microservices-vnic:~/spring-microservices-lab-backend$ 
ubuntu@microservices-vnic:~/spring-microservices-lab-backend$ 
ubuntu@microservices-vnic:~/spring-microservices-lab-backend$ export DB_PASSWORD=$(openssl rand -base64 32 | tr -dc 'A-Za-z0-9' | head -c 24)
echo "$DB_PASSWORD"

cat > ~/spring-microservices-lab/.env.oracle <<EOF
DB_USER=postgres
DB_PASSWORD=${DB_PASSWORD}
EOF
chmod 600 ~/spring-microservices-lab/.env.oracle
oDeYpZZhxyAXj6cfsaGW2GLm
-bash: /home/ubuntu/spring-microservices-lab/.env.oracle: No such file or directory
chmod: cannot access '/home/ubuntu/spring-microservices-lab/.env.oracle': No such file or directory
ubuntu@microservices-vnic:~/spring-microservices-lab-backend$ export DB_PASSWORD=$(openssl rand -base64 32 | tr -dc 'A-Za-z0-9' | head -c 24)
ubuntu@microservices-vnic:~/spring-microservices-lab-backend$ echo "$DB_PASSWORD"
pj6LzjEHP9VUvksyXQJITFXz
ubuntu@microservices-vnic:~/spring-microservices-lab-backend$ cat > ~/spring-microservices-lab/.env.oracle <<EOF
> DB_USER=postgres
DB_PASSWORD=${DB_PASSWORD}
EOF
-bash: /home/ubuntu/spring-microservices-lab/.env.oracle: No such file or directory
ubuntu@microservices-vnic:~/spring-microservices-lab-backend$ touch .env.oracle
ubuntu@microservices-vnic:~/spring-microservices-lab-backend$ ls
README.md          docker                     examples         mvnw.cmd       readme-docker-compose-aws.md
azure              docker-compose.aws.yml     gateway-service  observability  readme-docker-compose-oracle.md
batch-service      docker-compose.oracle.yml  k8s              order-service  scripts
discovery-service  docs                       mvnw             pom.xml        user-service
ubuntu@microservices-vnic:~/spring-microservices-lab-backend$ ls -a
.            .gitignore  azure                   docker-compose.oracle.yml  mvnw           readme-docker-compose-aws.md
..           .idea       batch-service           docs                       mvnw.cmd       readme-docker-compose-oracle.md
.env.oracle  .mvn        discovery-service       examples                   observability  scripts
.git         .vscode     docker                  gateway-service            order-service  user-service
.github      README.md   docker-compose.aws.yml  k8s                        pom.xml
ubuntu@microservices-vnic:~/spring-microservices-lab-backend$ nano .env.oracle 
ubuntu@microservices-vnic:~/spring-microservices-lab-backend$ nano .env.oracle 
ubuntu@microservices-vnic:~/spring-microservices-lab-backend$ cat > ~/spring-microservices-lab/.env.oracle <<EOF

DB_USER=postgres
DB_PASSWORD=${DB_PASSWORD}
EOF
-bash: /home/ubuntu/spring-microservices-lab/.env.oracle: No such file or directory
ubuntu@microservices-vnic:~/spring-microservices-lab-backend$ chmod 600 ~/spring-microservices-lab/.env.oracle
chmod: cannot access '/home/ubuntu/spring-microservices-lab/.env.oracle': No such file or directory
ubuntu@microservices-vnic:~/spring-microservices-lab-backend$ chmod 600 .env.oracle
ubuntu@microservices-vnic:~/spring-microservices-lab-backend$ Read from remote host 130.210.99.52: Connection reset by peer
Connection to 130.210.99.52 closed.
client_loop: send disconnect: Broken pipe
debajitraha@Debajits-MacBook-Pro ~ % sudo poweroff
Password:
sudo: a password is required
debajitraha@Debajits-MacBook-Pro ~ % ssh -i ~/.ssh/oracle-microservices ubuntu@130.210.99.52                            
Welcome to Ubuntu 22.04.5 LTS (GNU/Linux 6.8.0-1062-oracle x86_64)

 * Documentation:  https://help.ubuntu.com
 * Management:     https://landscape.canonical.com
 * Support:        https://ubuntu.com/pro

 System information as of Fri Dec 11 09:03:50 UTC 2026

  System load:  0.0               Processes:             135
  Usage of /:   6.9% of 48.27GB   Users logged in:       1
  Memory usage: 3%                IPv4 address for ens3: 10.0.0.220
  Swap usage:   0%

 * Canonical Workshop gives developers fast, composable, reproducible, and
   secure developer environments that are perfect for agentic workflows.

   https://ubuntu.com/workshop

Expanded Security Maintenance for Applications is not enabled.

85 updates can be applied immediately.
82 of these updates are standard security updates.
To see these additional updates run: apt list --upgradable

2 additional security updates can be applied with ESM Apps.
Learn more about enabling ESM Apps service at https://ubuntu.com/esm

New release '24.04.5 LTS' available.
Run 'do-release-upgrade' to upgrade to it.


Last login: Fri Dec 11 08:29:51 2026 from 49.37.11.70
ubuntu@microservices-vnic:~$ sudo poweroff
Connection to 130.210.99.52 closed by remote host.
Connection to 130.210.99.52 closed.
debajitraha@Debajits-MacBook-Pro ~ % ssh -i ~/.ssh/oracle-microservices ubuntu@130.210.99.52
ssh: connect to host 130.210.99.52 port 22: Operation timed out
debajitraha@Debajits-MacBook-Pro ~ % 

## logs ended here

=================================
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
