# UrbanClay Sales app: setup guide

The app records and understands every sales call and WhatsApp message, writes a sales note for each one, tells the salesperson what to do next, and alerts them when a client is waiting for a reply.

It has three parts:

| Part | Where it runs | Cost |
| --- | --- | --- |
| **Android app** | Each salesperson's phone | Free |
| **Database** (Supabase) | Online, Mumbai region | Free plan |
| **Office AI** (Whisper + Llama) | One office Windows PC that stays on in working hours | Free |

Recordings and nightly backups are stored on the office PC. Supabase only holds text and passes audio through, so it stays inside the free plan.

**You will need:** about 1 hour, a Gmail or work email for the accounts, and an office PC with **16 GB RAM** (an NVIDIA graphics card makes it faster but is not required).

---

## Step 1. Create the database (10 minutes)

1. Go to **supabase.com** → Start your project → sign up.
2. **New project**: name `urbanclay-sales`, choose a strong database password (save it), region **Mumbai (ap-south-1)**, plan **Free**.
3. When it's ready, open **SQL Editor → New query**, paste everything from `supabase/schema.sql`, and click **Run**. You should see "Success". (Already ran an older `schema.sql`? Run `supabase/update_01_whatsapp_privacy.sql` instead.)
4. Open **Authentication → Sign In / Providers → Email** and turn **off** "Allow new users to sign up". Only you can add team members.

## Step 2. Add your team (5 minutes)

1. **Authentication → Users → Add user → Create new user**: enter each salesperson's email and a password, tick **Auto confirm user**.
2. Then in **SQL Editor**, run this once per person (change the email, name and role):

```sql
insert into team (id, name, role)
select id, 'Rahul', 'sales' from auth.users where email = 'rahul@claytile.in';
```

Use `'manager'` instead of `'sales'` for anyone who should see every client.

## Step 3. Copy your keys

In Supabase open **Project Settings → API Keys** and keep this page open. You need:

- **Project URL**, like `https://abcd.supabase.co`
- **Publishable key** (`sb_publishable_...`): goes into the app. Safe to put in the app.
- **Secret key** (`sb_secret_...`): goes ONLY on the office PC. Never share it or paste it in a chat.

You do **not** need the database password, connection strings, Prisma, Next.js or the MCP setup shown on Supabase's "Connect" page.

## Step 4. Set up the office AI PC (20 minutes + download time)

1. Install **Python 3.12** from python.org. On the first screen tick **Add python.exe to PATH**.
2. Install **Ollama** from ollama.com.
3. Copy the `worker` folder to the PC, for example `C:\UrbanClay\worker`.
4. Double-click **`setup_worker.bat`**. It installs everything and downloads the Llama model (about 5 GB) and, on first run, the Whisper model.
5. Open **`.env`** in Notepad. The Project URL is already filled in. Paste your **Secret key** (`sb_secret_...`), then save.
6. Double-click **`start_worker.bat`**. You should see `UrbanClay worker started`.
7. To start it automatically: press `Win + R`, type `shell:startup`, and put a shortcut to `start_worker.bat` in that folder.
8. In Windows power settings, set **Sleep: Never** while plugged in.

**Using a Mac (Apple Silicon) instead:** double-click `setup_mac.command`, paste the secret key into `.env` when it opens, then double-click `install_autostart_mac.command`. The AI then starts by itself at every login and keeps the Mac awake on power. `stop_mac.command` turns it off.

## Step 5. Build the Android app (10 minutes)

1. Sign up at **github.com** (free).
2. Create a **New repository**, name it `urbanclay-sales`, set it to **Private**, and create it.
3. Click **uploading an existing file** and drag in everything from this folder, including the hidden `.github` folder. Then click **Commit**.
   - Tip: if the `.github` folder doesn't show, enable "Show hidden files" in Windows Explorer → View.
4. No secrets needed: your Supabase address and publishable key are already built into the app.
5. Open **Actions → Build Android app → Run workflow**. It takes about 6–8 minutes.
6. When it's green, open **Releases** (right side of the repo page) and download **UrbanClaySales-1.0.x.apk**.

## Step 6. Install on each phone (5 minutes per phone)

1. Send the APK to the phone (WhatsApp it to yourself, or use Google Drive).
2. Tap it → allow **Install unknown apps** when asked → **Install**.
3. Open **UrbanClay Sales** and sign in with the email and password from Step 2.
4. The **Phone setup** screen opens. Do all 4 steps:
   1. Turn on automatic call recording in the phone's dialer.
   2. Allow calls, contacts, audio files, microphone and notifications.
   3. Turn on **Notification access** for UrbanClay Sales (this captures WhatsApp messages).
   4. Set battery to **Unrestricted** so the app keeps working in the background.

## Step 7. Connect Zoho CRM (optional, 15 minutes, needs a Zoho admin)

Until you do this, everything works inside the app; Zoho just isn't updated.

1. In Zoho CRM **Setup → Customization → Modules → Leads**, add fields: `AI Stage` (picklist with the 10 stages), `AI Lead Score` (number), `AI Heat` (picklist Hot/Warm/Cold), `Next Decision` (single line). Note each field's **API name**.
2. Go to **api-console.zoho.in → Add Client → Self Client → Create**.
3. In **Generate Code** enter scope `ZohoCRM.modules.ALL,ZohoCRM.settings.READ`, duration 10 minutes, then **Create**. Copy the code.
4. On the office PC, open a command prompt in the worker folder and run: `.venv\Scripts\python zoho_connect.py`. Paste the Client ID, Client Secret and code.
5. Paste the 3 printed lines into `.env`, set `ZOHO_ENABLED=true`, and fill the four `ZOHO_FIELD_...` lines with the API names from point 1. Restart the worker.

## Step 8. Add your rates

Open `worker/catalog.yaml` on the office PC and fill `rate_per_sqft:` for each series. Until then, quotes show the website price range marked "indicative". You don't need to restart the worker after editing.

## Step 9. Test it

1. Make a 2–3 minute role-play call from a salesperson's phone (one person acts as a client asking about a façade).
2. Open the app and tap the refresh icon. You'll see "1 conversation being analysed".
3. After about 3–10 minutes the call card appears: summary, best product, quote, next step.
4. Send a WhatsApp message to the salesperson's phone from another number and don't reply. After 30 minutes (in working hours) the phone shows "… is waiting for your reply" with a suggested reply.

---

## Day to day

- **Calls:** nothing to do. The app picks up each recorded call within 15 minutes, or immediately when the app is opened.
- **WhatsApp calls:** after the call, tap **Add WhatsApp call note** and speak for up to 2 minutes.
- **Full WhatsApp chats:** in WhatsApp open the chat → ⋮ → More → **Export chat** → Without media → choose **UrbanClay Sales**.
- **Every call card:** check it, then **Confirm & save**. The stage changes and Zoho is updated only after you confirm.
- **New client who hasn't called yet:** tap **+** on the home screen and add their name and number, so their WhatsApp messages are captured from the first one.
- **Personal contact captured by mistake:** tap **Not a client** on the waiting list or at the bottom of their client file. They're never captured again, and their saved messages are deleted.

## Whose calls and messages are saved

| Who | Saved? |
| --- | --- |
| Existing clients (by number or saved name) | Yes |
| Numbers not saved in the phone (usually new enquiries) | Yes |
| Saved contacts who are not clients (family, friends) | Never |
| Anyone marked **Not a client** | Never, and earlier messages are deleted |
| WhatsApp group chats | Never |

## Settings you can change (worker/.env)

| Setting | Default | Meaning |
| --- | --- | --- |
| `REPLY_ALERT_MINUTES` | 30 | Alert when a client message is unanswered this long |
| `OVERDUE_MINUTES` | 120 | Mark as overdue |
| `WORK_START_HOUR` / `WORK_END_HOUR` | 9 / 20 | No alerts outside these hours |
| `WORK_DAYS` | 0,1,2,3,4,5 | Monday=0 … Saturday=5 |
| `AUDIO_KEEP_DAYS` | 90 | Recordings older than this are deleted from the PC |
| `WHISPER_MODEL` | large-v3-turbo | Use `medium` on a slow PC |
| `LLM_MODEL` | llama3.1:8b | Any model installed in Ollama |

**Switching to an online AI later:** change `LLM_BASE_URL`, `LLM_API_KEY` and `LLM_MODEL` to any OpenAI-compatible service and restart the worker. Nothing else changes.

## Where things are

- `worker/worker.log`: what the office AI did and any errors
- `worker/archive/`: call recordings by year and month
- `worker/backups/`: nightly copy of all data (last 30 days)

## Troubleshooting

| Problem | Fix |
| --- | --- |
| Calls don't appear | Check the dialer is recording calls automatically; open the app once; check Phone setup steps 2 and 4 |
| A call card says "failed" | See `worker.log`. Usually the worker PC was off; in Supabase Table Editor set that row's `status` back to `uploaded` |
| WhatsApp messages not captured | Phone setup step 3 (Notification access); WhatsApp notifications must be on |
| Very slow analysis | Set `WHISPER_MODEL=medium`, or use a PC with an NVIDIA graphics card |
| Supabase project paused | Free projects pause only after a week with no activity; open the Supabase dashboard and click Restore |

## Privacy

Clients must be told that calls are recorded. Keep the secret key only on the office PC. Recordings never leave your office PC and Supabase. If you switch to an online AI, transcripts are sent to that provider.
