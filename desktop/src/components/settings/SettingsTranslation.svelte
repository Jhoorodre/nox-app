<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import { onMount } from 'svelte';
  import { LOCALE_LIST } from '../../lib/i18n';
  import Icon from '../Icon.svelte';
  import NoxSelect from '../ui/NoxSelect.svelte';

  let {
    t,
    aiProviders,
    onNotify,
  }: {
    t: Record<string, string>;
    aiProviders: Array<{ id: string; name: string }>;
    onNotify: (msg: string, kind?: 'ok' | 'err') => void;
  } = $props();

  let ocrProbe = $state<any | null>(null);
  let langVerdict = $state<any | null>(null);
  let sampleLangText = $state('Bom dia! Você está pronto para ler este capítulo agora?');
  let activeSecretProvider = $state('openai');
  let secretValue = $state('');
  let showAdvancedOcr = $state(false);
  let showNovelSection = $state(false);
  let showEndpoints = $state(false);

  let prefs = $state<Record<string, any>>({
    'tr.autoTranslateAfterDownload': true,
    'tr.autoTranslateManga': false,
    'tr.autoTranslateMangaRule': 0,
    'tr.autoTranslateMaxParallelPages': 12,
    'tr.autoTranslateNovels': true,
    'tr.autoTranslateOnlyCharging': false,
    'tr.autoTranslateOnlyWifi': false,
    'tr.autoTranslateSourceRule': 0,
    'tr.autoTranslateSourceLanguages': ['en', 'ja', 'ko', 'zh', 'pt', 'es', 'fr', 'de', 'it', 'id', 'tr', 'vi'],
    'tr.liveTranslateOnline': true,
    'tr.liveTranslateWholeChapter': false,
    'tr.preRenderDownloadedTranslations': true,
    'tr.saveTranslationDirectlyInCbz': false,
    'tr.strictOfflineMode': false,
    'tr.allowPaidKeyFallback': false,
    'tr.forceTranslate': false,
    'tr.translateFromLanguage': 'auto',
    'tr.translateToLanguage': 'pt-BR',
    'tr.translateSoundEffects': false,
    'tr.translationEngine': 10,
    'tr.translationFallbackEngine': 1,
    'tr.translationEngineModel': 'gemini-2.5-flash',
    'tr.translationEngineMaxOutputTokens': '8192',
    'tr.translationEngineTemperature': '0.3',
    'tr.translationFont': 3,
    'tr.balloonContourFitting': true,
    'tr.blendLetteringIntoArt': false,
    'tr.fontPerBalloonType': true,
    'tr.hybridInpainting': true,
    'tr.keepStylizedOriginal': true,
    'tr.inpainterAot': true,
    'tr.textCleanupEngine': 1,
    'tr.dbnetExperimental': false,
    'tr.ocrEngine': 9,
    'tr.ocrPerformanceProfile': 0,
    'tr.ocrReadingOrderMode': 0,
    'tr.ocrGeminiModel': 'gemini-2.5-flash',
    'tr.ocrCustomEndpoint': 'https://api.openai.com/v1/chat/completions',
    'tr.ocrCustomModel': 'gpt-4o-mini',
    'tr.ocrAzureVisionEndpoint': '',
    'tr.ocrPcServerUrl': '',
    'tr.ocrSpaceEngine': '2',
    'tr.openAiModel': 'gpt-4.1-mini',
    'tr.openAiVisionModel': 'gpt-4.1-mini',
    'tr.openRouterModel': 'google/gemini-2.5-flash',
    'tr.openRouterVisionModel': 'google/gemini-2.5-flash',
    'tr.anthropicModel': 'claude-3-5-haiku-latest',
    'tr.deepSeekModel': 'deepseek-chat',
    'tr.customOpenAiEndpoint': 'https://api.openai.com/v1/chat/completions',
    'tr.customOpenAiModel': 'gpt-4o-mini',
    'tr.azureTranslatorRegion': 'global',
    'tr.libreTranslateUrl': 'https://libretranslate.com/translate',
    'tr.myMemoryEmail': '',
    'tr.novelTranslateFromLanguage': 'auto',
    'tr.novelTranslateToLanguage': 'pt-BR',
    'tr.novelTranslationEngine': 10,
    'tr.novelTranslationFallbackEngine': 1,
    'tr.novelTranslationConcurrency': 3,
    'tr.novelTranslationAutoGlossary': true,
    'tr.novelTranslationPreserveHtml': true,
    'tr.novelTranslationStrictOfflineMode': false,
    'tr.glossaryJson': '{"Shadow Monarch": "Monarca das Sombras"}',
    'tr.apiCredentialProfilesJson': '[]',
  });

  const SECRET_KEYS = [
    { id: 'openai', label: 'OpenAI' },
    { id: 'openrouter', label: 'OpenRouter' },
    { id: 'gemini', label: 'Google Gemini' },
    { id: 'anthropic', label: 'Anthropic Claude' },
    { id: 'deepseek', label: 'DeepSeek' },
    { id: 'deepl', label: 'DeepL' },
    { id: 'azure', label: 'Azure Translator' },
    { id: 'libretranslate', label: 'LibreTranslate' },
    { id: 'custom_openai', label: 'OpenAI Compatível (Custom)' },
    { id: 'ocr_gemini', label: 'OCR — Gemini Vision' },
    { id: 'ocr_google', label: 'OCR — Google Vision' },
    { id: 'ocr_azure', label: 'OCR — Azure Vision' },
    { id: 'ocr_space', label: 'OCR.space' },
    { id: 'ocr_custom', label: 'OCR — Custom Endpoint' },
    { id: 'ocr_pc_key', label: 'OCR — PC Server Key' },
  ];

  onMount(async () => {
    try {
      const all = await invoke<Record<string, string>>('get_all_app_settings');
      for (const k of Object.keys(prefs)) {
        if (all[k] !== undefined) {
          try { prefs[k] = JSON.parse(all[k]); } catch {}
        }
      }
    } catch {}
  });

  async function save(key: string, val: any) {
    prefs[key] = val;
    try {
      await invoke('set_app_setting', { key, valueJson: JSON.stringify(val) });
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro salvando preferência de tradução.', 'err');
    }
  }

  async function saveSecret() {
    if (!secretValue.trim()) return;
    try {
      await invoke('save_api_secret', {
        key: `tr_${activeSecretProvider}_key`,
        value: secretValue.trim(),
      });
      secretValue = '';
      onNotify(`Chave salva com segurança para ${activeSecretProvider}.`, 'ok');
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro ao salvar chave.', 'err');
    }
  }
</script>

<div class="surface-card settings-section-card">
  <!-- Ultra OCR local probe -->
  <div style="display:flex;justify-content:space-between;align-items:center;gap:10px;flex-wrap:wrap">
    <div>
      <div style="font-weight:700">Ultra OCR (PP-OCRv6 local)</div>
      <div class="setting-sub">Reconhecimento offline de texto em mangás e manhwas</div>
    </div>
    <button type="button" class="btn btn-tonal btn-sm" onclick={async () => { ocrProbe = await invoke('ocr_probe'); }}>
      Verificar PP-OCRv6
    </button>
  </div>
  {#if ocrProbe}
    <div class="surface-card" style="padding:10px;border-color:{ocrProbe.ready ? 'var(--ok)' : 'var(--err)'}">
      <strong>{ocrProbe.backend}</strong>
      <div class="setting-sub">{ocrProbe.detail}</div>
    </div>
  {/if}

  <div class="pref-divider"></div>

  <!-- Idiomas & Automação -->
  <div style="font-weight:700">Tradução automática e idiomas</div>
  <div class="pref-row">
    <div class="pref-copy"><span class="pref-title">Idioma de origem</span></div>
    <NoxSelect
      value={prefs['tr.translateFromLanguage']}
      options={[
        { value: 'auto', label: 'Detectar automaticamente' },
        ...LOCALE_LIST.map((loc) => ({ value: loc.code, label: loc.label })),
      ]}
      onchange={(v) => save('tr.translateFromLanguage', String(v))}
    />
  </div>
  <div class="pref-row">
    <div class="pref-copy"><span class="pref-title">Idioma de saída</span></div>
    <NoxSelect
      value={prefs['tr.translateToLanguage']}
      options={LOCALE_LIST.map((loc) => ({ value: loc.code, label: loc.label }))}
      onchange={(v) => save('tr.translateToLanguage', String(v))}
    />
  </div>

  {#each [
    ['tr.autoTranslateAfterDownload', 'Traduzir automaticamente após download'],
    ['tr.autoTranslateManga', 'Ativar tradução automática em Mangás'],
    ['tr.autoTranslateNovels', 'Ativar tradução automática em Light Novels'],
    ['tr.preRenderDownloadedTranslations', 'Pré-renderizar páginas traduzidas baixadas'],
    ['tr.saveTranslationDirectlyInCbz', 'Salvar tradução diretamente dentro do CBZ'],
    ['tr.liveTranslateOnline', 'Tradução em tempo real (online)'],
    ['tr.liveTranslateWholeChapter', 'Traduzir capítulo inteiro em segundo plano'],
    ['tr.translateSoundEffects', 'Traduzir onomatopeias (SFX)'],
    ['tr.strictOfflineMode', 'Modo estritamente offline (sem APIs externas)'],
    ['tr.allowPaidKeyFallback', 'Permitir fallback para chave paga se gratuita falhar'],
    ['tr.forceTranslate', 'Forçar tradução mesmo se o capítulo já estiver no idioma de destino'],
  ] as [key, label]}
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">{label}</span></div>
      <button type="button" aria-label={label} class="nox-switch" class:on={prefs[key]} onclick={() => save(key, !prefs[key])}></button>
    </div>
  {/each}

  <div class="pref-row">
    <div class="pref-copy"><span class="pref-title">Páginas em paralelo ({prefs['tr.autoTranslateMaxParallelPages']})</span></div>
    <input type="range" min="1" max="24" value={prefs['tr.autoTranslateMaxParallelPages']} oninput={(e) => save('tr.autoTranslateMaxParallelPages', Number((e.currentTarget as HTMLInputElement).value))} />
  </div>

  <div class="pref-divider"></div>

  <!-- Renderização & Limpeza -->
  <div style="font-weight:700">Renderização e limpeza de balões</div>
  {#each [
    ['tr.balloonContourFitting', 'Ajustar texto ao contorno do balão'],
    ['tr.blendLetteringIntoArt', 'Mesclar tipografia na arte'],
    ['tr.fontPerBalloonType', 'Fonte automática por tipo de balão'],
    ['tr.hybridInpainting', 'Inpainting híbrido (preserva fundos)'],
    ['tr.keepStylizedOriginal', 'Preservar original quando muito estilizado'],
    ['tr.inpainterAot', 'Motor Inpainter AOT'],
    ['tr.dbnetExperimental', 'DBNet experimental (detecção de texto)'],
  ] as [key, label]}
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">{label}</span></div>
      <button type="button" aria-label={label} class="nox-switch" class:on={prefs[key]} onclick={() => save(key, !prefs[key])}></button>
    </div>
  {/each}

  <div class="pref-row">
    <div class="pref-copy"><span class="pref-title">Ordem de leitura do OCR</span></div>
    <NoxSelect
      value={prefs['tr.ocrReadingOrderMode']}
      options={[
        { value: 0, label: 'Automática' },
        { value: 1, label: 'Mangá (direita → esquerda)' },
        { value: 2, label: 'Ocidental / Webtoon (esquerda → direita)' },
      ]}
      onchange={(v) => save('tr.ocrReadingOrderMode', Number(v))}
    />
  </div>
  <div class="pref-row">
    <div class="pref-copy"><span class="pref-title">Perfil de desempenho do OCR</span></div>
    <NoxSelect
      value={prefs['tr.ocrPerformanceProfile']}
      options={[
        { value: 0, label: 'Equilibrado' },
        { value: 1, label: 'Alta velocidade' },
        { value: 2, label: 'Máxima precisão' },
      ]}
      onchange={(v) => save('tr.ocrPerformanceProfile', Number(v))}
    />
  </div>

  <div class="pref-divider"></div>

  <!-- Provedores IA & Cofre -->
  <div style="font-weight:700">Provedores de IA e chaves (cofre local criptografado)</div>
  <div style="display:flex;gap:8px;flex-wrap:wrap;align-items:center">
    <NoxSelect
      minWidth="200px"
      value={activeSecretProvider}
      options={[
        ...SECRET_KEYS.map((sk) => ({ value: sk.id, label: sk.label })),
        ...aiProviders.filter((p) => !SECRET_KEYS.some((s) => s.id === p.id)).map((p) => ({ value: p.id, label: p.name })),
      ]}
      onchange={(v) => (activeSecretProvider = String(v))}
    />
    <input class="nox-input" type="password" placeholder="API Key (salva localmente no cofre)" bind:value={secretValue} style="flex:1;min-width:200px" />
    <button type="button" class="btn btn-primary btn-sm" onclick={saveSecret}>Salvar chave</button>
  </div>

  <button type="button" class="btn btn-ghost btn-sm" style="align-self:flex-start" onclick={() => (showEndpoints = !showEndpoints)}>
    {showEndpoints ? 'Ocultar' : 'Mostrar'} modelos e endpoints personalizados
  </button>
  {#if showEndpoints}
    <div style="display:grid;grid-template-columns:repeat(auto-fit,minmax(230px,1fr));gap:10px">
      <label class="setting-sub">Modelo OpenAI<input class="nox-input" style="width:100%" value={prefs['tr.openAiModel']} onblur={(e) => save('tr.openAiModel', (e.currentTarget as HTMLInputElement).value)} /></label>
      <label class="setting-sub">Modelo OpenRouter<input class="nox-input" style="width:100%" value={prefs['tr.openRouterModel']} onblur={(e) => save('tr.openRouterModel', (e.currentTarget as HTMLInputElement).value)} /></label>
      <label class="setting-sub">Modelo Anthropic<input class="nox-input" style="width:100%" value={prefs['tr.anthropicModel']} onblur={(e) => save('tr.anthropicModel', (e.currentTarget as HTMLInputElement).value)} /></label>
      <label class="setting-sub">Modelo DeepSeek<input class="nox-input" style="width:100%" value={prefs['tr.deepSeekModel']} onblur={(e) => save('tr.deepSeekModel', (e.currentTarget as HTMLInputElement).value)} /></label>
      <label class="setting-sub">Modelo Gemini OCR<input class="nox-input" style="width:100%" value={prefs['tr.ocrGeminiModel']} onblur={(e) => save('tr.ocrGeminiModel', (e.currentTarget as HTMLInputElement).value)} /></label>
      <label class="setting-sub">Endpoint Custom OpenAI<input class="nox-input" style="width:100%" value={prefs['tr.customOpenAiEndpoint']} onblur={(e) => save('tr.customOpenAiEndpoint', (e.currentTarget as HTMLInputElement).value)} /></label>
      <label class="setting-sub">Região Azure Translator<input class="nox-input" style="width:100%" value={prefs['tr.azureTranslatorRegion']} onblur={(e) => save('tr.azureTranslatorRegion', (e.currentTarget as HTMLInputElement).value)} /></label>
      <label class="setting-sub">URL LibreTranslate<input class="nox-input" style="width:100%" value={prefs['tr.libreTranslateUrl']} onblur={(e) => save('tr.libreTranslateUrl', (e.currentTarget as HTMLInputElement).value)} /></label>
      <label class="setting-sub">URL Servidor OCR PC<input class="nox-input" style="width:100%" value={prefs['tr.ocrPcServerUrl']} onblur={(e) => save('tr.ocrPcServerUrl', (e.currentTarget as HTMLInputElement).value)} /></label>
      <label class="setting-sub">E-mail MyMemory<input class="nox-input" style="width:100%" value={prefs['tr.myMemoryEmail']} onblur={(e) => save('tr.myMemoryEmail', (e.currentTarget as HTMLInputElement).value)} /></label>
      <label class="setting-sub">Temperatura IA<input class="nox-input" style="width:100%" value={prefs['tr.translationEngineTemperature']} onblur={(e) => save('tr.translationEngineTemperature', (e.currentTarget as HTMLInputElement).value)} /></label>
      <label class="setting-sub">Máx. tokens de saída<input class="nox-input" style="width:100%" value={prefs['tr.translationEngineMaxOutputTokens']} onblur={(e) => save('tr.translationEngineMaxOutputTokens', (e.currentTarget as HTMLInputElement).value)} /></label>
    </div>
  {/if}

  <button type="button" class="btn btn-ghost btn-sm" style="align-self:flex-start" onclick={() => (showNovelSection = !showNovelSection)}>
    {showNovelSection ? 'Ocultar' : 'Mostrar'} tradução de Light Novels
  </button>
  {#if showNovelSection}
    <div style="display:flex;flex-direction:column;gap:8px">
      {#each [
        ['tr.novelTranslationAutoGlossary', 'Glossário automático para novels'],
        ['tr.novelTranslationPreserveHtml', 'Preservar formatação HTML da novel'],
        ['tr.novelTranslationStrictOfflineMode', 'Novels: modo estritamente offline'],
      ] as [key, label]}
        <div class="pref-row">
          <div class="pref-copy"><span class="pref-title">{label}</span></div>
          <button type="button" aria-label={label} class="nox-switch" class:on={prefs[key]} onclick={() => save(key, !prefs[key])}></button>
        </div>
      {/each}
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Concorrência ({prefs['tr.novelTranslationConcurrency']})</span></div>
        <input type="range" min="1" max="8" value={prefs['tr.novelTranslationConcurrency']} oninput={(e) => save('tr.novelTranslationConcurrency', Number((e.currentTarget as HTMLInputElement).value))} />
      </div>
    </div>
  {/if}

  <div class="pref-divider"></div>
  <div>
    <div class="setting-sub" style="margin-bottom:4px">Glossário de termos (JSON)</div>
    <textarea class="nox-textarea" rows="2" value={prefs['tr.glossaryJson']} onblur={(e) => save('tr.glossaryJson', (e.currentTarget as HTMLTextAreaElement).value)}></textarea>
  </div>

  <div class="pref-divider"></div>
  <div style="font-weight:700">{t.smartLangTitle}</div>
  <textarea class="nox-textarea" rows="2" bind:value={sampleLangText}></textarea>
  <div style="display:flex;gap:10px;align-items:center;flex-wrap:wrap">
    <button type="button" class="btn btn-primary btn-sm" onclick={async () => {
      langVerdict = await invoke('detect_language_smart', {
        sampleText: sampleLangText,
        targetLang: prefs['tr.translateToLanguage'],
        forceTranslate: Boolean(prefs['tr.forceTranslate']),
      });
    }}>
      <Icon name="translate" size={16} /> <span>{t.smartLangCheck}</span>
    </button>
  </div>
  {#if langVerdict}
    {@const skipped = langVerdict.decision === 'SKIPPED_SAME_LANGUAGE'}
    <div class="surface-card" style="padding:12px;border-color:{skipped ? 'var(--ok)' : 'var(--accent)'}">
      <strong>{skipped ? t.skippedSameLang : t.shouldTranslate}</strong>
      <div class="setting-sub" style="margin-top:4px">
        Idioma detectado: {langVerdict.detectedLang} (confiança {Math.round((langVerdict.confidence ?? 0) * 100)}%)
      </div>
    </div>
  {/if}
</div>
