// Login / create-account page logic.

// Already signed in? Skip straight to the home screen. Covers both legacy
// Bearer sessions and fresh cookie-auth sessions (which store the user but no
// token).
// "Add account" comes here on purpose, still signed in.
const addingAccount = /[?&]add=1\b/.test(location.search) && API.loggedIn();
// "/" shows the app only with the session cookie (its readable CSRF twin
// marks it); an older token-only session goes to /app instead of landing on
// the welcome page.
// "Sign in" on btw.allinechat.com lands here with ?next=btw. That host can't
// read this one's session, so once signed in we mint a single-use code and
// hand it back; btw trades it for its own session. Only this one destination
// is accepted — never an arbitrary URL from the query string.
const nextBtw = /[?&]next=btw(?:&|$)/.test(location.search);
async function toBtw() {
  try {
    const r = await API.postAuth("/btw/v1/handoff", {});
    location.replace("https://btw.allinechat.com/?c=" + encodeURIComponent(r.code));
  } catch (e) {
    location.replace("https://btw.allinechat.com/");
  }
}

if (API.loggedIn() && !addingAccount) {
  if (nextBtw) toBtw();
  else location.replace(/(?:^|;\s*)alline_csrf=/.test(document.cookie) ? "/" : "/app");
}

// The new session rides the cookie. A legacy Bearer token would outrank it.
function enter(data) {
  if (addingAccount) localStorage.removeItem(API.TOKEN_KEY);
  API.setSession(data.token, data.user);
  if (nextBtw) { toBtw(); return; }
  location.replace("/");
}

const formLogin = document.getElementById("form-login");
const formRegister = document.getElementById("form-register");
const footLogin = document.getElementById("foot-login");
const footRegister = document.getElementById("foot-register");
const subtitle = document.getElementById("subtitle");
const errorBox = document.getElementById("error");
if (addingAccount) {
  subtitle.textContent = "Add another account";
  const back = document.createElement("a");
  back.href = "/";
  back.textContent = "Cancel";
  back.style.display = "block";
  back.style.marginTop = "8px";
  subtitle.after(back);
}

function showError(msg) {
  errorBox.textContent = msg;
  errorBox.classList.add("show");
}
function clearError() {
  errorBox.textContent = "";
  errorBox.classList.remove("show");
}

function selectMode(mode) {
  clearError();
  const login = mode === "login";
  formLogin.classList.toggle("hidden", !login);
  formRegister.classList.toggle("hidden", login);
  footLogin.classList.toggle("hidden", !login);
  footRegister.classList.toggle("hidden", login);
  subtitle.textContent = addingAccount ? "Add another account" : login ? "Sign in to continue" : "Create your account";
  // Nothing to scan for an account that doesn't exist yet, so the QR card
  // leaves entirely while the create-account form is up.
  const qrCard = document.getElementById("qr-card");
  if (qrCard) qrCard.classList.toggle("hidden", !login);
}

document.getElementById("to-register").addEventListener("click", () => selectMode("register"));
document.getElementById("to-login").addEventListener("click", () => selectMode("login"));

// Disable a form's submit button while a request is in flight.
function busy(form, on, label) {
  const btn = form.querySelector(".submit");
  btn.disabled = on;
  btn.textContent = on ? "Please wait…" : label;
}

formLogin.addEventListener("submit", async (e) => {
  e.preventDefault();
  clearError();
  const email = document.getElementById("login-id").value.trim();
  const password = document.getElementById("login-pw").value;
  if (!email || !password) return showError("Enter your email and password.");
  busy(formLogin, true, "Sign In");
  try {
    // The backend's /login accepts email, username, or phone in the `email` field.
    enter(await API.post("/login", { email, password }));
  } catch (err) {
    showError(err.message || "Couldn't sign in.");
    busy(formLogin, false, "Sign In");
  }
});

formRegister.addEventListener("submit", async (e) => {
  e.preventDefault();
  clearError();
  const username = document.getElementById("reg-username").value.trim();
  const email = document.getElementById("reg-email").value.trim();
  const phoneNumber = document.getElementById("reg-phone").value.trim();
  const password = document.getElementById("reg-pw").value;
  if (!username || !email || !password)
    return showError("Username, email and password are required.");
  if (password.length < 10)
    return showError("Password must be at least 10 characters.");
  busy(formRegister, true, "Create Account");
  try {
    enter(await API.post("/register", { username, email, phoneNumber, password }));
  } catch (err) {
    showError(err.message || "Couldn't create your account.");
    busy(formRegister, false, "Create Account");
  }
});

/* ── QR sign-in ─────────────────────────────────────────────────────────────
   Renders a one-time code the phone app scans (Settings → Devices → Link a
   device). The code is random per page load, so a screenshot of an old page
   can't be reused. */
(function initQrSignIn() {
  const holder = document.getElementById("qr-holder");
  const statusEl = document.getElementById("qr-status");
  if (!holder || typeof QRCode === "undefined") return;

  // A fresh nonce every load — this identifies THIS browser waiting to be
  // signed in, and nothing else.
  const nonce =
    (crypto.randomUUID && crypto.randomUUID()) ||
    Math.random().toString(36).slice(2) + Date.now().toString(36);
  const payload = "https://allinechat.com/link/" + nonce;

  holder.innerHTML = "";
  new QRCode(holder, {
    text: payload,
    width: 200,
    height: 200,
    colorDark: "#1c1c22",
    colorLight: "#ffffff",
    correctLevel: QRCode.CorrectLevel.M,
  });

  // Register the nonce, then poll until a phone claims it.
  (async function pair() {
    try { await API.post("/link/start", { nonce }); }
    catch (e) { if (statusEl) statusEl.textContent = "Couldn't start QR sign-in."; return; }
    if (statusEl) statusEl.textContent = "Waiting for a scan…";
    const deadline = Date.now() + 3 * 60 * 1000;
    while (Date.now() < deadline) {
      await new Promise((r) => setTimeout(r, 2000));
      try {
        const r = await API.get("/link/poll?nonce=" + encodeURIComponent(nonce));
        if (r && r.pending === false && r.token) {
          if (statusEl) statusEl.textContent = "Signed in — opening…";
          enter(r);
          return;
        }
      } catch (e) { break; }
    }
    if (statusEl) statusEl.textContent = "Code expired — refresh to get a new one.";
  })();
})();
