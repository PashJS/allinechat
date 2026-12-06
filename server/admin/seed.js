"use strict";
// One-time admin enrollment CLI:  node server/admin/seed.js
//
// Creates an admin account (first one = superadmin) and walks TOTP enrollment.
// There is intentionally NO public signup endpoint — new admins are created
// here or, later, by an existing superadmin from inside the panel.

const readline = require("readline");
const cfg = require("./config");
const C = require("./cryptoutil");
const store = require("./store");

function question(query, hidden) {
  return new Promise((resolve) => {
    const rl = readline.createInterface({ input: process.stdin, output: process.stdout });
    rl.stmuted = false;
    rl._writeToOutput = function (s) { rl.output.write(rl.stmuted ? "*" : s); };
    rl.question(query, (ans) => { rl.close(); if (hidden) process.stdout.write("\n"); resolve(ans.trim()); });
    if (hidden) rl.stmuted = true;
  });
}

(async function main() {
  console.log("\n  Alline 360 — create an account\n");

  const existing = store.getAdmins();
  let username = "";
  while (!username) {
    username = (await question("  Username: ")).toLowerCase();
    if (!/^[a-z0-9_.-]{3,32}$/.test(username)) { console.log("  → 3–32 chars: a-z 0-9 _ . -"); username = ""; continue; }
    if (store.findAdminByUsername(username)) { console.log("  → that username already exists"); username = ""; }
  }

  let password = "";
  while (password.length < 10) {
    password = await question("  Password (min 10 chars): ", true);
    if (password.length < 10) console.log("  → too short");
  }
  const confirm = await question("  Confirm password: ", true);
  if (confirm !== password) { console.log("  → passwords don't match. Aborting."); process.exit(1); }

  // Role: first account must be superadmin; later ones can be lower.
  let role = "superadmin";
  if (existing.length > 0) {
    const r = (await question("  Role [viewer|moderator|superadmin] (default superadmin): ")).toLowerCase();
    if (cfg.ROLES.includes(r)) role = r;
  }

  // TOTP enrollment (optional — but strongly recommended).
  let totpEnabled = false;
  let totpSecretEnc = null;
  const wantTotp = (await question("  Set up an authenticator app (TOTP)? Strongly recommended. [Y/n]: ")).toLowerCase();
  if (wantTotp !== "n" && wantTotp !== "no") {
    const secret = C.totpNewSecret();
    const uri = C.totpUri(secret, username, cfg.ISSUER);
    console.log("\n  Add this to any authenticator — no phone required. Works with a manual key:");
    console.log("    • Desktop: Bitwarden / KeePassXC / 1Password  (paste the manual key)");
    console.log("    • Server : oathtool --totp -b \"" + secret + "\"");
    console.log("    Manual key : " + secret);
    console.log("    otpauth    : " + uri + "\n");
    let verified = false;
    for (let i = 0; i < 3 && !verified; i++) {
      const code = await question("  Enter the current 6-digit code to confirm: ");
      verified = C.totpVerify(secret, code, 1);
      if (!verified) console.log("  → didn't match, try again");
    }
    if (!verified) { console.log("  → could not verify TOTP. Aborting."); process.exit(1); }
    totpEnabled = true;
    totpSecretEnc = C.aesEncrypt(secret, cfg.secrets.aesKey);
  } else {
    console.log("\n  ⚠  Password-only account (no 2FA).");
    console.log("     This is safe ONLY if the panel is reached over an SSH tunnel / VPN /");
    console.log("     IP allowlist. Never expose a password-only panel to the public internet.\n");
  }

  store.addAdmin({
    id: store.newId(),
    username,
    passwordHash: C.hashPassword(password),
    totpSecretEnc,
    totpEnabled,
    role,
    failedAttempts: 0,
    lockedUntil: null,
    createdAt: new Date().toISOString(),
    lastLoginAt: null,
    lastLoginIp: null,
  });

  console.log(`\n  ✓ Created ${role} "${username}". Start the panel with: node server/admin/server.js\n`);
  process.exit(0);
})();
