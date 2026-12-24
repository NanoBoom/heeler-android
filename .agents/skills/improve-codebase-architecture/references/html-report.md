# HTML Report Format

Render the architectural review as one self-contained HTML file in the OS temp directory. Use Tailwind and Mermaid via CDN; mix Mermaid graphs with hand-built CSS/SVG visuals (mass diagrams, cross-sections, collapsed call graphs) so every before/after communicates structure clearly.

## Scaffold

```html
<!doctype html>
<html lang="en">
  <head>
    <meta charset="utf-8" />
    <title>Architecture review for {{repo name}}</title>
    <script src="https://cdn.tailwindcss.com"></script>
    <script type="module">
      import mermaid from "https://cdn.jsdelivr.net/npm/mermaid@11/dist/mermaid.esm.min.mjs";
      mermaid.initialize({ startOnLoad: true, theme: "neutral", securityLevel: "loose" });
    </script>
    <style>
      .seam { stroke-dasharray: 4 4; }
      .leak { stroke: #dc2626; }
      .deep { background: linear-gradient(135deg, #0f172a, #1e293b); }
    </style>
  </head>
  <body class="bg-stone-50 text-slate-900 font-sans">
    <main class="max-w-5xl mx-auto px-6 py-12 space-y-12">
      <header>...</header>
      <section id="candidates" class="space-y-10">...</section>
      <section id="top-recommendation">...</section>
    </main>
  </body>
</html>
```

## Layout Rules

- **Header**: repo name, date, and compact legend (solid box = module, dashed line = seam, red arrow = leakage, thick dark box = deep module). Jump straight into candidates.
- **Candidate card (`<article>`)**:
  - **Title**: names the deepening (e.g., "Collapse the Order intake pipeline").
  - **Badges**: recommendation strength (`Strong` emerald, `Worth exploring` amber, `Speculative` slate) plus dependency category (`in-process`, `local-substitutable`, `ports & adapters`, `mock`).
  - **Files**: monospaced list.
  - **Before / After diagram**: two side-by-side columns (~320px tall). Prefer Mermaid `flowchart`/`sequenceDiagram` for dependencies and call flow, cross-sections for excessive thin layers, mass diagrams for wide interfaces vs. thin implementations, and hand-built boxes with inline SVG arrows for deep-module collapses.
  - **Problem** (1 sentence) and **Solution** (1 sentence).
  - **Wins**: bullets (<= 6 words each) stated in terms from [deep-module-vocabulary.md](deep-module-vocabulary.md) (e.g., "Tests hit one interface", "Locality: bugs concentrate in one module").
  - **ADR callout** (only if revisiting a real friction point): one amber-tinted line explaining why reopening is warranted.
- **Top recommendation**: one larger card naming the first candidate to tackle, one sentence why, and an anchor link.

## Tone and Style

- Lean editorial layout, generous whitespace, one accent color plus red (leakage) and amber (warnings).
- Static HTML only (Tailwind CDN and Mermaid ESM are the only scripts).
- Use exact vocabulary from [deep-module-vocabulary.md](deep-module-vocabulary.md): `module`, `interface`, `implementation`, `depth`, `deep`, `shallow`, `seam`, `adapter`, `leverage`, `locality`. Avoid hedging and prose padding.
