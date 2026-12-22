# Build notes

## v1.0.19 — knowledge card + user-data ask

- **Knowledge card** (`GroqClient.KNOWLEDGE_CARD`): built-in AtotheI product
  facts ride in the screen-ask system prompt, so Ask can answer product
  questions (including "would you recommend…?") instead of only describing
  pixels.
- **User-data ask** (`DriverDataDigest`): Ask now also receives a compact,
  on-device-computed digest of the driver's own Overlay delivery log
  (today/week/month totals, last 7 days by day, best delivery, recent
  entries, goal progress). Privacy boundary unchanged: the digest goes
  only where the ask flow already sends context — the driver's own Groq
  account under the driver's own key — never to the RoadHouse backend or
  any other server. Totals are computed in code, not by the model.

## Follow-up spec — RoadHouse app data bridge (NOT built)

Ask cannot read RoadHouse's own log/tax data today, and v1.0.19 does not
fake it. Checked Dec 21, 2026:

- RoadHouse exposes **no** on-device data route: no exported content
  provider, no shared-storage export, no query intent. Its
  `overlay-link.js` is a launcher/download intent only (open the Overlay
  or fall back to the APK link) — it carries no data.
- The two apps are separate Android sandboxes with different signing
  keys, so the Overlay cannot read RoadHouse's private storage, and a
  signature-level provider permission would not match.

What RoadHouse would need (recommended route — user-initiated snapshot):

1. A "Share my data with Overlay" action in RoadHouse that writes a
   versioned JSON snapshot of its log + tax summary (same shape as the
   Overlay's `delivery_log.json`, which was already designed
   RoadHouse-compatible) via the Storage Access Framework, letting the
   driver pick/approve the file once.
2. The Overlay takes a persistable read permission on that one file and
   folds a digest of it (same `DriverDataDigest` approach) into the ask
   context, labeled as RoadHouse data with the snapshot's timestamp, so
   answers can say how fresh it is.
3. Same privacy rule: the snapshot stays on the device; only the
   answer-relevant slice may ride in the driver's own ask context, and
   nothing is ever sent to the RoadHouse backend.

Alternatives considered and rejected: an exported provider (any app
could query it unless permission-gated, and signature gating fails on
the mismatched keys), and a foreground intent round-trip (breaks the
voice-first, eyes-on-road flow).
