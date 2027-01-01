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
  let secretStatus = $state<Record<string, boolean>>({});
  let secretBusy = $state(false);
  let glossaryError = $state('');
  let profilesError = $state('');

  const SOURCE_LANG_OPTIONS = [
    'en', 'ja', 'ko', 'zh', 'pt', 'es', 'fr', 'de', 'it', 'id', 'tr', 'vi', 'pl', 'nl', 'ru', 'uk', 'ar',
  ];

  const TRANSLATION_ENGINE_OPTIONS = [
    { value: 10, label: 'Ultra Tradução (Recomendado • Híbrido Gratuito)' },
    { value: 0, label: 'Motor local offline (Nox Offline)' },
    { value: 1, label: 'Google Translate' },
    { value: 9, label: 'MyMemory (Online Gratuito)' },
    { value: 2, label: 'Gemini AI [API KEY]' },
    { value: 3, label: 'Groq Cloud [API KEY]' },
    { value: 4, label: 'DeepL [API KEY]' },
    { value: 5, label: 'Azure Translator [F0 / API KEY]' },
    { value: 6, label: 'DeepSeek [API KEY]' },
    { value: 7, label: 'LibreTranslate [Open Source]' },
    { value: 8, label: 'Custom OpenAI / Ollama [API]' },
    { value: 11, label: 'Grok (xAI) [API KEY]' },
    { value: 12, label: 'OpenRouter' },
    { value: 13, label: 'OpenAI [API KEY]' },
    { value: 14, label: 'Anthropic Claude [API KEY]' },
  ];

  const FALLBACK_ENGINE_OPTIONS = [
    { value: 0, label: 'Nenhum' },
    { value: 1, label: 'Motor local offline (Nox Offline)' },
    { value: 2, label: 'Google Translate' },
    { value: 3, label: 'MyMemory' },
  ];

  const OCR_ENGINE_OPTIONS = [
    { value: 9, label: 'Ultra OCR / PP-OCRv6 (Local Recomendado)' },
    { value: 0, label: 'OCR Local Leve (ONNX)' },
    { value: 1, label: 'PaddleOCR (Local)' },
    { value: 2, label: 'Auto Smart (Local)' },
    { value: 3, label: 'DBNet Híbrido (Local)' },
    { value: 10, label: 'Servidor OCR PC (LAN)' },
    { value: 4, label: 'OCR.space [API KEY]' },
    { value: 5, label: 'Gemini Vision [API KEY]' },
    { value: 6, label: 'Google Cloud Vision [API KEY]' },
    { value: 7, label: 'Azure AI Vision [API KEY]' },
    { value: 11, label: 'OpenRouter Vision [API KEY]' },
    { value: 12, label: 'OpenAI Vision [API KEY]' },
    { value: 8, label: 'Custom Vision API [API KEY]' },
  ];

  const CLEANUP_ENGINE_OPTIONS = [
    { value: 0, label: 'Preenchimento de cor (padrão)' },
    { value: 1, label: 'AOT-GAN' },
    { value: 2, label: 'Máscara BubblePop + AOT-GAN' },
  ];

  const TRANSLATION_FONT_OPTIONS = [
    { value: 3, label: 'Bubble Sans (Scan HQ)' },
    { value: 1, label: 'Manga Master BB' },
    { value: 6, label: 'Comic Neue' },
    { value: 7, label: 'Bangers (Impacto)' },
    { value: 8, label: 'Patrick Hand (Manuscrita)' },
    { value: 9, label: 'Comic Neue Itálica' },
    { value: 4, label: 'ComicSpice' },
    { value: 5, label: 'Balsamiq Sans' },
  ];

  const AUTO_TRANSLATE_RULE_OPTIONS = [
    { value: 0, label: 'Seguir regra global' },
    { value: 1, label: 'Sempre traduzir' },
    { value: 2, label: 'Nunca traduzir' },
  ];

  const OCR_SPACE_ENGINE_OPTIONS = [
    { value: '1', label: 'Engine 1 (Rápido)' },
    { value: '2', label: 'Engine 2 (Precisão / Mangá)' },
  ];

  let prefs = $state<Record<string, any>>({
    'tr.autoTranslateAfterDownload': false,
    'tr.autoTranslateManga': false,
    'tr.autoTranslateMangaRule': 0,
    'tr.autoTranslateMaxParallelPages': 12,
    'tr.autoTranslateNovels': false,
    'tr.autoTranslateOnlyCharging': false,
    'tr.autoTranslateOnlyWifi': false,
    'tr.autoTranslateSourceRule': 0,
    'tr.autoTranslateSourceLanguages': [...SOURCE_LANG_OPTIONS],
    'tr.liveTranslateOnline': false,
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
    'tr.translationEngineModel': 'gemini-3.8-flash',
    'tr.translationEngineMaxOutputTokens': '8192',
    'tr.translationEngineTemperature': '0.3',
    'tr.translationFont': 3,
    'tr.novelTranslationFont': 3,
    'tr.translationProviderModel': '',
    'tr.novelTranslationEngineModel': '',
    'tr.novelTranslationEngine': 10,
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
    'tr.openRouterAuthMethod': 'api_key',
    'tr.openRouterAccountLabel': '',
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
    { id: 'ocr_pc_server_password', label: 'OCR — PC Server Password' },
  ];

  const allSecretEntries = $derived([
    ...SECRET_KEYS,
    ...aiProviders
      .filter((p) => !SECRET_KEYS.some((s) => s.id === p.id))
      .map((p) => ({ id: p.id, label: p.name })),
  ]);

  const activeSecretConfigured = $derived(Boolean(secretStatus[activeSecretProvider]));
  const configuredSecretsCount = $derived(
    allSecretEntries.filter((sk) => secretStatus[sk.id]).length
  );

  async function refreshSecretStatus(id: string) {
    try {
      const present = await invoke<boolean>('has_api_secret', { key: `tr_${id}_key` });
      secretStatus = { ...secretStatus, [id]: Boolean(present) };
    } catch {
      secretStatus = { ...secretStatus, [id]: false };
    }
  }

  async function refreshAllSecretStatuses() {
    const results = await Promise.all(
      allSecretEntries.map(async (sk) => {
        try {
          const present = await invoke<boolean>('has_api_secret', { key: `tr_${sk.id}_key` });
          return [sk.id, Boolean(present)] as const;
        } catch {
          return [sk.id, false] as const;
        }
      })
    );
    const next: Record<string, boolean> = {};
    for (const [id, present] of results) next[id] = present;
    secretStatus = next;
  }

  onMount(async () => {
    try {
      const all = await invoke<Record<string, string>>('get_all_app_settings');
      for (const k of Object.keys(prefs)) {
        if (all[k] !== undefined) {
          try {
            prefs[k] = JSON.parse(all[k]);
          } catch {}
        }
      }
      if (!Array.isArray(prefs['tr.autoTranslateSourceLanguages'])) {
        prefs['tr.autoTranslateSourceLanguages'] = [...SOURCE_LANG_OPTIONS];
      }
    } catch {}
    await refreshAllSecretStatuses();
  });

  async function save(key: string, val: any) {
    prefs[key] = val;
    window.dispatchEvent(new CustomEvent('nox-translation-pref-changed', { detail: { key, value: val } }));
    try {
      await invoke('set_app_setting', { key, valueJson: JSON.stringify(val) });
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro salvando preferência de tradução.', 'err');
    }
  }

  function toggleSourceLang(code: string) {
    const current: string[] = Array.isArray(prefs['tr.autoTranslateSourceLanguages'])
      ? prefs['tr.autoTranslateSourceLanguages']
      : [];
    const next = current.includes(code)
      ? current.filter((c) => c !== code)
      : [...current, code];
    save('tr.autoTranslateSourceLanguages', next);
  }

  function saveJsonPref(key: 'tr.glossaryJson' | 'tr.apiCredentialProfilesJson', raw: string) {
    const trimmed = raw.trim();
    try {
      const parsed = JSON.parse(trimmed || (key === 'tr.glossaryJson' ? '{}' : '[]'));
      if (key === 'tr.glossaryJson') {
        glossaryError = parsed && typeof parsed === 'object' && !Array.isArray(parsed)
          ? ''
          : 'O glossário deve ser um objeto JSON chave-valor.';
      } else {
        profilesError = Array.isArray(parsed)
          ? ''
          : 'Os perfis de credenciais devem ser um array JSON.';
      }
    } catch {
      if (key === 'tr.glossaryJson') glossaryError = 'JSON inválido no glossário.';
      else profilesError = 'JSON inválido nos perfis de credenciais.';
    }
    save(key, raw);
  }

  async function saveSecret() {
    const trimmed = secretValue.trim();
    if (!trimmed || secretBusy) return;
    secretBusy = true;
    const providerId = activeSecretProvider;
    try {
      await invoke('save_api_secret', {
        key: `tr_${providerId}_key`,
        value: trimmed,
      });
      secretValue = '';
      await refreshSecretStatus(providerId);
      onNotify(`Chave salva com segurança para ${providerId}.`, 'ok');
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro ao salvar chave.', 'err');
    } finally {
      secretBusy = false;
    }
  }
</script>

<div class="surface-card settings-section-card">
  <!-- Compact Desktop Hub Strip -->
  <div style="display:flex;gap:8px;flex-wrap:wrap;align-items:center">
    <button type="button" class="chip active" onclick={() => document.getElementById('tr-sec-novels')?.scrollIntoView({ behavior: 'smooth', block: 'start' })}>Light Novels</button>
    <button type="button" class="chip" onclick={() => document.getElementById('tr-sec-manga')?.scrollIntoView({ behavior: 'smooth', block: 'start' })}>Mangá &amp; OCR</button>
    <button type="button" class="chip" onclick={() => document.getElementById('tr-sec-keys')?.scrollIntoView({ behavior: 'smooth', block: 'start' })}>Provedores &amp; Chaves</button>
    <button type="button" class="chip" onclick={() => document.getElementById('tr-sec-offline')?.scrollIntoView({ behavior: 'smooth', block: 'start' })}>Pacotes offline</button>
  </div>

  <!-- Tradução de Light Novels (destacada e expandida acima da dobra!) -->
  <details id="tr-sec-novels" class="nox-expander" open>
    <summary>Tradução de Light Novels</summary>
    <div class="expander-body">
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Idioma de origem (Novels)</span></div>
        <NoxSelect
          value={prefs['tr.novelTranslateFromLanguage']}
          options={[
            { value: 'auto', label: 'Detectar automaticamente' },
            ...LOCALE_LIST.map((loc) => ({ value: loc.code, label: loc.label })),
          ]}
          onchange={(v) => save('tr.novelTranslateFromLanguage', String(v))}
        />
      </div>
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Idioma de saída (Novels)</span></div>
        <NoxSelect
          value={prefs['tr.novelTranslateToLanguage']}
          options={LOCALE_LIST.map((loc) => ({ value: loc.code, label: loc.label }))}
          onchange={(v) => save('tr.novelTranslateToLanguage', String(v))}
        />
      </div>
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Motor de tradução (Novels)</span></div>
        <NoxSelect
          minWidth="240px"
          value={Number(prefs['tr.novelTranslationEngine'])}
          options={TRANSLATION_ENGINE_OPTIONS}
          onchange={(v) => save('tr.novelTranslationEngine', Number(v))}
        />
      </div>
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Motor de fallback (Novels)</span></div>
        <NoxSelect
          minWidth="200px"
          value={Number(prefs['tr.novelTranslationFallbackEngine'])}
          options={FALLBACK_ENGINE_OPTIONS}
          onchange={(v) => save('tr.novelTranslationFallbackEngine', Number(v))}
        />
      </div>
      {#each [
        ['tr.novelTranslationAutoGlossary', 'Glossário automático para novels'],
        ['tr.novelTranslationPreserveHtml', 'Preservar formatação HTML da novel'],
        ['tr.novelTranslationStrictOfflineMode', 'Novels: modo estritamente offline'],
        ['tr.onlineTranslationConsentGranted', 'Consentimento para tradução online concedido'],
        ['tr.userDeclinedOnlineTranslation', 'Tradução online recusada pelo usuário'],
      ] as [key, label]}
        <div class="pref-row">
          <div class="pref-copy"><span class="pref-title">{label}</span></div>
          <button role="switch" aria-checked={prefs[key]} type="button" aria-label={label} class="nox-switch" class:on={prefs[key]} onclick={() => save(key, !prefs[key])}></button>
        </div>
      {/each}
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Concorrência ({prefs['tr.novelTranslationConcurrency']})</span></div>
        <input type="range" min="1" max="8" value={prefs['tr.novelTranslationConcurrency']} oninput={(e) => save('tr.novelTranslationConcurrency', Number((e.currentTarget as HTMLInputElement).value))} />
      </div>
    </div>
  </details>

  <!-- Ultra OCR local probe -->
  <div id="tr-sec-offline" style="display:flex;justify-content:space-between;align-items:center;gap:10px;flex-wrap:wrap">
    <div>
      <div style="font-weight:700">Ultra OCR (PP-OCRv6 local) &amp; Pacotes offline</div>
      <div class="setting-sub">Reconhecimento offline de texto em mangás e manhwas (ONNX / PaddleOCR local no desktop)</div>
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

  <!-- Idiomas & Motores principais -->
  <div id="tr-sec-manga" style="font-weight:700">Tradução automática e idiomas</div>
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
  <div class="pref-row">
    <div class="pref-copy">
      <span class="pref-title">Motor de tradução (Mangás)</span>
      <span class="setting-sub">Motor primário para balões e páginas</span>
    </div>
    <NoxSelect
      minWidth="240px"
      value={Number(prefs['tr.translationEngine'])}
      options={TRANSLATION_ENGINE_OPTIONS}
      onchange={(v) => save('tr.translationEngine', Number(v))}
    />
  </div>
  <div class="pref-row">
    <div class="pref-copy">
      <span class="pref-title">Motor de fallback</span>
      <span class="setting-sub">Usado quando o motor principal falhar</span>
    </div>
    <NoxSelect
      minWidth="200px"
      value={Number(prefs['tr.translationFallbackEngine'])}
      options={FALLBACK_ENGINE_OPTIONS}
      onchange={(v) => save('tr.translationFallbackEngine', Number(v))}
    />
  </div>
  <div class="pref-row">
    <div class="pref-copy">
      <span class="pref-title">Motor de OCR</span>
      <span class="setting-sub">Reconhecimento local (offline), LAN ou API online</span>
    </div>
    <NoxSelect
      minWidth="240px"
      value={Number(prefs['tr.ocrEngine'])}
      options={OCR_ENGINE_OPTIONS}
      onchange={(v) => save('tr.ocrEngine', Number(v))}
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
      <button role="switch" aria-checked={prefs[key]} type="button" aria-label={label} class="nox-switch" class:on={prefs[key]} onclick={() => save(key, !prefs[key])}></button>
    </div>
  {/each}

  <div class="pref-row">
    <div class="pref-copy"><span class="pref-title">Páginas em paralelo ({prefs['tr.autoTranslateMaxParallelPages']})</span></div>
    <input type="range" min="1" max="24" value={prefs['tr.autoTranslateMaxParallelPages']} oninput={(e) => save('tr.autoTranslateMaxParallelPages', Number((e.currentTarget as HTMLInputElement).value))} />
  </div>

  <div class="pref-row">
    <div class="pref-copy">
      <span class="pref-title">Concorrência segura da fila de tradução</span>
      <span class="setting-sub">Reduz automaticamente para 1 durante leitura ou reprodução de vídeo</span>
    </div>
    <NoxSelect
      value={Number(prefs['tr.queueConcurrency'] ?? 0)}
      options={[
        { value: 0, label: 'Automático (Recomendado)' },
        { value: 1, label: '1 capítulo por vez' },
        { value: 2, label: '2 capítulos simultâneos' },
        { value: 3, label: '3 capítulos simultâneos' },
        { value: 4, label: '4 capítulos simultâneos' },
      ]}
      onchange={(v) => save('tr.queueConcurrency', Number(v))}
    />
  </div>

  <!-- Regras de tradução automática (Expander) -->
  <details class="nox-expander">
    <summary>Regras de tradução automática e idiomas de origem</summary>
    <div class="expander-body">
      <div class="pref-row">
        <div class="pref-copy">
          <span class="pref-title">Regra padrão por fonte</span>
          <span class="setting-sub">Política inicial aplicada às fontes sem override</span>
        </div>
        <NoxSelect
          value={Number(prefs['tr.autoTranslateSourceRule'])}
          options={AUTO_TRANSLATE_RULE_OPTIONS}
          onchange={(v) => save('tr.autoTranslateSourceRule', Number(v))}
        />
      </div>
      <div class="pref-row">
        <div class="pref-copy">
          <span class="pref-title">Regra padrão por obra (mangá)</span>
          <span class="setting-sub">Política inicial aplicada a obras sem override</span>
        </div>
        <NoxSelect
          value={Number(prefs['tr.autoTranslateMangaRule'])}
          options={AUTO_TRANSLATE_RULE_OPTIONS}
          onchange={(v) => save('tr.autoTranslateMangaRule', Number(v))}
        />
      </div>
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Somente em Wi-Fi</span></div>
        <button role="switch" aria-checked={prefs['tr.autoTranslateOnlyWifi']} type="button" aria-label="Somente em Wi-Fi" class="nox-switch" class:on={prefs['tr.autoTranslateOnlyWifi']} onclick={() => save('tr.autoTranslateOnlyWifi', !prefs['tr.autoTranslateOnlyWifi'])}></button>
      </div>
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Somente carregando</span></div>
        <button role="switch" aria-checked={prefs['tr.autoTranslateOnlyCharging']} type="button" aria-label="Somente carregando" class="nox-switch" class:on={prefs['tr.autoTranslateOnlyCharging']} onclick={() => save('tr.autoTranslateOnlyCharging', !prefs['tr.autoTranslateOnlyCharging'])}></button>
      </div>
      <div class="field-block">
        <span class="pref-title">Idiomas de origem permitidos na tradução automática</span>
        <span class="setting-sub">Clique para ativar ou desativar cada código de idioma</span>
        <div class="lang-chips">
          {#each SOURCE_LANG_OPTIONS as code}
            {@const active = Array.isArray(prefs['tr.autoTranslateSourceLanguages']) && prefs['tr.autoTranslateSourceLanguages'].includes(code)}
            <button
              type="button"
              class="lang-chip"
              class:active
              aria-pressed={active}
              onclick={() => toggleSourceLang(code)}
            >
              {code.toUpperCase()}
            </button>
          {/each}
        </div>
      </div>
    </div>
  </details>

  <div class="pref-divider"></div>

  <!-- Renderização & Limpeza -->
  <div style="font-weight:700">Renderização e limpeza de balões</div>
  <div class="pref-row">
    <div class="pref-copy"><span class="pref-title">Fonte da tradução</span></div>
    <NoxSelect
      minWidth="220px"
      value={Number(prefs['tr.translationFont'])}
      options={TRANSLATION_FONT_OPTIONS}
      onchange={(v) => save('tr.translationFont', Number(v))}
    />
  </div>
  <div class="pref-row">
    <div class="pref-copy"><span class="pref-title">Motor de limpeza de texto</span></div>
    <NoxSelect
      minWidth="230px"
      value={Number(prefs['tr.textCleanupEngine'])}
      options={CLEANUP_ENGINE_OPTIONS}
      onchange={(v) => save('tr.textCleanupEngine', Number(v))}
    />
  </div>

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
      <button role="switch" aria-checked={prefs[key]} type="button" aria-label={label} class="nox-switch" class:on={prefs[key]} onclick={() => save(key, !prefs[key])}></button>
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
  <div id="tr-sec-keys" style="display:flex;align-items:center;justify-content:space-between;gap:10px;flex-wrap:wrap">
    <div style="font-weight:700">Provedores de IA e chaves (cofre local criptografado)</div>
    <span class="secret-badge" class:configured={configuredSecretsCount > 0}>
      {configuredSecretsCount}/{allSecretEntries.length} configurada(s)
    </span>
  </div>
  <div style="display:flex;gap:8px;flex-wrap:wrap;align-items:center">
    <NoxSelect
      minWidth="215px"
      value={activeSecretProvider}
      options={allSecretEntries.map((sk) => ({
        value: sk.id,
        label: sk.label,
      }))}
      onchange={(v) => (activeSecretProvider = String(v))}
    />
    <span class="secret-badge" class:configured={activeSecretConfigured}>
      {activeSecretConfigured ? 'Configurada' : 'Não configurada'}
    </span>
    <input class="nox-input" type="password" placeholder="API Key / senha (salva no cofre local)" bind:value={secretValue} style="flex:1;min-width:200px" />
    <button type="button" class="btn btn-primary btn-sm" disabled={secretBusy || !secretValue.trim()} onclick={saveSecret}>
      {secretBusy ? 'Salvando...' : 'Salvar chave'}
    </button>
  </div>

  <details class="nox-expander">
    <summary>Status das chaves no cofre local</summary>
    <div class="secret-status-grid">
      {#each allSecretEntries as sk}
        {@const configured = Boolean(secretStatus[sk.id])}
        <button
          type="button"
          class="secret-status-item"
          class:selected={activeSecretProvider === sk.id}
          onclick={() => (activeSecretProvider = sk.id)}
        >
          <span class="secret-status-name">{sk.label}</span>
          <span class="secret-badge" class:configured>
            {configured ? 'Configurada' : 'Não configurada'}
          </span>
        </button>
      {/each}
    </div>
  </details>

  <!-- Modelos e endpoints avançados -->
  <details class="nox-expander">
    <summary>Modelos, visão computacional e endpoints personalizados</summary>
    <div class="expander-body">
      <div class="expander-grid">
        <label class="setting-sub">Modelo geral do motor<input class="nox-input" style="width:100%" value={prefs['tr.translationEngineModel']} onchange={(e) => save('tr.translationEngineModel', (e.currentTarget as HTMLInputElement).value)} /></label>
        <label class="setting-sub">Modelo específico do provedor de mangá<input class="nox-input" style="width:100%" value={prefs['tr.translationProviderModel']} onchange={(e) => save('tr.translationProviderModel', (e.currentTarget as HTMLInputElement).value)} /></label>
        <label class="setting-sub">Modelo específico de Light Novel<input class="nox-input" style="width:100%" value={prefs['tr.novelTranslationEngineModel']} onchange={(e) => save('tr.novelTranslationEngineModel', (e.currentTarget as HTMLInputElement).value)} /></label>
        <label class="setting-sub">Modelo OpenAI<input class="nox-input" style="width:100%" value={prefs['tr.openAiModel']} onchange={(e) => save('tr.openAiModel', (e.currentTarget as HTMLInputElement).value)} /></label>
        <label class="setting-sub">Modelo OpenAI Vision<input class="nox-input" style="width:100%" value={prefs['tr.openAiVisionModel']} onchange={(e) => save('tr.openAiVisionModel', (e.currentTarget as HTMLInputElement).value)} /></label>
        <label class="setting-sub">Modelo OpenRouter<input class="nox-input" style="width:100%" value={prefs['tr.openRouterModel']} onchange={(e) => save('tr.openRouterModel', (e.currentTarget as HTMLInputElement).value)} /></label>
        <label class="setting-sub">Modelo OpenRouter Vision<input class="nox-input" style="width:100%" value={prefs['tr.openRouterVisionModel']} onchange={(e) => save('tr.openRouterVisionModel', (e.currentTarget as HTMLInputElement).value)} /></label>
        <div class="setting-sub" style="display:flex;flex-direction:column;gap:4px">
          <span>Autenticação OpenRouter</span>
          <NoxSelect
            minWidth="100%"
            value={String(prefs['tr.openRouterAuthMethod'] || 'api_key')}
            options={[
              { value: 'api_key', label: 'Chave de API' },
              { value: 'oauth_pkce', label: 'OAuth (PKCE)' },
            ]}
            onchange={(v) => save('tr.openRouterAuthMethod', String(v))}
          />
        </div>
        <label class="setting-sub">Rótulo da conta OpenRouter<input class="nox-input" style="width:100%" value={prefs['tr.openRouterAccountLabel']} placeholder="Conta principal (opcional)" onchange={(e) => save('tr.openRouterAccountLabel', (e.currentTarget as HTMLInputElement).value)} /></label>
        <label class="setting-sub">Modelo Anthropic<input class="nox-input" style="width:100%" value={prefs['tr.anthropicModel']} onchange={(e) => save('tr.anthropicModel', (e.currentTarget as HTMLInputElement).value)} /></label>
        <label class="setting-sub">Modelo DeepSeek<input class="nox-input" style="width:100%" value={prefs['tr.deepSeekModel']} onchange={(e) => save('tr.deepSeekModel', (e.currentTarget as HTMLInputElement).value)} /></label>
        <label class="setting-sub">Modelo Gemini OCR<input class="nox-input" style="width:100%" value={prefs['tr.ocrGeminiModel']} onchange={(e) => save('tr.ocrGeminiModel', (e.currentTarget as HTMLInputElement).value)} /></label>
        <label class="setting-sub">Endpoint Custom OpenAI<input class="nox-input" style="width:100%" value={prefs['tr.customOpenAiEndpoint']} onchange={(e) => save('tr.customOpenAiEndpoint', (e.currentTarget as HTMLInputElement).value)} /></label>
        <label class="setting-sub">Modelo Custom OpenAI<input class="nox-input" style="width:100%" value={prefs['tr.customOpenAiModel']} onchange={(e) => save('tr.customOpenAiModel', (e.currentTarget as HTMLInputElement).value)} /></label>
        <label class="setting-sub">Endpoint OCR Custom<input class="nox-input" style="width:100%" value={prefs['tr.ocrCustomEndpoint']} onchange={(e) => save('tr.ocrCustomEndpoint', (e.currentTarget as HTMLInputElement).value)} /></label>
        <label class="setting-sub">Modelo OCR Custom<input class="nox-input" style="width:100%" value={prefs['tr.ocrCustomModel']} onchange={(e) => save('tr.ocrCustomModel', (e.currentTarget as HTMLInputElement).value)} /></label>
        <label class="setting-sub">Endpoint Azure AI Vision<input class="nox-input" style="width:100%" value={prefs['tr.ocrAzureVisionEndpoint']} placeholder="https://seu-recurso.cognitiveservices.azure.com" onchange={(e) => save('tr.ocrAzureVisionEndpoint', (e.currentTarget as HTMLInputElement).value)} /></label>
        <div class="setting-sub" style="display:flex;flex-direction:column;gap:4px">
          <span>Versão do OCR.space</span>
          <NoxSelect
            minWidth="100%"
            value={String(prefs['tr.ocrSpaceEngine'])}
            options={OCR_SPACE_ENGINE_OPTIONS}
            onchange={(v) => save('tr.ocrSpaceEngine', String(v))}
          />
        </div>
        <label class="setting-sub">Região Azure Translator<input class="nox-input" style="width:100%" value={prefs['tr.azureTranslatorRegion']} onchange={(e) => save('tr.azureTranslatorRegion', (e.currentTarget as HTMLInputElement).value)} /></label>
        <label class="setting-sub">URL LibreTranslate<input class="nox-input" style="width:100%" value={prefs['tr.libreTranslateUrl']} onchange={(e) => save('tr.libreTranslateUrl', (e.currentTarget as HTMLInputElement).value)} /></label>
        <label class="setting-sub">URL Servidor OCR PC<input class="nox-input" style="width:100%" value={prefs['tr.ocrPcServerUrl']} onchange={(e) => save('tr.ocrPcServerUrl', (e.currentTarget as HTMLInputElement).value)} /></label>
        <label class="setting-sub">E-mail MyMemory<input class="nox-input" style="width:100%" value={prefs['tr.myMemoryEmail']} onchange={(e) => save('tr.myMemoryEmail', (e.currentTarget as HTMLInputElement).value)} /></label>
        <label class="setting-sub">Temperatura IA<input class="nox-input" style="width:100%" value={prefs['tr.translationEngineTemperature']} onchange={(e) => save('tr.translationEngineTemperature', (e.currentTarget as HTMLInputElement).value)} /></label>
        <label class="setting-sub">Máx. tokens de saída<input class="nox-input" style="width:100%" value={prefs['tr.translationEngineMaxOutputTokens']} onchange={(e) => save('tr.translationEngineMaxOutputTokens', (e.currentTarget as HTMLInputElement).value)} /></label>
      </div>
      <div class="field-block">
        <div class="setting-sub">Perfis de credenciais de API (JSON)</div>
        <textarea
          class="nox-textarea"
          rows="3"
          value={prefs['tr.apiCredentialProfilesJson']}
          onblur={(e) => saveJsonPref('tr.apiCredentialProfilesJson', (e.currentTarget as HTMLTextAreaElement).value)}
        ></textarea>
        {#if profilesError}
          <div class="json-warn">{profilesError}</div>
        {/if}
      </div>
    </div>
  </details>

  <div class="pref-divider"></div>
  <div>
    <div class="setting-sub" style="margin-bottom:4px">Glossário de termos (JSON)</div>
    <textarea
      class="nox-textarea"
      rows="2"
      value={prefs['tr.glossaryJson']}
      onblur={(e) => saveJsonPref('tr.glossaryJson', (e.currentTarget as HTMLTextAreaElement).value)}
    ></textarea>
    {#if glossaryError}
      <div class="json-warn">{glossaryError}</div>
    {/if}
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

<style>
  .nox-expander {
    border: 1px solid rgba(var(--primary-rgb, 147, 51, 234), 0.24);
    border-radius: 12px;
    background: rgba(255, 255, 255, 0.02);
    overflow: hidden;
  }
  .nox-expander > summary {
    cursor: pointer;
    padding: 10px 14px;
    font-weight: 650;
    font-size: 0.9rem;
    color: var(--text);
    list-style: none;
    display: flex;
    align-items: center;
    justify-content: space-between;
    user-select: none;
  }
  .nox-expander > summary::-webkit-details-marker {
    display: none;
  }
  .nox-expander > summary::after {
    content: '▾';
    font-size: 0.85rem;
    color: var(--text-dim);
    transition: transform 160ms ease;
  }
  .nox-expander[open] > summary::after {
    transform: rotate(180deg);
  }
  .nox-expander[open] > summary {
    border-bottom: 1px solid rgba(var(--primary-rgb, 147, 51, 234), 0.18);
  }
  .expander-body {
    padding: 12px 14px;
    display: flex;
    flex-direction: column;
    gap: 10px;
  }
  .expander-grid {
    display: grid;
    grid-template-columns: repeat(auto-fit, minmax(230px, 1fr));
    gap: 10px;
  }
  .field-block {
    display: flex;
    flex-direction: column;
    gap: 6px;
  }
  .lang-chips {
    display: flex;
    flex-wrap: wrap;
    gap: 6px;
    margin-top: 2px;
  }
  .lang-chip {
    border: 1px solid rgba(var(--primary-rgb, 147, 51, 234), 0.3);
    background: rgba(255, 255, 255, 0.04);
    color: var(--text-dim);
    border-radius: 999px;
    padding: 4px 10px;
    font-size: 0.75rem;
    font-weight: 700;
    cursor: pointer;
  }
  .lang-chip.active {
    background: rgba(var(--primary-rgb, 147, 51, 234), 0.28);
    border-color: rgba(192, 132, 252, 0.7);
    color: var(--text);
  }
  .secret-badge {
    display: inline-flex;
    align-items: center;
    padding: 3px 9px;
    border-radius: 999px;
    font-size: 0.74rem;
    font-weight: 700;
    background: rgba(255, 255, 255, 0.08);
    color: var(--text-dim);
    white-space: nowrap;
  }
  .secret-badge.configured {
    background: rgba(74, 222, 128, 0.16);
    color: #4ade80;
  }
  .secret-status-grid {
    padding: 10px 14px;
    display: grid;
    grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
    gap: 8px;
  }
  .secret-status-item {
    all: unset;
    cursor: pointer;
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 8px;
    padding: 7px 10px;
    border-radius: 8px;
    background: rgba(255, 255, 255, 0.03);
    border: 1px solid rgba(255, 255, 255, 0.08);
    font-size: 0.8rem;
  }
  .secret-status-item.selected {
    border-color: rgba(192, 132, 252, 0.65);
    background: rgba(var(--primary-rgb, 147, 51, 234), 0.14);
  }
  .secret-status-name {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
    color: var(--text);
  }
  .json-warn {
    font-size: 0.76rem;
    color: var(--accent);
    margin-top: 4px;
  }
</style>
