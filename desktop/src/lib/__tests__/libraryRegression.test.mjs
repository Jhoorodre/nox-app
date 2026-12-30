// ADENDO 01 — R14 Parte 2: Regression guard ensuring the main Library view stays clean
// (no permanent horizontal quick-filter bar and no "Continuar de onde parou" carousel).
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const appSvelte = fs.readFileSync(path.resolve(__dirname, '../../App.svelte'), 'utf8');
const smartLib = fs.readFileSync(path.resolve(__dirname, '../smartLibrary.ts'), 'utf8');
const sheetSvelte = fs.readFileSync(path.resolve(__dirname, '../../components/LibrarySettingsSheet.svelte'), 'utf8');

// 1. Forbidden elements removed from main Library (App.svelte)
const libStart = appSvelte.indexOf("{:else if activeTab === 'library'}");
const libEnd = appSvelte.indexOf("{:else if activeTab === 'updates'}", libStart);
const libSection = libStart >= 0 && libEnd > libStart ? appSvelte.slice(libStart, libEnd) : appSvelte;
assert.equal(appSvelte.includes('nox-continue-hub'), false, 'nox-continue-hub must not be in App.svelte');
assert.equal(appSvelte.includes('Continuar de onde parou'), false, '"Continuar de onde parou" must not be in App.svelte');
assert.equal(appSvelte.includes('continueHubItems'), false, 'continueHubItems derived state must be removed');
assert.equal(appSvelte.includes('buildContinueHub'), false, 'buildContinueHub import must be removed from App.svelte');
assert.equal(appSvelte.includes('smart-shelf-all'), false, 'Horizontal smart-shelf bar must not be in App.svelte');
assert.equal(libSection.includes('Paradas +30d'), false, '"Paradas +30d" chip must not be permanently exposed in Library section');
assert.equal(appSvelte.includes('aria-label="Prateleiras inteligentes"'), false, 'Quick-filter bar group must not be in App.svelte');
assert.equal(appSvelte.includes('<span>Salvar filtro</span>'), false, '"Salvar filtro" button must not be permanently exposed in App.svelte');

// 2. Exclusive unused Continue Hub engine removed from smartLibrary.ts
assert.equal(smartLib.includes('function buildContinueHub'), false, 'buildContinueHub must be removed from smartLibrary.ts');

// 3. Filtering power preserved inside LibrarySettingsSheet.svelte
assert.equal(sheetSvelte.includes('sheet-smart-shelf-'), true, 'Smart shelves must live inside LibrarySettingsSheet');
assert.equal(sheetSvelte.includes('Paradas +30d'), true, '"Paradas +30d" must remain accessible inside LibrarySettingsSheet');
assert.equal(sheetSvelte.includes('sheet-save-filter-btn'), true, 'Save filter action must remain accessible inside LibrarySettingsSheet');

// 4. Streaming media type present in Telegram UI
const tgModal = fs.readFileSync(path.resolve(__dirname, '../../components/TelegramCloudManagerModal.svelte'), 'utf8');
const tgSettings = fs.readFileSync(path.resolve(__dirname, '../../components/settings/SettingsTelegram.svelte'), 'utf8');
assert.equal(tgModal.includes("'STREAMING'"), true, 'TelegramCloudManagerModal must include STREAMING');
assert.equal(tgSettings.includes('tg.streamingChatId'), true, 'SettingsTelegram must expose tg.streamingChatId');

console.log('ADENDO01_AND_V02_REGRESSION_GUARD=PASS');
