#!/usr/bin/env python3
"""Review the FFlag Studio preset queue.

    review.py list                 # compact, one line per submission
    review.py show <id>            # decoded flags and every warning
    review.py approve <id>         # copy into presets, remove from the queue
    review.py moderate [--dry]     # reject spam, approve everything else
    review.py reject <id>          # remove from the queue
    review.py selftest             # decode/vet checks, no network

<id> is any unique prefix of a document id (the short hex in `list`).

Credentials: Project settings -> Service accounts -> Generate new private key,
saved as ~/.config/fflagstudio/service-account.json (or pass --key PATH).
A fresh account needs Cloud Datastore User (roles/datastore.user) on the project.
The key never leaves that file: it is only used to sign a one-hour JWT.

Only needs python3 and the openssl CLI; no pip packages.
"""

import argparse
import base64
import gzip
import json
import os
import re
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request

PROJECT_DEFAULT = "fflags-preset"
KEY_PATH = os.path.expanduser("~/.config/fflagstudio/service-account.json")
SCOPE = "https://www.googleapis.com/auth/datastore"
API = "https://firestore.googleapis.com/v1/projects/{p}/databases/(default)/documents/{path}"
KEY_RE = re.compile(r"^(F|DF|SF)(Flag|Int|String|Log)")
URL_RE = re.compile(r"(https?://|www\.|discord\.gg|t\.me/)", re.I)
PROMO_RE = re.compile(r"(free robux|robux|nitro|crypto|nft|airdrop|giveaway|promo|"
                      r"subscribe|telegram|whatsapp|onlyfans)", re.I)


# ---------- codec ----------

def b64url(raw):
    return base64.urlsafe_b64encode(raw).rstrip(b"=").decode()


def decode(code):
    """FFS1:<base64url(gzip(json))> -> {"n": name, "f": flags}."""
    if "FFS1:" not in code:
        raise ValueError("no FFS1: code")
    body = code.split("FFS1:", 1)[1]
    raw = base64.urlsafe_b64decode(body + "=" * (-len(body) % 4))
    doc = json.loads(gzip.decompress(raw))
    flags = doc.get("f")
    if not isinstance(flags, dict) or not flags:
        raise ValueError("code contains no flags")
    return {"n": str(doc.get("n", "")), "f": flags}


def encode(name, flags):
    doc = {"v": 1, "n": name, "f": flags}
    return "FFS1:" + b64url(gzip.compress(json.dumps(doc).encode()))


# ---------- vetting ----------

def vet(name, author, code, declared):
    """Returns (ok, warnings) — advisory only; a human decides."""
    warn = []
    if not name.strip():
        warn.append("empty name")
    if len(name) > 60:
        warn.append("name is %d chars (limit 60)" % len(name))
    if len(author) > 60:
        warn.append("author is %d chars (limit 60)" % len(author))
    if len(code) > 60000:
        warn.append("code is %d chars (limit 60000)" % len(code))
    if URL_RE.search(name) or URL_RE.search(author):
        warn.append("name or author contains a link")
    try:
        doc = decode(code)
    except Exception as e:
        return False, ["code does not decode: %s" % e]
    flags = doc["f"]
    if declared and len(flags) != declared:
        warn.append("declared %d flags, code has %d" % (declared, len(flags)))
    if len(flags) > 6000:
        warn.append("%d flags (limit 6000)" % len(flags))
    for key, value in list(flags.items())[:4000]:
        m = KEY_RE.match(key)
        if not m:
            warn.append("key has no FFlag/DFInt/... prefix: %s" % key)
            continue
        kind = m.group(2)
        if kind == "Flag" and str(value).lower() not in ("true", "false"):
            warn.append("%s is not boolean: %r" % (key, value))
        elif kind in ("Int", "Log"):
            if not re.fullmatch(r"-?\d+", str(value)):
                warn.append("%s is not an integer: %r" % (key, value))
            elif kind == "Log" and not 0 <= int(value) <= 6:
                warn.append("%s log level outside 0-6: %r" % (key, value))
        if len(warn) > 40:
            warn.append("…more warnings suppressed")
            break
    return not warn, warn


# ---------- google auth ----------

def load_key(path):
    with open(path, encoding="utf-8") as f:
        return json.load(f)


def openssl_sign(data, pem):
    """RS256 signature through the openssl CLI, so no python crypto package is needed."""
    with tempfile.TemporaryDirectory() as tmp:
        pem_path = os.path.join(tmp, "key.pem")
        with open(pem_path, "w", encoding="utf-8") as f:
            f.write(pem)
        os.chmod(pem_path, 0o600)
        src = os.path.join(tmp, "in")
        sig = os.path.join(tmp, "sig")
        with open(src, "wb") as f:
            f.write(data)
        try:
            subprocess.run(["openssl", "dgst", "-sha256", "-sign", pem_path,
                            "-out", sig, src], check=True, capture_output=True)
        except FileNotFoundError:
            sys.exit("openssl not found: pkg install openssl")
        except subprocess.CalledProcessError as e:
            sys.exit("openssl could not sign: %s" % e.stderr.decode()[:200])
        with open(sig, "rb") as f:
            return f.read()


def token(key):
    now = int(time.time())
    header = b64url(json.dumps({"alg": "RS256", "typ": "JWT"}).encode())
    claim = b64url(json.dumps({
        "iss": key["client_email"],
        "scope": SCOPE,
        "aud": "https://oauth2.googleapis.com/token",
        "iat": now,
        "exp": now + 3600,
    }).encode())
    signing_input = ("%s.%s" % (header, claim)).encode()
    assertion = ("%s.%s" % (signing_input.decode(), b64url(openssl_sign(signing_input, key["private_key"]))))
    body = urllib.parse.urlencode({
        "grant_type": "urn:ietf:params:oauth:grant-type:jwt-bearer",
        "assertion": assertion,
    }).encode()
    req = urllib.request.Request("https://oauth2.googleapis.com/token", data=body,
                                 headers={"Content-Type": "application/x-www-form-urlencoded"})
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            return json.load(r)["access_token"]
    except urllib.error.HTTPError as e:
        sys.exit("token exchange failed (%s): %s" % (e.code, e.read().decode()[:300]))


# ---------- firestore ----------

def call(method, path, project, bearer, body=None):
    url = API.format(p=project, path=path)
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method, headers={
        "Authorization": "Bearer " + bearer,
        "Content-Type": "application/json",
    })
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            raw = r.read()
            return json.loads(raw) if raw else {}
    except urllib.error.HTTPError as e:
        text = e.read().decode()[:400]
        sys.exit("%s %s failed (%s): %s" % (method, path, e.code, text))


def submissions(project, bearer):
    res = call("GET", "submissions?pageSize=300", project, bearer)
    out = []
    for doc in res.get("documents", []):
        fields = doc.get("fields", {})
        def value(k, kind="stringValue", default=""):
            return fields.get(k, {}).get(kind, default)
        out.append({
            "id": doc["name"].rsplit("/", 1)[-1],
            "name": value("name"),
            "author": value("author"),
            "code": value("code"),
            "flags": int(value("flags", "integerValue", "0") or 0),
        })
    return out


def find(items, prefix):
    hits = [i for i in items if i["id"].startswith(prefix)]
    if not hits:
        sys.exit("no submission matches %r" % prefix)
    if len(hits) > 1:
        sys.exit("%r matches %d submissions; use more characters" % (prefix, len(hits)))
    return hits[0]


# ---------- commands ----------

def cmd_list(args):
    items = submissions(args.project, args.bearer)
    if not items:
        print("queue is empty")
        return
    published = {d["id"] for d in submissions_of(args, "presets")}
    names = published_names(args)
    for item in items:
        ok, warn = vet(item["name"], item["author"], item["code"], item["flags"])
        note = "ready" if ok else "look: " + warn[0]
        if item["id"] in published:
            note = "already published"
        elif item["name"] in names:
            note = "look: a published preset has this name"
        print("%s  %-28.28s by %-14.14s %4d flags  %s"
              % (item["id"][:10], item["name"] or "(unnamed)", item["author"] or "-",
                 item["flags"], note))
    print("\n%d submission(s). review.py approve <id> | reject <id> | show <id>" % len(items))


def submissions_of(args, collection):
    res = call("GET", collection + "?pageSize=300", args.project, args.bearer)
    return [{"id": d["name"].rsplit("/", 1)[-1], "fields": d.get("fields", {})}
            for d in res.get("documents", [])]


def published_names(args):
    return {d["fields"].get("name", {}).get("stringValue", "") for d in submissions_of(args, "presets")}


def spam_reason(item):
    """Why this submission is spam, or None. Anything that is not spam gets approved."""
    name, author, code = item["name"], item["author"], item["code"]
    if URL_RE.search(name) or URL_RE.search(author):
        return "a link in the name or credit line"
    if PROMO_RE.search(name) or PROMO_RE.search(author):
        return "promotional wording"
    if not name.strip() and not author.strip():
        return "no name and no credit"
    try:
        doc = decode(code)
    except Exception as e:
        return "code does not decode (%s)" % str(e)[:60]
    flags = doc["f"]
    bad = [k for k in flags if not KEY_RE.match(k)]
    if bad:
        return "keys without a flag prefix: " + ", ".join(sorted(bad)[:3])
    if len(flags) > 6000:
        return "%d flags, over the limit" % len(flags)
    return None


def fields_of(item):
    return {
        "name": {"stringValue": item["name"]},
        "author": {"stringValue": item["author"]},
        "code": {"stringValue": item["code"]},
        "flags": {"integerValue": str(item["flags"])},
    }


def cmd_moderate(args):
    """Reject spam, approve everything else. --dry prints the decision without touching anything."""
    items = submissions(args.project, args.bearer)
    published = submissions_of(args, "presets")
    published_ids = {d["id"] for d in published}
    published_codes = {d["fields"].get("code", {}).get("stringValue", "") for d in published}
    seen_codes = set()
    approved = rejected = 0
    for item in items:
        reason = spam_reason(item)
        if reason is None and (item["id"] in published_ids or item["code"] in published_codes):
            reason = "already in the public list"
        if reason is None and item["code"] in seen_codes:
            reason = "duplicate of an earlier submission"
        seen_codes.add(item["code"])
        if reason is None:
            if not args.dry:
                if item["id"] not in published_ids:
                    call("POST", "presets?documentId=" + item["id"], args.project,
                         args.bearer, {"fields": fields_of(item)})
                call("DELETE", "submissions/" + item["id"], args.project, args.bearer)
            print("approve %s  %-30.30s %4d flags" % (item["id"][:10], item["name"], item["flags"]))
            approved += 1
        else:
            if not args.dry:
                call("DELETE", "submissions/" + item["id"], args.project, args.bearer)
            print("reject  %s  %-30.30s %s" % (item["id"][:10], item["name"], reason))
            rejected += 1
    print("\n%d approved, %d rejected%s" % (approved, rejected,
                                            " (dry run, nothing changed)" if args.dry else ""))


def cmd_show(args):
    item = find(submissions(args.project, args.bearer), args.id)
    ok, warn = vet(item["name"], item["author"], item["code"], item["flags"])
    print("id      %s" % item["id"])
    print("name    %s" % item["name"])
    print("author  %s" % (item["author"] or "-"))
    print("flags   %d" % item["flags"])
    print("verdict %s" % ("ready" if ok else "needs a look"))
    for w in warn:
        print("  - %s" % w)
    try:
        doc = decode(item["code"])
    except Exception as e:
        print("\ncode does not decode: %s" % e)
        return
    for key in sorted(doc["f"]):
        print("  %-52s %s" % (key, doc["f"][key]))


def cmd_approve(args):
    item = find(submissions(args.project, args.bearer), args.id)
    ok, warn = vet(item["name"], item["author"], item["code"], item["flags"])
    if not ok:
        print("warnings:")
        for w in warn:
            print("  - %s" % w)
    fields = {
        "name": {"stringValue": item["name"]},
        "author": {"stringValue": item["author"]},
        "code": {"stringValue": item["code"]},
        "flags": {"integerValue": str(item["flags"])},
    }
    if presets_has(args.project, args.bearer, item["id"]):
        print("already in the public list")
    else:
        call("POST", "presets?documentId=" + item["id"], args.project, args.bearer,
             {"fields": fields})
    call("DELETE", "submissions/" + item["id"], args.project, args.bearer)
    print("approved %s (%s, %d flags)" % (item["name"], item["id"][:10], item["flags"]))


def presets_has(project, bearer, doc_id):
    req = urllib.request.Request(API.format(p=project, path="presets/" + doc_id),
                                 headers={"Authorization": "Bearer " + bearer})
    try:
        urllib.request.urlopen(req, timeout=30)
        return True
    except urllib.error.HTTPError as e:
        if e.code == 404:
            return False
        sys.exit("could not check the public list (%s)" % e.code)


def cmd_reject(args):
    item = find(submissions(args.project, args.bearer), args.id)
    call("DELETE", "submissions/" + item["id"], args.project, args.bearer)
    print("rejected %s (%s)" % (item["name"], item["id"][:10]))


def cmd_selftest(_args):
    flags = {"DFIntTaskSchedulerTargetFps": "120",
             "FFlagDebugPauseVoxelizer": "true",
             "DFStringMsaaLevel": "4"}
    code = encode("Selftest", flags)
    ok, warn = vet("Selftest", "nani", code, 3)
    assert ok, warn
    assert decode(code)["f"] == flags
    bad = {"TargetFps": "120", "DFFlagX": "maybe", "DFLogY": "9"}
    ok, warn = vet("x", "y", encode("x", bad), 3)
    assert not ok and len(warn) >= 3, warn
    assert not vet("x", "y", "FFS1:nonsense", 1)[0]
    assert "link" in vet("discord.gg/abc", "y", code, 3)[1][0]
    print("selftest: decode, vet, prefix/type checks, bad code, link detection — all pass")


def main():
    p = argparse.ArgumentParser(description="Review the FFlag Studio preset queue.")
    p.add_argument("--key", default=KEY_PATH, help="service account json")
    p.add_argument("--project", default=PROJECT_DEFAULT)
    sub = p.add_subparsers(dest="cmd", required=True)
    sub.add_parser("list")
    for name in ("show", "approve", "reject"):
        s = sub.add_parser(name)
        s.add_argument("id")
    mod = sub.add_parser("moderate")
    mod.add_argument("--dry", action="store_true")
    sub.add_parser("selftest")
    args = p.parse_args()

    if args.cmd == "selftest":
        cmd_selftest(args)
        return
    if not os.path.exists(args.key):
        sys.exit("no service account key at %s — see the docstring" % args.key)
    args.bearer = token(load_key(args.key))
    {"list": cmd_list, "show": cmd_show, "moderate": cmd_moderate,
     "approve": cmd_approve, "reject": cmd_reject}[args.cmd](args)


if __name__ == "__main__":
    main()
