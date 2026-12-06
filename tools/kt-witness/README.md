# Alline key-transparency witness

An independent record of Alline's public device log (key transparency).

Every hour a GitHub Actions job — running on GitHub's machines, not Alline's —
fetches the signed log head from `https://allinechat.com/kt/sth` and checks:

1. the signature verifies under Alline's pinned log key;
2. the Merkle root re-derives from every entry (RFC 6962 hashing);
3. the log only ever grew: every head recorded here still matches the prefix
   of today's log.

It commits what it saw to `heads/`. The history of this repository is the
witness: Alline cannot show users one log and this witness another, or rewrite
the log, without a permanent public contradiction here. A failed check turns
the run red and writes `heads/ALERT.json`.

## Set up (one time)

```
cd tools/kt-witness
git init && git add . && git commit -m "Alline KT witness"
gh repo create alline-kt-witness --public --source . --push
gh workflow run witness
```

Anyone can run the same check locally with Node 20: `node witness.js`.
