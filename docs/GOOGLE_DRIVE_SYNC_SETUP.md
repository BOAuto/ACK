# Ack / BOS — Private Google Drive Sync Setup (Zero Server Bill)

This guide explains how to connect all Ack BOS mobile users to **your own Google Drive** (`My Drive / Ack / ...`) **without giving users access to your Google Drive UI or Google Cloud billing**.

## How Security & Folder Isolation Work

- **100% Free:** Uses Google Apps Script Web App (`Code.gs`) running under your Google account quota. Zero Google Cloud Console / billing project needed.
- **Zero Drive Exposure:** Users never log in with Google OAuth and never see your Drive folders or links. Files are created `PRIVATE` (`DriveApp.Permission.NONE`) and served only as authenticated bytes (`downloadFile`) inside the Ack app.
- **HMAC-SHA256 + Session Auth:** Every request is signed with an app-only secret (`BOS_APP_SECRET`) + fresh timestamp + single-use nonce + per-user signed `sessionToken`.
- **Automatic Directory Layout:**
  ```text
  My Drive / Ack /
    _bos_state /
      master_store.json           (canonical BOS store locked via LockService)
      users /
        <phone>.json              (per-user filtered custody view)
    <SEGMENT> /                   (e.g. BLR, MUM, PUN, ...)
      <FY> /                      (last 5 chars of doc no, e.g. 25-26, 26-27)
        INV /                     (Acknowledgement PDFs/images when Invoice present)
        DC /                      (Acknowledgement PDFs/images when only DC present)
        DOCKETS /                 (Scanned Courier Docket photos)
  ```

---

## Step-by-Step Setup (5 Minutes)

1. **Create the Google Apps Script Project**
   - Open [script.google.com](https://script.google.com) signed into the Google account whose Google Drive should store `My Drive/Ack`.
   - Click **New Project** and rename it `Ack BOS Drive Sync`.
   - Delete the starter `myFunction` and paste the entire contents of [`docs/apps_script/Code.gs`](./apps_script/Code.gs).
   - Click **Save** (`Ctrl+S`).

2. **Configure `BOS_APP_SECRET` in Script Properties**
   - Click **Project Settings** (gear icon on the left sidebar).
   - Scroll to **Script Properties** -> **Add script property**:
     - **Property:** `BOS_APP_SECRET`
     - **Value:** Generate a strong random secret (at least 32 characters, e.g. `openssl rand -hex 32` or a password generator). Copy this exact value — you will enter it into the app or GitHub Actions Secrets.
   - *(Optional)* Add `ACK_ROOT_FOLDER_NAME` = `Ack` (defaults to `Ack` automatically).
   - Click **Save script properties**.

3. **Authorize Drive Access Once (As Owner)**
   - Switch back to **Editor**, select function `handlePing_` from the toolbar dropdown, and click **Run**.
   - Google prompts **"Authorization required" -> Review Permissions -> Choose your account -> Advanced -> Go to Ack BOS Drive Sync (unsafe) -> Allow**.
   - This creates `My Drive/Ack/_bos_state/` on first use.

4. **Deploy as a Web App**
   - Click **Deploy -> New deployment**.
   - Type: **Web app**.
   - Description: `Ack BOS v1`.
   - **Execute as:** `Me (your-email@gmail.com)`
   - **Who has access:** `Anyone` *(safe because `doPost` verifies HMAC-SHA256 `BOS_APP_SECRET`, timestamp, nonce, and per-user `sessionToken`)*.
   - Click **Deploy** and copy the **Web app URL** (`https://script.google.com/macros/s/.../exec`).

5. **Connect the Ack Android App (Two Options)**
   - **Option A — Configure via SuperUser inside the App (Instant Testing / Key Rotation):**
     1. Log in as SuperUser (`8792879325` / passcode `0000` initially).
     2. Tap **Cloud Drive Sync Setup & Sync Now**.
     3. Paste your **Apps Script Web App URL** and **App Secret**, then tap **Test Connection & Sync Now**.
   - **Option B — Pre-bake at Build Time (Recommended for Production APK Distribution):**
     1. In your GitHub repo **Settings -> Secrets and variables -> Actions**, add repository secrets:
        - `BOS_SYNC_URL` = your Web App `/exec` URL
        - `BOS_APP_SECRET` = the exact `BOS_APP_SECRET` set in Script Properties
     2. Trigger the **Build BOS (Ack) APK** workflow. All installed APKs connect automatically on login without manual setup.
