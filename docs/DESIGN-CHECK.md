# Design check

Run the local checker (never npx) before and after UI work:

```bash
node ~/workspace/ai-design-check-src/bin/ai-design-check.js app/src/main/java
```

- v0.3.8 (before the impeccable pass): **0 findings, 71 rules**.
- v0.3.9 (after): **0 findings, 71 rules** — verified 28 Dec 2026.

`ai-design-check.json` allowlist, with reasons:

- `type-scale` allowed only in `**/ui/components/Typography.kt` — that file
  *defines* the type scale, so its raw `sp` literals are the tokens every
  other file must use. Never widen this to silence a literal elsewhere.
- `properNouns`: Homefolio, Keshav, Meera, Jan, EPF, NPS, Demat — brand and
  acronym capitals that sentence-case labels must keep.

The checker cannot see contrast, rhythm or alignment; `docs/IMPECCABLE.md`
records the manual audit fixes it does not cover.
