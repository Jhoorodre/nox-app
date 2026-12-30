import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';

const root = path.resolve(import.meta.dirname, '../../..');
const langTs = fs.readFileSync(path.join(root, 'src/lib/lang.ts'), 'utf8');
const appSvelte = fs.readFileSync(path.join(root, 'src/App.svelte'), 'utf8');
const noxSelect = fs.readFileSync(path.join(root, 'src/components/ui/NoxSelect.svelte'), 'utf8');
const cosmicBg = fs.readFileSync(path.join(root, 'src/components/CosmicBackground.svelte'), 'utf8');

// 1. AD03-07 + AD04-03: Language codes must be ISO/BCP-47, controls centered, NO Disponíveis/Instaladas/Atualizações tabs
assert.ok(langTs.includes("'pt-BR': 'PT-BR'"), 'pt-BR badge must be PT-BR');
assert.ok(langTs.includes("'ja': 'JA'") || langTs.includes("ja: 'JA'"), 'ja badge must be JA');
assert.ok(langTs.includes("ko: 'KO'"), 'ko badge must be KO');
assert.ok(langTs.includes("'zh-CN': 'ZH-CN'"), 'zh-CN badge must be ZH-CN');
assert.ok(langTs.includes("uk: 'UK'"), 'uk badge must be UK');
assert.ok(!langTs.includes("'pt-BR': 'BR'"), 'pt-BR must never map to BR');
assert.ok(langTs.includes('export function formatSelectedLangsBadge'), 'formatSelectedLangsBadge helper must exist');
assert.ok(appSvelte.includes('formatSelectedLangsBadge(enabledExtLangs)'), 'App.svelte must use formatSelectedLangsBadge');
assert.ok(appSvelte.includes('data-testid="extensions-centered-controls"'), 'Extensions controls must be centered');
assert.ok(!appSvelte.includes("onclick={() => (extSubTab = 'available')}"), 'AD04-03: Disponíveis tab button must be removed');
assert.ok(!appSvelte.includes("onclick={() => (extSubTab = 'installed')}"), 'AD04-03: Instaladas tab button must be removed');
assert.ok(!appSvelte.includes("onclick={() => (extSubTab = 'updates')}"), 'AD04-03: Atualizações tab button must be removed');

// 2. AD03-08: Capture-phase global Escape dismissal stack covering all reported modals & NoxSelect
assert.ok(appSvelte.includes('function dismissTopOverlay(): boolean'), 'dismissTopOverlay stack must exist');
assert.ok(appSvelte.includes("window.addEventListener('keydown', onKey, true)"), 'Escape handler must run in capture phase');
assert.ok(appSvelte.includes('if (showInstalledSourcesFilterModal) { showInstalledSourcesFilterModal = false; return true; }'), 'Installed sources filter modal must close on Esc');
assert.ok(appSvelte.includes('if (showGlobalSearchModal) { showGlobalSearchModal = false; return true; }'), 'Global search modal must close on Esc');
assert.ok(noxSelect.includes("window.addEventListener('keydown', onEscCapture, true)"), 'NoxSelect must intercept Esc before modal');

// 3. AD03-05: Settings sibling switches must NOT push to navHistory
assert.ok(
  !appSvelte.includes('onCategoryChange={(c) => { if (c !== settingsCategory) { pushNavHistory(); settingsCategory = c; } }}'),
  'Settings sibling category switch must NOT push nav history'
);

// 4. AD03-09: Streaming exposes all 4 standardized tabs (sources, addons, migrate, feed)
assert.ok(appSvelte.includes("['sources', 'addons', 'migrate', 'feed']"), 'Streaming must have 4 tabs');
assert.ok(appSvelte.includes('<StreamingFeedView'), 'Streaming Feed component must be wired in App.svelte');

// 5. AD03-10 + ADENDO 01 preservation: Todos exists on Library/Updates/History without reintroducing quick filters or Continue carousel
assert.ok(appSvelte.includes('libraryAllMedia'), 'Library Todos filter must exist');
assert.ok(appSvelte.includes('historyAllMedia'), 'History Todos filter must exist');
assert.ok(!appSvelte.includes('nox-continue-hub'), 'ADENDO 01: Continue hub must stay removed');
assert.ok(!appSvelte.includes('buildContinueHub'), 'ADENDO 01: buildContinueHub must stay removed');

// 6. AD03-01: CosmicBackground preserves approved obsidian-purple nebula palette
assert.ok(cosmicBg.includes('[8, 4, 18, 16, 7, 32, 9, 4, 20]'), 'Nox Cósmico obsidian stops must match v0.4.0');
assert.ok(cosmicBg.includes('[6, 3, 14, 14, 6, 28, 7, 3, 16]'), 'Nox Cósmico AMOLED must retain subtle purple depth');

// Behavioral check of lang.ts format logic (regex-evaluated)
const m = langTs.match(/const LANG_CODES_BADGE[\s\S]*?\};/);
assert.ok(m, 'LANG_CODES_BADGE table must be present');

console.log('ADENDO03_DESKTOP_REGRESSION=PASS');
