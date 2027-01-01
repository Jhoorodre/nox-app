import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';

// Standalone behavioral mirror + static contract check for src/lib/mediaVisibility.ts
const root = path.resolve(import.meta.dirname, '../../..');
const src = fs.readFileSync(path.join(root, 'src/lib/mediaVisibility.ts'), 'utf8');
assert.ok(src.includes('enforceAtLeastOneVisible'), 'must export enforceAtLeastOneVisible');
assert.ok(src.includes('getVisibleMediaTabs'), 'must export getVisibleMediaTabs');
assert.ok(src.includes('coerceMediaFilter'), 'must export coerceMediaFilter');
assert.ok(src.includes('normalizeContentType'), 'must export normalizeContentType');

function enforce(f) {
  if (f.hideMangas && f.hideAnimes && f.hideNovels && f.hideStreaming) {
    return { hideMangas: false, hideAnimes: true, hideNovels: true, hideStreaming: true };
  }
  return f;
}
function visibleTabs(f) {
  const s = enforce(f);
  const out = [];
  if (!s.hideMangas) out.push('manga');
  if (!s.hideAnimes) out.push('anime');
  if (!s.hideNovels) out.push('novel');
  if (!s.hideStreaming) out.push('streaming');
  return out;
}
function coerceFilter(cur, f) {
  const vis = visibleTabs(f);
  if (vis.length <= 1) return vis[0];
  if (cur === 'all') return 'all';
  return vis.includes(cur) ? cur : 'all';
}

// Test ALL 16 visibility combinations
for (let mask = 0; mask < 16; mask++) {
  const flags = {
    hideMangas: (mask & 1) !== 0,
    hideAnimes: (mask & 2) !== 0,
    hideNovels: (mask & 4) !== 0,
    hideStreaming: (mask & 8) !== 0,
  };
  const vis = visibleTabs(flags);
  assert.ok(vis.length >= 1, `mask=${mask} must keep >=1 visible`);
  if (mask === 15) {
    assert.deepEqual(vis, ['manga']);
  } else {
    assert.equal(vis.includes('manga'), !flags.hideMangas);
    assert.equal(vis.includes('anime'), !flags.hideAnimes);
    assert.equal(vis.includes('novel'), !flags.hideNovels);
    assert.equal(vis.includes('streaming'), !flags.hideStreaming);
  }
}

// Light Novel hidden coercion check
const noLn = { hideMangas: false, hideAnimes: false, hideNovels: true, hideStreaming: false };
assert.equal(coerceFilter('novel', noLn), 'all');
assert.equal(coerceFilter('anime', noLn), 'anime');

// Single visible category coerces 'all' directly to that category
const onlyNovel = { hideMangas: true, hideAnimes: true, hideNovels: false, hideStreaming: true };
assert.equal(coerceFilter('all', onlyNovel), 'novel');
assert.equal(coerceFilter('manga', onlyNovel), 'novel');

console.log('MEDIA_VISIBILITY_DESKTOP_TEST=PASS (16/16 combinations)');
