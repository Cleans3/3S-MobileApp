# Mobile app optimization — source of truth

Everything about ShelfTap's performance work lives here: docs, measurement method, before/after results, device profiles.

Course topics: 1 UI/graphics and 2 memory/resources (main), supported by 6 computation (offline full-text search), 7 performance + security, 3 scheduling/multithreading, 5 AI.

## Targets

Measured before and after every change on a low-cost device.

| Metric | Target | Where it stands |
|---|---|---|
| Offline search over 100k books | < 50 ms | Built 2026-12-15. On an emulator, 300 searches over 100k generated titles had p95 5.0 ms. Not yet run on a low-cost phone. [offline-search.md](offline-search.md) |
| Catalog scrolling with covers | 60 fps | Scrolling the 100k list on a Xiaomi (`measure` build, 5 interleaved runs): 0.02% janky frames, p90 13 ms. [ui-ux-metrics.md](ui-ux-metrics.md) note 17, [ui-ux/measure/](ui-ux/measure/) |
| Memory while browsing | < 150 MB | The same Xiaomi runs logged RSS of 228 to 239 MB, above the target. PSS for each run is in the `results.tsv` files under [ui-ux/measure/](ui-ux/measure/). |
| Self-checkout tap | < 1 s | Not measured yet. |

## What is here

| Path | What |
|---|---|
| [offline-search.md](offline-search.md) | Offline catalog search: design, benchmark, limits |
| [backend-catalog-api-note.md](backend-catalog-api-note.md) | Why the catalog download API exists and what was decided (built) |
| [ui-ux-plan.md](ui-ux-plan.md), [ui-ux-plan-5d.md](ui-ux-plan-5d.md) | The UI/UX redesign plan and its next phase |
| [ui-ux-metrics.md](ui-ux-metrics.md) | A/B UI metrics: accessibility findings, font scale, frame timing |
| [ux-test.md](ux-test.md) | Script for testing with 5 users per version. No session has been run yet. |
| [ui-ux/](ui-ux/) | Audit, before/after comparisons, frame measurement (`measure/`), recording tools, videos |
| [ui-ux-mockup/](ui-ux-mockup/) | Screen mockups |
| [study/](study/) | The study of AI-written Android code (E1 to E7, article, proof, live demo). Start at [study/README.md](study/README.md) |
| [log/](log/) | One change log per branch. Rules are in [log/README.md](log/README.md) |
| `TieuLuan-ToiUu-Android.docx` | An earlier version of the written report |
| [bao-cao/](bao-cao/) | The optimization talk in use: slides with speaker notes and the written report |
| [demo/](demo/) | Terminal demos for the techniques in the talk, one per technique: changed code, raw before/after evidence, how it works inside. Independent of ShelfTap. Start at [demo/README.md](demo/README.md) |
| [presentation/fts_vs_scan.py](presentation/fts_vs_scan.py) | Laptop benchmark of FTS4 against `LIKE`, cited by the report |
| [archive/](archive/) | Earlier talks and the first live demo script, not in use. The security talk is separate: [security/presentation/](../security/presentation/) |
