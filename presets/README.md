# Public presets

The app reads this file for **Preset → Public list**:
`https://raw.githubusercontent.com/nani201992/fflag-studio/main/presets/index.json`

## Submitting

In the app: **Preset** → `⤴` on a saved set → **Submit to the public list**. That opens a new issue
with the preset code already filled in. Nothing is published until it is merged here.

## What gets merged

* The code came from the app (`FFS1:`), and every key passes the Rust engine.
* The author line names whoever should get credit, or stays anonymous.
* One entry per preset. Duplicates, renamed copies and unreadable codes are closed.
* Presets that only make sense on one device (screen size, a specific GPU) say so in the name.
* Presets that are just "all flags I have" are refused — a shared preset should be a handful of
  flags with a reason to exist.

## Entry format

```json
{
  "presets": [
    {
      "name": "Low-end phones",
      "author": "someone",
      "flags": 6,
      "code": "FFS1:H4sIAAAA..."
    }
  ]
}
```

`name`, `author` and `flags` are display data; `code` is the only thing the app decodes. A malformed
entry is skipped, so a broken submission never breaks the list.
