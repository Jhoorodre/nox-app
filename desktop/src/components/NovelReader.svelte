<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import Icon from './Icon.svelte';
  import NoxSelect from './ui/NoxSelect.svelte';

  interface Props {
    workTitle: string;
    chapterTitle: string;
    text: string;
    initialScrollRatio?: number;
    hasPrev?: boolean;
    hasNext?: boolean;
    loading?: boolean;
    runtimeLabel?: string;
    onBack: () => void;
    onPrev?: () => void;
    onNext?: () => void;
    onProgress?: (scrollRatio: number) => void;
  }

  let {
    workTitle,
    chapterTitle,
    text,
    initialScrollRatio = 0,
    hasPrev = false,
    hasNext = false,
    loading = false,
    runtimeLabel = '',
    onBack,
    onPrev,
    onNext,
    onProgress,
  }: Props = $props();

  let fontFamily = $state<'serif' | 'sans' | 'mono'>('serif');
  let fontSize = $state(19);
  let lineHeight = $state(1.75);
  let maxWidth = $state(740);
  let readerTheme = $state<'amoled' | 'obsidian' | 'sepia' | 'light'>('amoled');
  let controlsOpen = $state(false);
  let hudVisible = $state(true);
  let hideThreshold = $state<'HIGHEST' | 'HIGH' | 'LOW' | 'LOWEST'>('LOW');
  let scrollEl: HTMLElement | undefined = $state();
  let progressPct = $state(0);
  let lastSaved = 0;
  let lastScrollTop = 0;
  let scrollDeltaAcc = 0;
  let clickStartX = 0;
  let clickStartY = 0;
  let clickStartTime = 0;
  const HIDE_THRESHOLD_PX: Record<string, number> = { HIGHEST: 5, HIGH: 13, LOW: 31, LOWEST: 47 };

  let trAutoTranslateNovels = $state(false);
  let trNovelToLang = $state('pt-BR');
  let trNovelFromLang = $state('auto');
  let trNovelEngine = $state(10);
  let trNovelPreserveHtml = $state(true);
  let trNovelAutoGlossary = $state(true);
  let trNovelStrictOffline = $state(false);
  let trForceTranslate = $state(false);
  let trNovelTranslationFont = $state(3);
  let trGlossaryJson = $state('{}');

  // Chapters kept on each side of the current chapter in memory.
  const KEEP_AROUND = 2;

  let translating = $state(false);
  let translatedParagraphs = $state<string[] | null>(null);
  let showTranslated = $state(false);
  let trBanner = $state<{ msg: string; kind: 'ok' | 'info' | 'err'; allowForce?: boolean } | null>(null);
  let lastChapterKey = '';
  let translateGen = 0;
  let chapterOrder: string[] = [];
  let chapterCache = new Map<string, { translatedParagraphs: string[] | null; showTranslated: boolean }>();

  function trimChapterCache(currentKey: string) {
    let at = chapterOrder.indexOf(currentKey);
    if (at < 0) {
      chapterOrder.push(currentKey);
      at = chapterOrder.length - 1;
    }
    const from = Math.max(0, at - KEEP_AROUND);
    const to = Math.min(chapterOrder.length, at + KEEP_AROUND + 1);
    if (from === 0 && to === chapterOrder.length) return;
    const kept = chapterOrder.slice(from, to);
    const keptSet = new Set(kept);
    for (const k of Array.from(chapterCache.keys())) {
      if (!keptSet.has(k)) chapterCache.delete(k);
    }
    chapterOrder = kept;
  }

  const sourceParagraphs = $derived(
    text
      .split(/\n{2,}|\r\n\r\n/)
      .map((p) => p.trim())
      .filter(Boolean)
  );
  const paragraphs = $derived(
    showTranslated && translatedParagraphs && translatedParagraphs.length > 0
      ? translatedParagraphs
      : sourceParagraphs
  );
  const estMinutes = $derived(Math.max(1, Math.round(text.split(/\s+/).filter(Boolean).length / 220)));

  function mapEngineOrdinalToProvider(engine: number): string {
    switch (engine) {
      case 0: return 'offline';
      case 3: return 'groq';
      case 6: return 'deepseek';
      case 8: return 'custom';
      case 9: return 'mymemory';
      case 11: return 'grok';
      case 12: return 'openrouter';
      case 13: return 'openai';
      default: return 'google_free';
    }
  }

  function formatProviderLabel(id: string): string {
    switch (id) {
      case 'google_free': return 'Google Free (Ultra)';
      case 'mymemory': return 'MyMemory';
      case 'mymemory_rescue':
      case 'ultra_mymemory_rescue': return 'MyMemory (fallback gratuito)';
      case 'offline': return 'Offline';
      default: return id;
    }
  }

  const SAFE_NOVEL_TAGS = new Set([
    'b', 'i', 'em', 'strong', 'u', 's', 'br', 'span', 'small', 'sup', 'sub', 'blockquote',
    'h1', 'h2', 'h3', 'h4', 'h5', 'h6', 'p',
  ]);

  function escapeHtmlText(str: string): string {
    return str.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
  }

  function hasInlineNovelHtml(raw: string): boolean {
    return /<\/?(p|b|i|em|strong|u|s|br|span|blockquote|h[1-6])\b/i.test(raw);
  }

  function sanitizeNovelParagraphHtml(raw: string): string {
    const trimmed = raw.trim();
    const unwrapped = trimmed.replace(/^<p\b[^>]*>([\s\S]*)<\/p>$/i, '$1');
    if (typeof DOMParser === 'undefined') {
      return escapeHtmlText(unwrapped.replace(/<[^>]+>/g, ''));
    }
    const doc = new DOMParser().parseFromString(`<div>${unwrapped}</div>`, 'text/html');
    const container = doc.body.firstElementChild;
    if (!container) return escapeHtmlText(unwrapped);
    const serialize = (node: Node): string => {
      if (node.nodeType === Node.TEXT_NODE) return escapeHtmlText(node.textContent || '');
      if (node.nodeType !== Node.ELEMENT_NODE) return '';
      const el = node as Element;
      const tag = el.tagName.toLowerCase();
      if (tag === 'script' || tag === 'style' || tag === 'iframe' || tag === 'object') return '';
      const inner = Array.from(el.childNodes).map(serialize).join('');
      if (tag === 'br') return '<br>';
      if (!SAFE_NOVEL_TAGS.has(tag)) return inner;
      return `<${tag}>${inner}</${tag}>`;
    };
    return Array.from(container.childNodes).map(serialize).join('');
  }

  function parseGlossaryJson(raw: string): Record<string, string> {
    if (!raw || !raw.trim()) return {};
    try {
      const parsed = JSON.parse(raw);
      if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return {};
      const out: Record<string, string> = {};
      for (const [k, v] of Object.entries(parsed)) {
        if (k.trim() && v !== undefined && v !== null) out[k] = String(v);
      }
      return out;
    } catch {
      return {};
    }
  }

  function maskHtmlTags(raw: string): { masked: string; tags: Array<[string, string]> } {
    const tags: Array<[string, string]> = [];
    const masked = raw.replace(/<[^>]+>/g, (tag) => {
      const token = `NOXHTML${String(tags.length).padStart(4, '0')}ZXQ`;
      tags.push([token, tag]);
      return token;
    });
    return { masked, tags };
  }

  function restoreHtmlTags(translated: string, tags: Array<[string, string]>): string {
    let out = translated;
    for (const [token, tag] of tags) {
      out = out.replace(token, tag);
    }
    return out;
  }

  function applyTranslationPref(key: string, value: any) {
    if (key === 'tr.autoTranslateNovels') trAutoTranslateNovels = Boolean(value);
    else if (key === 'tr.novelTranslateToLanguage') trNovelToLang = String(value);
    else if (key === 'tr.novelTranslateFromLanguage') trNovelFromLang = String(value);
    else if (key === 'tr.novelTranslationEngine') trNovelEngine = Number(value);
    else if (key === 'tr.novelTranslationPreserveHtml') trNovelPreserveHtml = Boolean(value);
    else if (key === 'tr.novelTranslationAutoGlossary') trNovelAutoGlossary = Boolean(value);
    else if (key === 'tr.novelTranslationStrictOfflineMode') trNovelStrictOffline = Boolean(value);
    else if (key === 'tr.forceTranslate') trForceTranslate = Boolean(value);
    else if (key === 'tr.novelTranslationFont') trNovelTranslationFont = Math.max(0, Math.min(4, Number(value) || 0));
    else if (key === 'tr.glossaryJson') trGlossaryJson = String(value ?? '{}');
  }

  $effect(() => {
    invoke<Record<string, string>>('get_all_app_settings')
      .then((m) => {
        if (m['novel.fontFamily']) fontFamily = JSON.parse(m['novel.fontFamily']);
        if (m['novel.fontSize']) fontSize = Number(JSON.parse(m['novel.fontSize']));
        if (m['novel.lineHeight']) lineHeight = Number(JSON.parse(m['novel.lineHeight']));
        if (m['novel.maxWidth']) maxWidth = Number(JSON.parse(m['novel.maxWidth']));
        if (m['novel.theme']) readerTheme = JSON.parse(m['novel.theme']);
        if (m['reader.hideThreshold']) {
          const ht = String(JSON.parse(m['reader.hideThreshold']) || 'LOW').toUpperCase();
          if (ht === 'HIGHEST' || ht === 'HIGH' || ht === 'LOW' || ht === 'LOWEST') hideThreshold = ht;
        }
        const trKeys = [
          'tr.autoTranslateNovels',
          'tr.novelTranslateToLanguage',
          'tr.novelTranslateFromLanguage',
          'tr.novelTranslationEngine',
          'tr.novelTranslationPreserveHtml',
          'tr.novelTranslationAutoGlossary',
          'tr.novelTranslationStrictOfflineMode',
          'tr.forceTranslate',
          'tr.novelTranslationFont',
          'tr.glossaryJson',
        ];
        for (const k of trKeys) {
          if (m[k] !== undefined) {
            try { applyTranslationPref(k, JSON.parse(m[k])); } catch {}
          }
        }
      })
      .catch(() => {});
    const onReaderPref = (e: Event) => {
      const { key, value } = (e as CustomEvent).detail || {};
      if (key === 'reader.hideThreshold') {
        const ht = String(value || 'LOW').toUpperCase();
        if (ht === 'HIGHEST' || ht === 'HIGH' || ht === 'LOW' || ht === 'LOWEST') hideThreshold = ht;
      }
    };
    const onTrPref = (e: Event) => {
      const { key, value } = (e as CustomEvent).detail || {};
      if (typeof key === 'string') applyTranslationPref(key, value);
    };
    window.addEventListener('nox-reader-pref-changed', onReaderPref);
    window.addEventListener('nox-translation-pref-changed', onTrPref);
    return () => {
      window.removeEventListener('nox-reader-pref-changed', onReaderPref);
      window.removeEventListener('nox-translation-pref-changed', onTrPref);
      chapterCache.clear();
      chapterOrder = [];
    };
  });

  $effect(() => {
    if (loading || !text) return;
    const key = `${chapterTitle}\u0000${text.length}\u0000${text.slice(0, 64)}`;
    if (key !== lastChapterKey) {
      if (lastChapterKey && chapterOrder.includes(lastChapterKey)) {
        chapterCache.set(lastChapterKey, { translatedParagraphs, showTranslated });
      }
      lastChapterKey = key;
      trimChapterCache(key);
      const cached = chapterCache.get(key);
      translatedParagraphs = cached?.translatedParagraphs ?? null;
      showTranslated = cached?.showTranslated ?? false;
      trBanner = null;
    }
  });

  async function translateChapter(forceOverride = false) {
    if (translating || loading || sourceParagraphs.length === 0) return;
    if (trNovelStrictOffline) {
      trBanner = {
        kind: 'err',
        msg: 'Modo estritamente offline ativo para Light Novels: tradução externa desabilitada nas configurações.',
      };
      return;
    }
    const providerId = mapEngineOrdinalToProvider(trNovelEngine);
    if (providerId === 'offline') {
      trBanner = {
        kind: 'err',
        msg: 'O motor ML Kit offline não está disponível para Light Novels no desktop. Escolha Ultra Tradução ou outro provedor nas configurações.',
      };
      return;
    }

    const targetKey = lastChapterKey;
    const myGen = ++translateGen;
    translating = true;
    trBanner = { kind: 'info', msg: `Preparando tradução para ${trNovelToLang}...` };
    try {
      const useForce = forceOverride || trForceTranslate;
      const sample = sourceParagraphs.slice(0, 6).join(' ').slice(0, 1200);
      const verdict = await invoke<{ decision: string; detectedLang: string }>('ocr_detect_language', {
        sampleText: sample,
        targetLang: trNovelToLang,
        hintLang: trNovelFromLang !== 'auto' ? trNovelFromLang : null,
        forceTranslate: useForce,
      });
      if (verdict.decision === 'SKIPPED_SAME_LANGUAGE' && !useForce) {
        if (lastChapterKey === targetKey) {
          trBanner = {
            kind: 'info',
            msg: `Capítulo já parece estar em ${verdict.detectedLang}. Tradução dispensada.`,
            allowForce: true,
          };
        }
        return;
      }

      const glossary = trNovelAutoGlossary ? parseGlossaryJson(trGlossaryJson) : {};
      const prepared = sourceParagraphs.map((p) => {
        if (trNovelPreserveHtml) return maskHtmlTags(p);
        const stripped = p.replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim();
        return { masked: stripped, tags: [] as Array<[string, string]> };
      });

      const BATCH_SIZE = 20;
      const out: string[] = [];
      let usedProvider = providerId;
      let usedFallback = false;

      for (let i = 0; i < prepared.length; i += BATCH_SIZE) {
        const slice = prepared.slice(i, i + BATCH_SIZE);
        if (lastChapterKey === targetKey) {
          trBanner = {
            kind: 'info',
            msg: `Traduzindo parágrafos ${i + 1}–${Math.min(i + BATCH_SIZE, prepared.length)} de ${prepared.length}...`,
          };
        }
        const res = await invoke<{ providerUsed: string; translations: string[]; fallbackUsed?: boolean }>('ocr_translate_batch', {
          request: {
            texts: slice.map((item) => item.masked),
            sourceLang: trNovelFromLang !== 'auto' ? trNovelFromLang : (verdict.detectedLang || 'auto'),
            targetLang: trNovelToLang,
            providerId,
            glossary,
          },
          prefs: {
            strictOfflineMode: trNovelStrictOffline,
            preserveHtml: trNovelPreserveHtml,
            glossary,
          },
        });
        usedProvider = res.providerUsed || usedProvider;
        if (res.fallbackUsed) usedFallback = true;
        slice.forEach((item, idx) => {
          const translated = res.translations[idx] ?? item.masked;
          out.push(trNovelPreserveHtml ? restoreHtmlTags(translated, item.tags) : translated);
        });
      }

      if (targetKey && chapterOrder.includes(targetKey)) {
        chapterCache.set(targetKey, { translatedParagraphs: out, showTranslated: true });
      }
      if (lastChapterKey !== targetKey) return;
      translatedParagraphs = out;
      showTranslated = true;
      const provLabel = formatProviderLabel(usedProvider);
      const unitLabel = out.length === 1 ? 'parágrafo' : 'parágrafos';
      trBanner = {
        kind: 'ok',
        msg: usedFallback
          ? `Tradução concluída via ${provLabel} · ${out.length} ${unitLabel}.`
          : `Tradução concluída (${provLabel}) · ${out.length} ${unitLabel}.`,
      };
    } catch (e) {
      if (lastChapterKey !== targetKey) return;
      const raw = typeof e === 'string' ? e : 'Falha ao traduzir capítulo.';
      const isAuth = /401|403|api[_ ]?key|auth|unauthoriz/i.test(raw);
      const isOffline = /erro de rede|dns|connect|timed out|offline|network/i.test(raw);
      const msg = isAuth
        ? `Autenticação necessária ou chave inválida para o provedor selecionado (${raw}).`
        : isOffline
          ? `Sem conexão ou provedor indisponível no momento (${raw}).`
          : raw;
      trBanner = { kind: 'err', msg };
    } finally {
      if (myGen === translateGen) translating = false;
    }
  }

  function savePref(key: string, val: any) {
    invoke('set_app_setting', { key, valueJson: JSON.stringify(val) }).catch(() => {});
  }

  $effect(() => {
    if (!scrollEl || loading || !text) return;
    if (initialScrollRatio > 0.01 && initialScrollRatio < 0.99) {
      requestAnimationFrame(() => {
        if (!scrollEl) return;
        const maxS = scrollEl.scrollHeight - scrollEl.clientHeight;
        if (maxS > 0) scrollEl.scrollTop = maxS * initialScrollRatio;
      });
    } else {
      scrollEl.scrollTop = 0;
    }
  });

  function onScroll() {
    if (!scrollEl) return;
    const curTop = scrollEl.scrollTop;
    const dy = curTop - lastScrollTop;
    lastScrollTop = curTop;
    if (!controlsOpen && dy !== 0) {
      const thresh = HIDE_THRESHOLD_PX[hideThreshold] ?? 31;
      if ((dy > 0 && scrollDeltaAcc < 0) || (dy < 0 && scrollDeltaAcc > 0)) scrollDeltaAcc = 0;
      scrollDeltaAcc += dy;
      if (scrollDeltaAcc >= thresh && hudVisible && curTop > thresh) {
        hudVisible = false;
        scrollDeltaAcc = 0;
      } else if (scrollDeltaAcc <= -thresh * 2 && !hudVisible) {
        hudVisible = true;
        scrollDeltaAcc = 0;
      }
    }
    const maxS = Math.max(1, scrollEl.scrollHeight - scrollEl.clientHeight);
    const ratio = Math.max(0, Math.min(1, curTop / maxS));
    progressPct = Math.round(ratio * 100);
    const now = Date.now();
    if (now - lastSaved > 2000) {
      lastSaved = now;
      onProgress?.(ratio);
    }
  }

  function onStagePointerDown(e: PointerEvent) {
    clickStartX = e.clientX;
    clickStartY = e.clientY;
    clickStartTime = Date.now();
  }

  function onStageClick(e: MouseEvent) {
    if (e.button !== 0) return;
    const target = e.target as HTMLElement | null;
    if (target?.closest('button, input, select, textarea, a, .nr-top, .nr-foot, .nr-settings, .nr-tr-banner, .nr-end-nav')) {
      return;
    }
    const sel = window.getSelection?.()?.toString().trim();
    if (sel) return;
    const dx = Math.abs(e.clientX - clickStartX);
    const dy = Math.abs(e.clientY - clickStartY);
    const dt = Date.now() - clickStartTime;
    if (dx > 8 || dy > 8 || dt > 450) return;
    if (controlsOpen) {
      controlsOpen = false;
      hudVisible = true;
    } else {
      hudVisible = !hudVisible;
    }
  }

  function onKey(e: KeyboardEvent) {
    const tag = (e.target as HTMLElement | null)?.tagName;
    if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return;
    if (e.key === 'Escape') {
      if (controlsOpen) controlsOpen = false;
      else onBack();
    } else if (e.key === ' ') {
      if (tag === 'BUTTON' || tag === 'A') return;
      e.preventDefault();
      if (controlsOpen) {
        controlsOpen = false;
        hudVisible = true;
      } else {
        hudVisible = !hudVisible;
      }
    } else if (e.key === 'ArrowLeft' && hasPrev) {
      onPrev?.();
    } else if (e.key === 'ArrowRight' && hasNext) {
      onNext?.();
    }
  }
</script>

<svelte:window onkeydown={onKey} />

<div class="nr-root nr-{readerTheme}" class:hud-hidden={!hudVisible && !controlsOpen} role="region" aria-label="Leitor de Light Novel">
  <header class="nr-top">
    <button type="button" class="icon-btn" onclick={onBack} title="Voltar (Esc)">
      <Icon name="back" size={20} />
    </button>
    <div class="nr-titles">
      <div class="nr-work">{workTitle}</div>
      <div class="nr-ch">
        {chapterTitle} · ~{estMinutes} min{runtimeLabel ? ` · ${runtimeLabel}` : ''}{showTranslated ? ` · ${trNovelToLang}` : ''}{trAutoTranslateNovels && !showTranslated ? ' · Auto' : ''}
      </div>
    </div>
    {#if translatedParagraphs && translatedParagraphs.length > 0}
      <button
        type="button"
        class="btn btn-tonal btn-sm"
        onclick={() => {
          showTranslated = !showTranslated;
          if (lastChapterKey && chapterOrder.includes(lastChapterKey)) {
            chapterCache.set(lastChapterKey, { translatedParagraphs, showTranslated });
          }
        }}
        title={showTranslated ? 'Exibir texto original' : 'Exibir tradução'}
      >
        {showTranslated ? 'Original' : 'Traduzido'}
      </button>
    {/if}
    <button
      type="button"
      class="btn btn-tonal btn-sm"
      disabled={translating || loading || sourceParagraphs.length === 0}
      onclick={() => translateChapter(false)}
      title={`Traduzir capítulo para ${trNovelToLang}`}
    >
      <Icon name="translate" size={16} />
      <span>{translating ? 'Traduzindo...' : 'Traduzir'}</span>
    </button>
    <button type="button" class="icon-btn" onclick={() => (controlsOpen = !controlsOpen)} title="Configurações de leitura">
      <Icon name="palette" size={20} />
    </button>
  </header>

  {#if trBanner}
    <div class="nr-tr-banner nr-tr-{trBanner.kind}" role="status">
      <span class="nr-tr-msg">{trBanner.msg}</span>
      <div class="nr-tr-actions">
        {#if trBanner.allowForce}
          <button type="button" class="btn btn-accent btn-sm" disabled={translating} onclick={() => translateChapter(true)}>
            Forçar tradução
          </button>
        {/if}
        <button type="button" class="icon-btn" onclick={() => (trBanner = null)} aria-label="Fechar aviso">×</button>
      </div>
    </div>
  {/if}

  {#if controlsOpen}
    <div class="nr-settings">
      <label class="nr-ctl">
        <span>Fonte</span>
        <NoxSelect
          value={fontFamily}
          options={[
            { value: 'serif', label: 'Serifa (Livro)' },
            { value: 'sans', label: 'Sans-serif' },
            { value: 'mono', label: 'Monoespaçada' },
          ]}
          onchange={(v) => { fontFamily = v; savePref('novel.fontFamily', v); }}
        />
      </label>
      <label class="nr-ctl">
        <span>Tema</span>
        <NoxSelect
          value={readerTheme}
          options={[
            { value: 'amoled', label: 'Preto AMOLED' },
            { value: 'obsidian', label: 'Roxo Obsidiana' },
            { value: 'sepia', label: 'Sépia' },
            { value: 'light', label: 'Claro' },
          ]}
          onchange={(v) => { readerTheme = v; savePref('novel.theme', v); }}
        />
      </label>
      <label class="nr-ctl">
        <span>Tamanho ({fontSize}px)</span>
        <input type="range" min="14" max="30" step="1" bind:value={fontSize} oninput={() => savePref('novel.fontSize', fontSize)} />
      </label>
      <label class="nr-ctl">
        <span>Entrelinha ({lineHeight.toFixed(2)})</span>
        <input type="range" min="1.3" max="2.3" step="0.05" bind:value={lineHeight} oninput={() => savePref('novel.lineHeight', lineHeight)} />
      </label>
      <label class="nr-ctl">
        <span>Largura ({maxWidth}px)</span>
        <input type="range" min="520" max="1100" step="20" bind:value={maxWidth} oninput={() => savePref('novel.maxWidth', maxWidth)} />
      </label>
    </div>
  {/if}

  <main
    class="nr-scroll"
    bind:this={scrollEl}
    onscroll={onScroll}
    onpointerdown={onStagePointerDown}
    onclick={onStageClick}
    role="presentation"
  >
    <article
      class="nr-article font-{showTranslated ? (trNovelTranslationFont === 1 ? 'sans' : trNovelTranslationFont === 2 ? 'mono' : 'serif') : fontFamily}"
      style={`max-width:${maxWidth}px;font-size:${fontSize}px;line-height:${lineHeight}`}
    >
      {#if loading}
        <p class="nr-loading">Carregando capítulo...</p>
      {:else if paragraphs.length === 0}
        <p class="nr-loading">Nenhum texto encontrado para este capítulo.</p>
      {:else}
        <h1 class="nr-h1">{chapterTitle}</h1>
        {#each paragraphs as p, i (i)}
          {#if hasInlineNovelHtml(p)}
            <p class="nr-p">{@html sanitizeNovelParagraphHtml(p)}</p>
          {:else}
            <p class="nr-p">{p}</p>
          {/if}
        {/each}
        <div class="nr-end-nav">
          <button type="button" class="btn btn-tonal" disabled={!hasPrev} onclick={onPrev}>
            <Icon name="back" size={16} /> Anterior
          </button>
          <button type="button" class="btn btn-primary" disabled={!hasNext} onclick={onNext}>
            Próximo <Icon name="forward" size={16} />
          </button>
        </div>
      {/if}
    </article>
  </main>

  <footer class="nr-foot">
    <div class="nr-bar"><div class="nr-bar-fill" style={`width:${progressPct}%`}></div></div>
    <span>{progressPct}%</span>
  </footer>
</div>

<style>
  .nr-root {
    position: fixed;
    inset: 0;
    z-index: 1950;
    display: flex;
    flex-direction: column;
  }
  .nr-amoled { background: #000000; color: #eceaf5; }
  .nr-obsidian { background: #0c0716; color: #f1ecff; }
  .nr-sepia { background: #f4ecd8; color: #3a2d1d; }
  .nr-light { background: #ffffff; color: #1b1625; }

  .nr-top {
    position: relative;
    z-index: 20;
    display: flex;
    align-items: center;
    gap: 12px;
    padding: 10px 18px;
    border-bottom: 1px solid rgba(147, 51, 234, 0.25);
    background: inherit;
    flex-shrink: 0;
    transition: transform 200ms ease, opacity 200ms ease;
  }
  .nr-titles { flex: 1; min-width: 0; }
  .nr-work { font-size: 0.85rem; opacity: 0.72; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .nr-ch { font-size: 0.98rem; font-weight: 700; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }

  .nr-settings {
    position: relative;
    z-index: 25;
    display: flex;
    flex-wrap: wrap;
    gap: 14px;
    padding: 12px 20px;
    border-bottom: 1px solid rgba(147, 51, 234, 0.25);
    background: rgba(18, 11, 32, 0.98);
    color: #fff;
    align-items: center;
    justify-content: center;
    flex-shrink: 0;
  }
  .nr-ctl {
    display: flex;
    flex-direction: column;
    gap: 4px;
    font-size: 0.78rem;
    color: #cfc4e8;
    min-width: 140px;
  }

  .nr-scroll {
    flex: 1;
    min-height: 0;
    overflow-y: auto;
    padding: 28px 28px 72px;
    -webkit-overflow-scrolling: touch;
  }
  .nr-article { margin: 0 auto; }
  .font-serif { font-family: "Georgia", "Liberation Serif", "Noto Serif", serif; }
  .font-sans { font-family: var(--font-sans); }
  .font-mono { font-family: var(--font-mono); }

  .nr-h1 { font-size: 1.5em; margin: 0 0 1.2em; line-height: 1.25; }
  .nr-p { margin: 0 0 1.05em; text-align: justify; hyphens: auto; }
  .nr-loading { opacity: 0.7; text-align: center; padding: 64px 0; }
  .nr-end-nav {
    display: flex;
    justify-content: space-between;
    gap: 12px;
    margin-top: 40px;
    padding-top: 20px;
    border-top: 1px solid rgba(147, 51, 234, 0.25);
  }
  .nr-foot {
    position: relative;
    z-index: 20;
    display: flex;
    align-items: center;
    gap: 12px;
    padding: 8px 18px;
    font-size: 0.76rem;
    opacity: 0.85;
    background: inherit;
    border-top: 1px solid rgba(147, 51, 234, 0.2);
    flex-shrink: 0;
    transition: transform 200ms ease, opacity 200ms ease;
  }
  .nr-root.hud-hidden .nr-top { position: absolute; left: 0; right: 0; top: 0; transform: translateY(-100%); opacity: 0; pointer-events: none; }
  .nr-root.hud-hidden .nr-foot { position: absolute; left: 0; right: 0; bottom: 0; transform: translateY(100%); opacity: 0; pointer-events: none; }
  .nr-bar { flex: 1; height: 4px; border-radius: 99px; background: rgba(147, 51, 234, 0.22); overflow: hidden; }
  .nr-bar-fill { height: 100%; background: var(--accent); }

  .nr-tr-banner {
    position: relative;
    z-index: 22;
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 10px;
    padding: 8px 18px;
    font-size: 0.82rem;
    border-bottom: 1px solid rgba(147, 51, 234, 0.28);
    flex-shrink: 0;
  }
  .nr-tr-info { background: #1e1333; color: #f1ecff; }
  .nr-tr-ok { background: #0f291c; color: #4ade80; }
  .nr-tr-err { background: #301219; color: #fca5a5; }
  .nr-sepia .nr-tr-info, .nr-light .nr-tr-info { background: #ede3ff; color: #2b1847; }
  .nr-sepia .nr-tr-ok, .nr-light .nr-tr-ok { background: #e3f7eb; color: #166534; }
  .nr-sepia .nr-tr-err, .nr-light .nr-tr-err { background: #fee2e2; color: #991b1b; }
  .nr-tr-msg { flex: 1; min-width: 0; }
  .nr-tr-actions { display: flex; align-items: center; gap: 6px; flex-shrink: 0; }
</style>
