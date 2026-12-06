"use strict";
// Outbound email — the "Compose" button in Alline Advice. See mailer.js for
// why this is needed (Cloudflare Email Routing is inbound-only for
// support@allinechat.com). Sending is a real, staff-only action: requires
// moderator+ and CSRF, and every send/failure is audit-logged.

const express = require("express");
const mailer = require("./mailer");
const { audit } = require("./audit");
const { requireAuth, requireRole, requireCsrf, clientIp, ua } = require("./auth");

const router = express.Router();

const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const MAX_ATTACHMENT_BYTES = 8 * 1024 * 1024;
// Allowlist rather than accepting any binary — this sends AS support@allinechat.com,
// so a compromised/careless staff session shouldn't be able to mail out an
// executable or archive under the company's name.
const ALLOWED_MIME = [
  "image/jpeg", "image/png", "image/gif", "image/webp",
  "application/pdf", "text/plain",
  "application/msword",
  "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
];

router.post("/mail/send", requireAuth, requireRole("moderator"), requireCsrf, async (req, res) => {
  const b = req.body || {};
  const to = String(b.to || "").trim();
  const subject = String(b.subject || "").trim().slice(0, 200);
  const text = String(b.text || "").trim().slice(0, 20000);
  if (!EMAIL_RE.test(to)) return res.status(400).json({ error: "Enter a valid recipient email address." });
  if (!subject) return res.status(400).json({ error: "Subject is required." });
  if (!text) return res.status(400).json({ error: "Message body is required." });

  let attachment;
  if (b.attachment && b.attachment.dataBase64) {
    const mime = String(b.attachment.mime || "").toLowerCase();
    if (ALLOWED_MIME.indexOf(mime) < 0) return res.status(400).json({ error: "That attachment type isn't allowed." });
    const sizeBytes = Math.ceil(String(b.attachment.dataBase64).length * 0.75);
    if (sizeBytes > MAX_ATTACHMENT_BYTES) return res.status(400).json({ error: "Attachment is too large (8 MB max)." });
    attachment = { filename: String(b.attachment.filename || "attachment").slice(0, 120), dataBase64: b.attachment.dataBase64 };
  }

  const result = await mailer.sendEmail({ to, subject, text, attachment });
  if (!result.ok) {
    audit({ actor: req.admin.username, role: req.admin.role, action: "email_send_failed", target: to, ip: clientIp(req), ua: ua(req), detail: subject + " · " + result.error });
    return res.status(502).json({ error: result.error });
  }
  audit({ actor: req.admin.username, role: req.admin.role, action: "email_sent", target: to, ip: clientIp(req), ua: ua(req), detail: subject + (attachment ? " · with attachment" : "") });
  res.json({ ok: true });
});

module.exports = router;
