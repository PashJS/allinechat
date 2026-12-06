"use strict";
// Outbound email for Alline Advice, via Resend. Cloudflare Email Routing (which
// handles support@allinechat.com today) is INBOUND ONLY — it has no mechanism
// to send mail out, which is why this exists as a separate real send path.
//
// Lazy client init: a missing/unset RESEND_API_KEY never crashes the app —
// sendEmail() just returns a clear { ok:false, error } instead, and the
// Compose UI surfaces that to the staff member.

const cfg = require("./config");

let _resend = null;
function client() {
  if (_resend) return _resend;
  if (!cfg.RESEND_API_KEY) return null;
  const { Resend } = require("resend");
  _resend = new Resend(cfg.RESEND_API_KEY);
  return _resend;
}

function escapeHtml(s) {
  return String(s == null ? "" : s).replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" }[c]));
}

// Wraps the plain-text body in a simple, professional HTML shell — matches the
// "serious/straightforward" tone of advice.allinechat.com rather than the app's
// glassy look. Plain `text` is sent alongside as the fallback for text-only clients.
function wrapHtml(text) {
  const body = escapeHtml(text).replace(/\n/g, "<br>");
  return `<!doctype html><html><body style="margin:0;padding:0;background:#f6f8fb;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,Helvetica,Arial,sans-serif;">
<table role="presentation" width="100%" style="padding:32px 16px;"><tr><td align="center">
<table role="presentation" width="100%" style="max-width:560px;background:#ffffff;border-radius:12px;overflow:hidden;border:1px solid #e6e9ef;">
<tr><td style="background:#0b63e5;padding:20px 28px;"><span style="color:#fff;font-weight:800;font-size:17px;">Alline <span style="font-weight:400;">Advice</span></span></td></tr>
<tr><td style="padding:28px;color:#0e1420;font-size:15px;line-height:1.6;">${body}</td></tr>
<tr><td style="padding:16px 28px;background:#f6f8fb;color:#78849a;font-size:12.5px;">Sent by the Alline Advice team &middot; <a href="https://advice.allinechat.com" style="color:#0b63e5;">advice.allinechat.com</a></td></tr>
</table></td></tr></table>
</body></html>`;
}

// attachment: { filename, dataBase64 } | undefined. Returns { ok, error? } or { ok:true, id }.
async function sendEmail({ to, subject, text, attachment }) {
  const c = client();
  if (!c) return { ok: false, error: "Email sending isn't configured yet (missing RESEND_API_KEY)." };
  const payload = {
    from: `${cfg.SUPPORT_FROM_NAME} <${cfg.SUPPORT_FROM_EMAIL}>`,
    to: [to],
    subject,
    text,
    html: wrapHtml(text),
  };
  if (attachment && attachment.dataBase64) {
    payload.attachments = [{ filename: attachment.filename || "attachment", content: attachment.dataBase64 }];
  }
  try {
    const result = await c.emails.send(payload);
    if (result && result.error) return { ok: false, error: result.error.message || "Send failed." };
    return { ok: true, id: result && result.data && result.data.id };
  } catch (e) {
    return { ok: false, error: (e && e.message) || "Send failed." };
  }
}

module.exports = { sendEmail };
