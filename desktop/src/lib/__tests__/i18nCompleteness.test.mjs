import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';

const tsPath = path.resolve('src/lib/achievementsI18n.ts');
const src = fs.readFileSync(tsPath, 'utf8');

const expectedLocales = [
  'pt-BR', 'en', 'pt', 'es', 'ar', 'fr', 'de', 'it', 'ja', 'ko',
  'zh-CN', 'zh-TW', 'ru', 'uk', 'pl', 'tr', 'id', 'vi',
];
const startMarker = 'const ACH_TEXTS: Record<string, Record<string, [string, string]>> = {';
const startIdx = src.indexOf(startMarker);
assert(startIdx >= 0, 'Missing ACH_TEXTS block');
const achBlock = src.slice(startIdx);
const blockLines = achBlock.split('\n');

const lineEn = blockLines.find((l) => l.startsWith('  "en": '));
assert(lineEn, 'Missing en line in ACH_TEXTS');
const parsedEn = JSON.parse(lineEn.slice('  "en": '.length).replace(/,\s*$/, ''));
const ids = Object.keys(parsedEn);
assert.equal(ids.length, 176, `Expected 176 achievements in en, got ${ids.length}`);

for (const lc of expectedLocales) {
  const line = blockLines.find((l) => l.startsWith(`  "${lc}": `));
  assert(line, `Missing locale line ${lc} in ACH_TEXTS`);
  const obj = JSON.parse(line.slice(`  "${lc}": `.length).replace(/,\s*$/, ''));
  assert.equal(Object.keys(obj).length, 176, `Locale ${lc} missing keys: ${Object.keys(obj).length}/176`);
  for (const id of ids) {
    assert(obj[id] && obj[id][0] && obj[id][1], `Empty title/desc for ${lc}/${id}`);
  }
}
console.log(`I18N_COMPLETENESS_GUARD=PASS locales=${expectedLocales.length} achievements=${ids.length}`);
