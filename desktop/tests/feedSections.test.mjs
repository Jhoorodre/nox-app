import assert from 'node:assert/strict';
import {
  ALLOWED_FEED_TIMEOUT_SECONDS,
  DEFAULT_FEED_TIMEOUT_SECONDS,
  describeFeedSectionKind,
  migrateLegacyFeedConfig,
  moveSectionInMedia,
  normalizeFeedTimeoutSeconds,
  sanitizeFeedSections,
} from '../src/lib/feedSections.ts';

// 1. Timeout validation & default
assert.equal(DEFAULT_FEED_TIMEOUT_SECONDS, 45);
assert.deepEqual([...ALLOWED_FEED_TIMEOUT_SECONDS], [15, 30, 45, 60, 90, 120]);
assert.equal(normalizeFeedTimeoutSeconds(90), 90);
assert.equal(normalizeFeedTimeoutSeconds(5), 15);
assert.equal(normalizeFeedTimeoutSeconds(999), 120);
assert.equal(normalizeFeedTimeoutSeconds('invalid'), 45);

// 2. Non-destructive migration preserving multiple entries & legacy IDs
const sources = new Map([
  ['pkg.kuro::10', { key: 'pkg.kuro::10', pkgName: 'pkg.kuro', sourceId: '10', name: 'KuroMangas' }],
  ['pkg.other::20', { key: 'pkg.other::20', pkgName: 'pkg.other', sourceId: '20', name: 'Outra' }],
]);
const migrated = migrateLegacyFeedConfig(
  [
    { id: 'ss1', name: 'Fantasia', query: 'fantasy', sourceId: '10', sourceName: 'KuroMangas', pkgName: 'pkg.kuro', mediaType: 'manga', kind: 'saved_search' },
  ],
  { manga: ['pkg.kuro::10', 'pkg.other::20'] },
  sources,
);
assert.equal(migrated.length, 3);
assert.equal(new Set(migrated.map((x) => x.id)).size, 3);

// 3. Reordering multiple rows from the SAME extension across interleaved media
const rows = sanitizeFeedSections([
  { id: 'km-latest', mediaType: 'manga', pkgName: 'pkg.kuro', sourceId: '10', sourceName: 'KuroMangas', kind: 'latest' },
  { id: 'anime-1', mediaType: 'anime', pkgName: 'pkg.ani', sourceId: '99', sourceName: 'AniX', kind: 'latest' },
  { id: 'km-pop', mediaType: 'manga', pkgName: 'pkg.kuro', sourceId: '10', sourceName: 'KuroMangas', kind: 'popular' },
  { id: 'km-ss', mediaType: 'manga', pkgName: 'pkg.kuro', sourceId: '10', sourceName: 'KuroMangas', kind: 'saved_search', name: 'Fantasia', query: 'fantasia' },
  { id: 'km-filter', mediaType: 'manga', pkgName: 'pkg.kuro', sourceId: '10', sourceName: 'KuroMangas', kind: 'saved_search', name: 'Aventura', filters: [{ name: 'Genero' }] },
  { id: 'other-latest', mediaType: 'manga', pkgName: 'pkg.other', sourceId: '20', sourceName: 'Outra', kind: 'latest' },
]);
assert.equal(rows.filter((r) => r.mediaType === 'manga').length, 5);
const moved = moveSectionInMedia(rows, 'km-pop', -1, 'manga');
assert.deepEqual(
  moved.filter((r) => r.mediaType === 'manga').map((r) => r.id),
  ['km-pop', 'km-latest', 'km-ss', 'km-filter', 'other-latest'],
);
assert.equal(moved.find((r) => r.id === 'anime-1')?.mediaType, 'anime');
assert.equal(describeFeedSectionKind(rows[3]), 'Busca salva — Fantasia');
assert.equal(describeFeedSectionKind(rows[4]), 'Filtro salvo — Aventura');

console.log('FEED_SECTIONS_UNIT_TESTS_PASS');
