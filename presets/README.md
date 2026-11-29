# Public presets

The app reads **Preset → Public list** from a Firestore project, and publishes into it from
**Preset → ⤴ → Publish to the public list**.

## Why two collections

| Collection | App can | Everyone can | You can |
|---|---|---|---|
| `submissions` | create | nothing | read, approve, delete |
| `presets` | read | read | write (console) |

Publishing writes to `submissions`. Nothing appears in the app until a document is copied into
`presets`. So spam, junk and abuse land in a queue nobody sees, and the free quota absorbs them —
there is no bill and no Cloud Function, which is what keeps this on the Spark plan.

## One-time setup

1. **console.firebase.google.com** → add a project (no billing needed).
2. **Build → Firestore Database → Create database** → production mode → pick a region.
3. **Rules** tab → paste [`firestore.rules`](firestore.rules) → **Publish**.
4. **Build → Authentication → Get started → Anonymous → Enable.**
5. **Project settings → General** → copy **Project ID** and **Web API key**.
6. Put both into `Firebase.java`:

   ```java
   static final String PROJECT = "your-project-id";
   static final String KEY = "AIza...";
   ```

Both values are public by design — they ship in every app that uses Firebase. Access is decided by
the rules above, not by the key. The API key only needs to be restricted in **Google Cloud console →
APIs & Services → Credentials** if you add other Google APIs later.

## Approving a preset

Firestore → `submissions` → open a document → copy `name`, `author`, `code`, `flags` → **Add
document** in `presets` with the same four fields (document ID: anything, or the same one). Delete
the submission. It appears in the app within an hour (the list is cached), or immediately after
the app restarts.

Rejecting is just deleting the submission.

## Limits that matter

* **Spark:** 50k reads, 20k writes, 20k deletes per day, 1 GiB stored. Over that, operations fail
  until the quota resets — no invoice, because there is no billing account.
* Presets can be up to 60,000 characters (roughly 8,000 flags), names and credit lines 60.
* The app caches the list for an hour, so one open costs at most 100 reads.
* Anonymous auth is a speed bump, not a wall: anyone can mint a UID with the public key. That is why
  the write target is a collection nobody can read, and why approvals are manual.
* `App Check` would be the real fix for forged clients, but this app is signed with the shared
  Android debug key, so attestation cannot tell a rebuild from the real thing. Regenerate a private
  release keystore first if you want that.
