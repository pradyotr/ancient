# Deploy the backend (Oracle Cloud, free)

The backend runs on an Oracle Cloud **Always Free** Ampere VM. It costs nothing if you stay inside the free limits.

## 1. Create the account

1. Sign up at <https://signup.cloud.oracle.com>. Oracle asks for a card to check your identity. It is not charged.
2. Pick a home region that is close to you, for example **India West (Mumbai)** or **India South (Hyderabad)**. You can't change it later.
3. After the account is active, go to **Billing → Upgrade and manage payment** and upgrade to **Pay As You Go**.
   - You still pay nothing while you stay inside the Always Free limits.
   - On a free (trial) account, Oracle stops VMs that look idle for 7 days. This app is idle most of the time, so without the upgrade the VM can be reclaimed.
4. Go to **Billing → Budgets** and create a budget of $1 with an email alert, so you hear about any charge.

## 2. Create the VM

1. **Compute → Instances → Create instance**.
2. Image: **Canonical Ubuntu 24.04**. Shape: **Ampere → VM.Standard.A1.Flex**, 2 OCPU and 12 GB memory. Up to 4 OCPU and 24 GB are free.
3. Download the SSH private key that Oracle offers.
4. Create. If you get "Out of capacity", try again later or pick another availability domain.
5. Open the instance's subnet → **Security List → Add Ingress Rules**: source `0.0.0.0/0`, TCP, destination ports `80,443`.

## 3. Install the backend

From Windows (PowerShell), with the VM's public IP:

```
scp -i path\to\key deploy\* ubuntu@<IP>:~/ancient/
ssh -i path\to\key ubuntu@<IP>
cd ancient && bash setup.sh
```

`setup.sh` installs Docker, opens ports 80 and 443 in the VM firewall, creates a random token and starts the server behind Caddy with HTTPS. The hostname is `<ip-with-dashes>.sslip.io`, which needs no domain or DNS setup.

At the end it prints the **Server** and **Token**. Enter them in the app.

## Update

GitHub Actions builds a new image on every push to `main` that changes `server/`. On the VM:

```
cd ancient && bash update.sh
```

## Run it on this PC instead (for testing)

```
docker build -t ancient-server:dev server
docker run -d --name ancient-dev -p 8080:8080 -e API_TOKEN=<at-least-16-chars> -v ancient-data:/data --user 0 ancient-server:dev
```

The phone can't reach `localhost`. Use a temporary tunnel such as `cloudflared tunnel --url http://localhost:8080` and enter the URL it prints.

## Rank trends (STRATZ)

The Trends page in the Heroes tab uses the STRATZ API. Get a token at https://stratz.com/api
(log in with Steam), then add it to `~/ancient/.env` on the VM and restart:

```
echo 'STRATZ_TOKEN=<token>' >> ~/ancient/.env
cd ~/ancient && sudo docker compose up -d
```

Without the token the server runs normally and the Trends page shows an error. STRATZ answers
are cached on disk for 6 hours (hero list) and 12 hours (one hero).
