import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';

const themesPath = path.resolve('src/lib/themes.ts');
const contrastPath = path.resolve('src/lib/colorContrast.ts');
const outJson = process.argv[2] || '';

// Compile TS minimally via Node stripTypeScriptTypes if available, else esbuild
import { createRequire } from 'node:module';
const require = createRequire(import.meta.url);
const esbuild = require('esbuild');

const bundle = esbuild.buildSync({
  entryPoints: [themesPath],
  bundle: true,
  format: 'cjs',
  platform: 'node',
  write: false,
  target: 'node20',
});
const contrastBundle = esbuild.buildSync({
  entryPoints: [contrastPath],
  bundle: true,
  format: 'cjs',
  platform: 'node',
  write: false,
  target: 'node20',
});

const loadCjs = (code) => {
  const mod = { exports: {} };
  const fn = new Function('require', 'module', 'exports', code);
  fn(require, mod, mod.exports);
  return mod.exports;
};

const { NOX_THEMES, resolveEffectivePalette } = loadCjs(bundle.outputFiles[0].text);
const { contrastRatio } = loadCjs(contrastBundle.outputFiles[0].text);

assert.equal(NOX_THEMES.length, 46, `Expected 46 themes, got ${NOX_THEMES.length}`);

function mixHexColors(baseHex, targetHex, ratio) {
  const a = baseHex.replace('#', '');
  const b = targetHex.replace('#', '');
  const p = (h, i) => parseInt(h.slice(i, i + 2), 16);
  const bl = (c1, c2) => Math.max(0, Math.min(255, Math.round(c1 + (c2 - c1) * ratio)));
  const hx = (c) => c.toString(16).padStart(2, '0');
  return `#${hx(bl(p(a, 0), p(b, 0)))}${hx(bl(p(a, 2), p(b, 2)))}${hx(bl(p(a, 4), p(b, 4)))}`;
}
function ensureMin(colorHex, bgs, minR, preferLight) {
  if (bgs.every((bg) => contrastRatio(colorHex, bg) >= minR)) return colorHex;
  const targets = preferLight ? ['#ffffff', '#0a0a0e'] : ['#0a0a0e', '#ffffff'];
  for (const tgt of targets) {
    for (let s = 1; s <= 25; s++) {
      const c = mixHexColors(colorHex, tgt, s * 0.04);
      if (bgs.every((bg) => contrastRatio(c, bg) >= minR)) return c;
    }
  }
  return targets[0];
}

const failures = [];
const rows = [];
for (const td of NOX_THEMES) {
  for (const mode of ['obsidian', 'amoled', 'light']) {
    const raw = mode === 'light' ? td.light : (mode === 'amoled' ? { ...td.dark, background: '#000000', surface: '#000000', onBackground: '#ffffff', onSurface: '#ffffff', surfaceContainer: td.amoled.surfaceContainer } : td.dark);
    const { tokens: t, isDark } = resolveEffectivePalette(td.id, mode, mode === 'amoled');
    const accentText = ensureMin(t.tertiary, [t.background, t.surfaceContainer, t.surfaceContainerHigh], 4.5, isDark);
    const textDim = ensureMin(mixHexColors(t.onSurfaceVariant, t.surfaceContainer, isDark ? 0.16 : 0.12), [t.background, t.surfaceContainer], 4.5, isDark);

    const checks = {
      onBg_bg: [contrastRatio(t.onBackground, t.background), 4.5],
      onSurf_surf: [contrastRatio(t.onSurface, t.surface), 4.5],
      onSurf_surfC: [contrastRatio(t.onSurface, t.surfaceContainer), 4.5],
      onSurfVar_surfC: [contrastRatio(t.onSurfaceVariant, t.surfaceContainer), 4.5],
      onSurfVar_surfCH: [contrastRatio(t.onSurfaceVariant, t.surfaceContainerHigh), 4.5],
      onPri_pri: [contrastRatio(t.onPrimary, t.primary), 4.5],
      onSec_sec: [contrastRatio(t.onSecondary, t.secondary), 4.5],
      onTer_ter: [contrastRatio(t.onTertiary, t.tertiary), 4.5],
      onErr_err: [contrastRatio(t.onError, t.error), 4.5],
      onPriC_priC: [contrastRatio(t.onPrimaryContainer, t.primaryContainer), 4.5],
      onSecC_secC: [contrastRatio(t.onSecondaryContainer, t.secondaryContainer), 4.5],
      onTerC_terC: [contrastRatio(t.onTertiaryContainer, t.tertiaryContainer), 4.5],
      onErrC_errC: [contrastRatio(t.onErrorContainer, t.errorContainer), 4.5],
      pri_bg: [contrastRatio(t.primary, t.background), 3.0],
      pri_surfC: [contrastRatio(t.primary, t.surfaceContainer), 3.0],
      ter_bg: [contrastRatio(t.tertiary, t.background), 3.0],
      ter_surfC: [contrastRatio(t.tertiary, t.surfaceContainer), 3.0],
      outline_surfC: [contrastRatio(t.outline, t.surfaceContainer), 3.0],
      accentText_bg: [contrastRatio(accentText, t.background), 4.5],
      accentText_surfC: [contrastRatio(accentText, t.surfaceContainer), 4.5],
      textDim_bg: [contrastRatio(textDim, t.background), 4.5],
      textDim_surfC: [contrastRatio(textDim, t.surfaceContainer), 4.5],
    };
    for (const [k, [v, min]] of Object.entries(checks)) {
      if (v + 0.01 < min) failures.push(`${td.id}.${mode} ${k}=${v.toFixed(2)} < ${min}`);
    }
    rows.push({
      id: td.id,
      name: td.name,
      mode,
      rawOnPri: Number(contrastRatio(raw.onPrimary, raw.primary).toFixed(2)),
      rawOnTer: Number(contrastRatio(raw.onTertiary, raw.tertiary).toFixed(2)),
      rawPriBg: Number(contrastRatio(raw.primary, raw.background).toFixed(2)),
      rawTerBg: Number(contrastRatio(raw.tertiary, raw.background).toFixed(2)),
      rawOnSurfVar: Number(contrastRatio(raw.onSurfaceVariant, raw.surfaceContainer).toFixed(2)),
      metrics: Object.fromEntries(Object.entries(checks).map(([k, [v]]) => [k, Number(v.toFixed(2))])),
      minText: Number(Math.min(...Object.entries(checks).filter(([, [, m]]) => m === 4.5).map(([, [v]]) => v)).toFixed(2)),
      minGraphic: Number(Math.min(...Object.entries(checks).filter(([, [, m]]) => m === 3.0).map(([, [v]]) => v)).toFixed(2)),
    });
  }
}

if (outJson) fs.writeFileSync(outJson, JSON.stringify({ themes: NOX_THEMES.length, variants: rows.length, failures, rows }, null, 2));
if (failures.length) {
  console.error(`FAIL (${failures.length}):\n` + failures.slice(0, 30).join('\n'));
  process.exit(1);
}
console.log(`ALL_46_THEMES_WCAG_PASS themes=${NOX_THEMES.length} variants=${rows.length} checks_per_variant=22`);
