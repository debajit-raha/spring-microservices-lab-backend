
Out of capacity for shape VM.Standard.A1.Flex in availability domain AD-1. Create the instance in a different availability domain or try again later.If you specified a fault domain, try creating the instance without specifying a fault domain. If that doesn’t work, please try again later.Learn more about host capacity.
This is a temporary OCI host-capacity issue, not a configuration or account error. The selected capacity for VM.Standard.A1.Flex is unavailable in AD-1, possibly for the selected fault domain.

Try these steps in the Create Instance page:

Under Placement, select a different availability domain, if one is available.
Open Advanced options and leave Fault domain unset so OCI can choose placement automatically.
Retry after a few minutes; capacity can change as hosts are released.
If you specified a large flexible shape, reduce the requested OCPUs or memory and retry.
If the error persists, try another compatible shape, noting that it may not qualify for Always Free usage.
You can also check capacity before launching with OCI’s Compute Capacity Report for VM.Standard.A1.Flex in each availability domain.

Because your Console is currently using region ap-mumbai-1, switching availability domains within that region is the first option. If AD-1 is the only available domain, leave the fault domain blank and retry later.

Sources:

https://docs.oracle.com/en-us/iaas/Content/Compute/Tasks/troubleshooting-out-of-host-capacity.htm
https://docs.oracle.com/en-us/iaas/Content/Compute/Tasks/launchinginstance.htm
https://docs.oracle.com/en-us/iaas/Content/Compute/known-issues.htm
https://docs.oracle.com/en-us/iaas/Content/FreeTier/freetier_topic-Always_Free_Resources.htm
ubuntu@microservices-vnic:~$ hostname -I

10.0.0.220

ubuntu@microservices-vnic:~$ sudo ufw status || true

Status: inactive

ubuntu@microservices-vnic:~$

how to make it active
On the Ubuntu instance, configure the required rules first—especially SSH—then enable UFW:

# Check the current SSH port
sudo ss -tlnp | grep ssh

# Allow SSH on the default port
sudo ufw allow 22/tcp

# Optional: allow application ports
# sudo ufw allow 80/tcp
# sudo ufw allow 443/tcp
# sudo ufw allow 8080/tcp

# Enable UFW
sudo ufw enable

# Verify
sudo ufw status verbose
You should see:

Status: active
If SSH uses a non-default port, allow that port instead, for example:

sudo ufw allow 2222/tcp
Before enabling UFW over an SSH session, always allow your SSH port first to avoid locking yourself out. Also ensure the same ports are allowed in the OCI security list or network security group attached to the instance’s VNIC; UFW alone does not permit traffic blocked by OCI networking rules.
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

ubuntu@microservices-vnic:~$

what is icmp host prohibited  and why rejects explain
REJECT --reject-with icmp-host-prohibited means:

REJECT: actively refuse the packet.
icmp-host-prohibited: send an ICMP response telling the sender that the host is administratively blocking the traffic.
For example, when a client connects to a blocked TCP port, it may receive a connection-refused or host-prohibited response instead of simply timing out. This is different from DROP, which silently discards packets.

Important issue in your rules

Your rules are evaluated from top to bottom, and the first matching rule wins:

3 ACCEPT all -- 0.0.0.0/0  0.0.0.0/0
This accepts all IPv4 traffic, so rule 5 is normally never reached:

5 REJECT all ... reject-with icmp-host-prohibited
Therefore, your current effective order is approximately:

Allow established connections.
Allow ICMP.
Allow everything.
The reject rule is unreachable.
Rules for ports 8083 through 8080 are also unreachable because they appear after the reject rule.
You can confirm this by checking packet counters:

sudo iptables -L INPUT -n -v --line-numbers
If rule 3 has increasing packet counts, it is permitting the traffic before any later rule is evaluated.

Safer intended rule order

If you want a default-deny firewall that permits SSH and your application ports, the general order should be:

Allow established/related traffic
Allow loopback traffic
Allow required ICMP
Allow SSH
Allow required application ports
Reject or drop everything else
For example, first inspect the current rules and SSH port:

sudo ss -tlnp
sudo iptables -S INPUT
Do not delete or reorder rules remotely until you have confirmed that SSH is explicitly allowed. Otherwise, you could disconnect yourself.

Also note that these rules are separate from OCI networking. The OCI VCN security list or network security group must also allow the required ingress ports. Both OCI networking and the Ubuntu firewall must permit the traffic.
How to confirm always Rules for ports 8083 through 8080 are always reachable already ingres applied but i need it to reachable in ubuntua also not reject now tell me the proper ordered commands
Your current rule order has a problem:

3 ACCEPT all
5 REJECT all
6–9 ACCEPT ports 8083–8080
Rule 3 already allows everything, while rules 6–9 are unreachable because rule 5 rejects traffic first. Use the following safe sequence to place the application rules before the reject rule.

1. Back up the current rules
sudo iptables-save | sudo tee ~/iptables-backup-$(date +%F-%H%M%S).rules >/dev/null
2. Insert the application rules before the current reject rule
Because your reject rule is currently line 5, run these in this order:

sudo iptables -I INPUT 5 -p tcp --dport 8083 -m conntrack --ctstate NEW -j ACCEPT
sudo iptables -I INPUT 5 -p tcp --dport 8082 -m conntrack --ctstate NEW -j ACCEPT
sudo iptables -I INPUT 5 -p tcp --dport 8081 -m conntrack --ctstate NEW -j ACCEPT
sudo iptables -I INPUT 5 -p tcp --dport 8080 -m conntrack --ctstate NEW -j ACCEPT
Inserting each rule at position 5 results in the final order:

8080
8081
8082
8083
REJECT
3. Remove the overly broad ACCEPT all rule
Your rule 3 currently permits all IPv4 traffic. After the port rules have been inserted, remove that exact broad rule:

sudo iptables -D INPUT -j ACCEPT
Do not run this command before inserting the required rules.

4. Verify the resulting order
sudo iptables -L INPUT -n -v --line-numbers
The important part should look similar to:

ACCEPT  all  --  0.0.0.0/0  0.0.0.0/0  state RELATED,ESTABLISHED
ACCEPT  icmp --  0.0.0.0/0  0.0.0.0/0
ACCEPT  tcp  --  0.0.0.0/0  0.0.0.0/0  tcp dpt:22
ACCEPT  tcp  --  0.0.0.0/0  0.0.0.0/0  tcp dpt:8080
ACCEPT  tcp  --  0.0.0.0/0  0.0.0.0/0  tcp dpt:8081
ACCEPT  tcp  --  0.0.0.0/0  0.0.0.0/0  tcp dpt:8082
ACCEPT  tcp  --  0.0.0.0/0  0.0.0.0/0  tcp dpt:8083
REJECT  all  --  0.0.0.0/0  0.0.0.0/0
The REJECT rule should be after the allowed ports. Any rules below REJECT will not be reached.

5. Confirm the applications are listening
Firewall rules cannot make a port reachable if no application is listening:

sudo ss -lntp | grep -E ':(8080|8081|8082|8083)\b'
You should see services listening on 0.0.0.0:8080, 0.0.0.0:8081, etc., or on the instance’s private IP. If they listen only on 127.0.0.1, remote clients cannot connect.

Test locally:

for port in 8080 8081 8082 8083; do
  nc -vz 127.0.0.1 "$port"
done
Test remotely from another machine:

nc -vz <instance-public-ip> 8080
nc -vz <instance-public-ip> 8081
nc -vz <instance-public-ip> 8082
nc -vz <instance-public-ip> 8083
OCI must also allow TCP ports 8080–8083 in the attached security list or network security group. Both OCI ingress rules and the Ubuntu firewall must allow the traffic.

Because UFW is currently inactive, these iptables rules are being managed directly. Do not enable UFW unless you intend to move firewall management to UFW.
I applied all these rules

sudo iptables -I INPUT 5 -p tcp --dport 8083 -m conntrack --ctstate NEW -j ACCEPT

sudo iptables -I INPUT 5 -p tcp --dport 8082 -m conntrack --ctstate NEW -j ACCEPT

sudo iptables -I INPUT 5 -p tcp --dport 8081 -m conntrack --ctstate NEW -j ACCEPT

sudo iptables -I INPUT 5 -p tcp --dport 8080 -m conntrack --ctstate NEW -j ACCEPT

Now see the detailes

=======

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
Your firewall rules are now ordered correctly for ports 8080–8083.

However, the services are not listening on those ports. The key evidence is:

sudo ss -lntp | grep ...
returned nothing, and local tests returned:

Connection refused
That means the connection reached the machine, but no application has opened those ports. This is not currently an iptables rejection problem.

Current firewall status

These rules are correct and above the reject rule:

5  ACCEPT tcp ... tcp dpt:8080
6  ACCEPT tcp ... tcp dpt:8081
7  ACCEPT tcp ... tcp dpt:8082
8  ACCEPT tcp ... tcp dpt:8083
9  REJECT all ... icmp-host-prohibited
The rules at lines 10–13 are duplicates and are never reached because line 9 rejects first. They can be removed later, but they are not causing the current issue.

1. Check whether the application or containers are running

If you use Docker:

sudo docker ps
sudo docker ps -a
Check published ports:

sudo docker ps --format 'table {{.Names}}\t{{.Status}}\t{{.Ports}}'
You need to see mappings similar to:

0.0.0.0:8080->8080/tcp
0.0.0.0:8081->8081/tcp
0.0.0.0:8082->8082/tcp
0.0.0.0:8083->8083/tcp
If containers are stopped, inspect their logs:

sudo docker logs <container-name> --tail 100
If you use Docker Compose:

sudo docker compose ps
sudo docker compose logs --tail 100
Your Compose file needs a ports section, for example:

services:
  app:
    ports:
      - "8080:8080"
For the four applications, use the appropriate mappings:

ports:
  - "8080:8080"
  - "8081:8081"
  - "8082:8082"
  - "8083:8083"
The application inside each container must also listen on 0.0.0.0, not only 127.0.0.1.

2. Check systemd services

If these are systemd applications:

sudo systemctl --type=service --state=running
Find processes and listening sockets:

sudo ss -lntp
sudo ps aux --sort=-%cpu | head
Check common service names:

sudo systemctl status nginx
sudo systemctl status docker
Use the actual service name if your microservices have separate systemd units:

sudo systemctl status <service-name>
sudo journalctl -u <service-name> -n 100 --no-pager
3. Confirm ports after starting the applications

Run:

sudo ss -lntp | grep -E ':(8080|8081|8082|8083)\b'
You should see entries such as:

LISTEN 0 128 0.0.0.0:8080 ...
LISTEN 0 128 0.0.0.0:8081 ...
Then test locally again:

for port in 8080 8081 8082 8083; do
  nc -vz 127.0.0.1 "$port"
done
Do not test from the public IP until the local tests succeed.

4. Optional: remove the unreachable duplicate rules

After confirming the current rules, remove the old duplicate rules by exact specification:

sudo iptables -D INPUT -p tcp --dport 8083 -m conntrack --ctstate NEW -j ACCEPT
sudo iptables -D INPUT -p tcp --dport 8082 -m conntrack --ctstate NEW -j ACCEPT
sudo iptables -D INPUT -p tcp --dport 8081 -m conntrack --ctstate NEW -j ACCEPT
sudo iptables -D INPUT -p tcp --dport 8080 -m conntrack --ctstate NEW -j ACCEPT
Because identical rules exist twice, these commands remove one matching copy at a time. Verify afterward:

sudo iptables -L INPUT -n -v --line-numbers
Your immediate issue is therefore:

OCI ingress: likely allowed
Ubuntu iptables: ports allowed
Application listener: missing
Start or configure the applications so they listen on 8080–8083, then test again.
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

what is the reason Failed to enable unit: Unit file docker.service does not exist.
The error occurred because this command did not complete:

sudo apt-get install -y docker.io docker-compose-plugin git
On Ubuntu 22.04 (jammy), docker-compose-plugin is not available in your currently configured Ubuntu repositories. Because apt-get failed, Docker was not installed, so the docker.service unit does not exist:

Failed to enable unit: Unit file docker.service does not exist.
Install the Ubuntu packages using docker-compose instead:

sudo apt-get update
sudo apt-get install -y docker.io docker-compose git
Then start Docker:

sudo systemctl enable --now docker
Verify it:

sudo systemctl status docker --no-pager
sudo docker version
docker-compose version
You should use the Compose command with a hyphen:

sudo docker-compose up -d
If you want to run Docker without sudo:

sudo usermod -aG docker "$USER"
Then log out and log back in, or apply the group change for the current shell:

newgrp docker
Verify:

docker ps
After starting your containers, check whether they publish ports 8080–8083:

sudo docker ps --format 'table {{.Names}}\t{{.Status}}\t{{.Ports}}'
You need port mappings similar to:

0.0.0.0:8080->8080/tcp
0.0.0.0:8081->8081/tcp
0.0.0.0:8082->8082/tcp
0.0.0.0:8083->8083/tcp
Then verify the host listeners:

sudo ss -lntp | grep -E ':(8080|8081|8082|8083)\b'
If your Compose file specifically requires the newer docker compose command rather than docker-compose, Docker’s official repository must be configured separately.
If i want to shutdown vm and later start what should i do ?
You can shut down and start the OCI VM in either of these ways.

Option 1: OCI Console
Open the instance page in the OCI Console.
Click Stop.
Choose Graceful shutdown if available.
Confirm and wait until the instance state becomes Stopped.
Later:

Return to the same instance page.
Click Start.
Wait until the state becomes Running.
Connect again using SSH.
The public IP may change after stopping and starting unless the instance uses a reserved public IP. If your applications are accessed through the public IP, check the IP after restarting.

Option 2: Shut down from Ubuntu
From your SSH session:

sudo shutdown -h now
or:

sudo poweroff
Your SSH session will disconnect. Then use the OCI Console to start the instance again.

Important distinction
Do not choose Terminate. Terminating the instance deletes it and may delete its boot volume depending on the selected options.

Use:

Stop — temporarily shut down the VM
Start — power it on again
Terminate — permanently delete the VM
After starting it again, verify Docker and your services:

sudo systemctl status docker --no-pager
sudo docker ps
sudo ss -lntp | grep -E ':(8080|8081|8082|8083)\b'
If Docker is installed but not automatically running, start it with:

sudo systemctl enable --now docker
Stopping the VM generally stops compute usage charges, but attached boot and block volumes can continue to incur storage charges.
Tell me options not to spend money or 0 cost . Is stop works? or terminate?
For the lowest possible cost:

Best option: Stop the VM
Use Stop in the OCI Console, not just sudo poweroff inside Ubuntu.

For a normal VM.Standard or VM.Optimized shape, stopping from OCI generally pauses compute billing. You can start it later without recreating the VM.

Recommended process:

From Ubuntu, optionally shut down gracefully:

sudo poweroff
In OCI Console, open the instance and click Stop.

Confirm Graceful shutdown if offered.

Verify the instance state is Stopped.

To use it again, click Start in the OCI Console.

Important

Stopping is not guaranteed to mean zero cost in every situation. Check for:

Boot or block volumes
Reserved public IPs
Load balancers
Autonomous resources, databases, gateways, or other resources
Shapes such as GPU, Dense I/O, bare metal, or HPC
For Standard and Optimized VM shapes, OCI states that stopping pauses billing for the compute resources and boot volume. Other resources can still incur charges.

Terminate: only if you no longer need the VM
Terminate deletes the VM. It is the strongest option for eliminating compute charges, but it can also destroy your server.

When terminating, choose:

Permanently delete the boot volume if you do not need the VM or its data.
Delete any unattached block volumes you no longer need.
Delete a reserved public IP if you created one and no longer need it.
If you preserve the boot volume, storage charges may continue and the VM cannot be restored exactly as a running instance without creating a new instance.

Practical recommendation for your case
Since you want to start the same microservices VM later:

Stop the instance from the OCI Console. Do not terminate it.
Before stopping, save your application code and configuration externally if they are important. After restarting, verify:

sudo systemctl status docker --no-pager
sudo docker ps
If Docker is not running:

sudo systemctl enable --now docker
Also note that an ephemeral public IP can change after a stop/start cycle. A reserved public IP remains associated, but you should check whether it has any applicable charge.

Sources:

https://docs.oracle.com/en-us/iaas/Content/Compute/Tasks/resource-billing-stopped-instances.htm
https://docs.oracle.com/en-us/iaas/Content/Compute/Tasks/restartinginstance-stop-instance.htm
https://docs.oracle.com/en-us/iaas/Content/Compute/Tasks/terminatinginstance.htm
https://docs.oracle.com/en-us/iaas/Content/Block/Tasks/delete-bv-boot-volume.htm