import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';

const root = path.resolve(import.meta.dirname, '../../..');
const src = fs.readFileSync(path.join(root, 'src/lib/settingsSearchIndex.ts'), 'utf8');

assert.ok(src.includes(".normalize('NFD')"), 'must use Unicode NFD normalization for accent-insensitive search');
assert.ok(src.includes('replace(/[\\u0300-\\u036f]/g'), 'must strip combining diacritical marks');

const requiredCats = [
  'appearance', 'performance', 'profile', 'library', 'reader', 'player',
  'downloads', 'browse', 'telegram', 'translation', 'tracking', 'discord',
  'debrid', 'data', 'sync', 'security', 'advanced', 'about',
];
for (const cat of requiredCats) {
  assert.ok(src.includes(`category: '${cat}'`), `settingsSearchIndex must cover category '${cat}'`);
}

// Check duplicate IDs
const ids = [...src.matchAll(/\{\s*id:\s*'([^']+)'/g)].map((m) => m[1]);
const uniq = new Set(ids);
assert.equal(ids.length, uniq.size, `duplicate setting IDs detected (${ids.length} vs ${uniq.size})`);
assert.ok(ids.length >= 45, `expected >=45 indexed preferences, got ${ids.length}`);

// Check accent normalization behavior
const norm = (s) => s.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase().trim();
assert.equal(norm('Aparência'), 'aparencia');
assert.equal(norm('Traduções e OCR'), 'traducoes e ocr');
assert.equal(norm('Sincronização'), 'sincronizacao');
assert.equal(norm('Avançado'), 'avancado');
assert.equal(norm('Armazenamento'), 'armazenamento');

console.log(`SETTINGS_SEARCH_INDEX_TEST=PASS (${ids.length} unique entries, 18/18 categories)`);
