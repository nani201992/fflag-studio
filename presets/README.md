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

Console: Firestore → `submissions` → open a document → copy `name`, `author`, `code`, `flags` →
**Add document** in `presets` with the same four fields → delete the submission. It appears in the
app within an hour (the list is cached), or immediately after the app restarts.

Faster: `tools/review.py` (python3 + openssl, no pip packages).

```
python3 tools/review.py moderate        # reject spam, approve everything else
python3 tools/review.py moderate --dry  # same decision, changes nothing
```

`moderate` is the whole policy: anything that is spam — a link or promo wording in the name or
credit line, a code that does not decode, keys without a flag prefix, an oversize set, a duplicate of
something already published — is deleted, and everything else is published. It does not judge
whether a preset is *good*; that is not something a check can know.

```
python3 tools/review.py list          # one line per submission, with a verdict
python3 tools/review.py show <id>     # decoded flags, every warning
python3 tools/review.py approve <id>  # copy into presets, remove from the queue
python3 tools/review.py reject <id>   # remove from the queue
python3 tools/review.py selftest      # offline check of the decoder and the vetting rules
```

`<id>` is the 10-character prefix `list` prints. `approve` still works when the verdict says "look" —
it prints the warnings first, then does it, because the decision is yours.

To use it, create a service account key once: **Project settings → Service accounts → Generate new
private key**, save it as `~/.config/fflagstudio/service-account.json` (mode 600). A fresh account
needs **Cloud Datastore User** (`roles/datastore.user`) on the project. The file is only used to
sign a one-hour JWT; it is read from disk, never copied, and never belongs in the repo.

What the script checks: the code decodes, keys carry an `F*`/`DF*`/`SF*` prefix, booleans are
booleans, ints are ints, log levels sit in 0–6, the declared flag count matches the code, names and
credit lines fit the limits, and neither contains a link. It cannot tell whether an undocumented
flag is useful — nothing can, which is why the last word stays with a person.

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
