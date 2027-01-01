<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import Icon from '../Icon.svelte';
  import TelegramCloudManagerModal from '../TelegramCloudManagerModal.svelte';
  import NoxSelect from '../ui/NoxSelect.svelte';

  interface Props {
    telegramInfo: any | null;
    initialPage?: 'hub' | 'cloud' | 'extension';
    onRefreshTelegram: () => void;
    onRegisterBackHandler?: (fn: (() => boolean) | null) => void;
    onNotify: (msg: string, kind?: 'ok' | 'err' | 'info') => void;
  }
  let { telegramInfo, initialPage, onRefreshTelegram, onRegisterBackHandler, onNotify }: Props = $props();

  type TgPage = 'hub' | 'cloud' | 'extension';
  let page = $state<TgPage>('hub');
  $effect(() => {
    if (initialPage) {
      page = initialPage;
    }
  });
  $effect(() => {
    const handler = () => {
      if (showCloudManager) { showCloudManager = false; return true; }
      if (showAuthModal) { showAuthModal = false; return true; }
      if (showHelp) { showHelp = null; return true; }
      if (page !== 'hub') { page = 'hub'; return true; }
      return false;
    };
    onRegisterBackHandler?.(handler);
    return () => onRegisterBackHandler?.(null);
  });
  let showAdvanced = $state(false);
  let showHelp = $state<'cloud' | 'extension' | null>(null);
  let showAuthModal = $state(false);
  let showCloudManager = $state(false);

  // Cloud preferences
  let cloudEnabled = $state(false);
  let enableManga = $state(true);
  let enableAnime = $state(true);
  let enableNovel = $state(true);
  let mangaChatId = $state('');
  let animeChatId = $state('');
  let novelChatId = $state('');
  let streamingChatId = $state('');
  let cloudStorageMode = $state('BOT');
  let cloudPersonalChatId = $state('');
  let cloudChatIsForum = $state(false);
  let cloudChatTitle = $state('');
  let cloudVerifiedBotUsername = $state('');
  let cloudSetupVerified = $state(false);
  let uploadMode = $state('ORIGINAL');
  let novelUploadMode = $state('ORIGINAL');
  let topicMode = $state('MANUAL');
  let deleteLocalSafe = $state(false);
  let autoSyncLocal = $state(false);
  let restoreToLocal = $state(true);
  let namingMode = $state('AUTO_ORGANIZED');
  let namingTemplate = $state('{title} - {chapter}.{ext}');
  let botToken = $state('');
  let chatId = $state('');

  // Extension preferences
  let extOrganizeMode = $state('AUTO');
  let extWifiOnly = $state(true);

  // Persisted cloud/extension state keys
  let lastIndexMessageId = $state(0);
  let extensionSchemaVersion = $state(1);
  let extensionChannelsJson = $state('[]');
  let extensionWorksJson = $state('[]');
  let cloudHistoryJson = $state('[]');
  let localCloudUploadQueueJson = $state('[]');
  let localCloudSyncedHashesJson = $state('[]');
  let cloudWorkDestinationsJson = $state('{}');
  let cloudKnownTopicsJson = $state('{}');
  let autoSyncMangaIds = $state<string[]>([]);

  function countJsonEntries(raw: string, expectArray: boolean): number {
    try {
      const p = JSON.parse(raw || (expectArray ? '[]' : '{}'));
      if (expectArray && Array.isArray(p)) return p.length;
      if (!expectArray && p && typeof p === 'object' && !Array.isArray(p)) return Object.keys(p).length;
    } catch {}
    return 0;
  }

  async function resetTelegramStateCaches() {
    lastIndexMessageId = 0;
    extensionSchemaVersion = 1;
    extensionChannelsJson = '[]';
    extensionWorksJson = '[]';
    cloudHistoryJson = '[]';
    localCloudUploadQueueJson = '[]';
    localCloudSyncedHashesJson = '[]';
    cloudWorkDestinationsJson = '{}';
    cloudKnownTopicsJson = '{}';
    autoSyncMangaIds = [];
    await Promise.all([
      save('tg.lastIndexMessageId', 0),
      save('tg.extensionSchemaVersion', 1),
      save('tg.extensionChannelsJson', '[]'),
      save('tg.extensionWorksJson', '[]'),
      save('tg.cloudHistoryJson', '[]'),
      save('tg.localCloudUploadQueueJson', '[]'),
      save('tg.localCloudSyncedHashesJson', '[]'),
      save('tg.cloudWorkDestinationsJson', '{}'),
      save('tg.cloudKnownTopicsJson', '{}'),
      save('tg.autoSyncMangaIds', []),
    ]);
    onNotify('Cache de estado e índices do Telegram redefinidos.', 'ok');
  }

  // Shared friendly auth modal (zero-config by default — phone -> code -> 2FA, matching Android)
  let authStep = $state<'start' | 'phone' | 'code' | '2fa'>('phone');
  let showCustomApiCreds = $state(false);
  let apiId = $state('');
  let apiHash = $state('');
  let phone = $state('');
  let code = $state('');
  let password2fa = $state('');
  let busy = $state(false);

  async function save(k: string, v: any) {
    try { await invoke('set_app_setting', { key: k, valueJson: JSON.stringify(v) }); } catch {}
  }

  $effect(() => {
    onRefreshTelegram();
    invoke<Record<string, string>>('get_all_app_settings')
      .then((all) => {
        const g = (k: string) => { try { return all[k] !== undefined ? JSON.parse(all[k]) : undefined; } catch { return undefined; } };
        if (g('tg.cloudEnabled') !== undefined) cloudEnabled = Boolean(g('tg.cloudEnabled'));
        if (g('tg.enableManga') !== undefined) enableManga = Boolean(g('tg.enableManga'));
        if (g('tg.enableAnime') !== undefined) enableAnime = Boolean(g('tg.enableAnime'));
        if (g('tg.enableNovel') !== undefined) enableNovel = Boolean(g('tg.enableNovel'));
        if (typeof g('tg.mangaChatId') === 'string') mangaChatId = g('tg.mangaChatId');
        if (typeof g('tg.animeChatId') === 'string') animeChatId = g('tg.animeChatId');
        if (typeof g('tg.novelChatId') === 'string') novelChatId = g('tg.novelChatId');
        if (typeof g('tg.streamingChatId') === 'string') streamingChatId = g('tg.streamingChatId');
        if (typeof g('tg.cloudStorageMode') === 'string') cloudStorageMode = g('tg.cloudStorageMode');
        if (typeof g('tg.cloudPersonalChatId') === 'string') cloudPersonalChatId = g('tg.cloudPersonalChatId');
        if (g('tg.cloudChatIsForum') !== undefined) cloudChatIsForum = Boolean(g('tg.cloudChatIsForum'));
        if (typeof g('tg.cloudChatTitle') === 'string') cloudChatTitle = g('tg.cloudChatTitle');
        if (typeof g('tg.cloudVerifiedBotUsername') === 'string') cloudVerifiedBotUsername = g('tg.cloudVerifiedBotUsername');
        if (g('tg.cloudSetupVerified') !== undefined) cloudSetupVerified = Boolean(g('tg.cloudSetupVerified'));
        if (g('tg.uploadMode') !== undefined) uploadMode = g('tg.uploadMode');
        if (g('tg.novelUploadMode') !== undefined) novelUploadMode = g('tg.novelUploadMode');
        if (g('tg.topicMode') !== undefined) topicMode = g('tg.topicMode');
        if (g('tg.deleteLocalSafe') !== undefined) deleteLocalSafe = Boolean(g('tg.deleteLocalSafe'));
        if (g('tg.autoSyncLocal') !== undefined) autoSyncLocal = Boolean(g('tg.autoSyncLocal'));
        if (g('tg.restoreToLocal') !== undefined) restoreToLocal = Boolean(g('tg.restoreToLocal'));
        if (g('tg.namingMode') !== undefined) namingMode = g('tg.namingMode');
        if (g('tg.namingTemplate') !== undefined) namingTemplate = g('tg.namingTemplate');
        if (g('tg.chatId') !== undefined) chatId = g('tg.chatId') || '';
        if (g('tg.extOrganizeMode') !== undefined) extOrganizeMode = g('tg.extOrganizeMode');
        if (g('tg.extWifiOnly') !== undefined) extWifiOnly = Boolean(g('tg.extWifiOnly'));
        if (g('tg.lastIndexMessageId') !== undefined) lastIndexMessageId = Number(g('tg.lastIndexMessageId')) || 0;
        if (g('tg.extensionSchemaVersion') !== undefined) extensionSchemaVersion = Number(g('tg.extensionSchemaVersion')) || 1;
        if (typeof g('tg.extensionChannelsJson') === 'string') extensionChannelsJson = g('tg.extensionChannelsJson');
        if (typeof g('tg.extensionWorksJson') === 'string') extensionWorksJson = g('tg.extensionWorksJson');
        if (typeof g('tg.cloudHistoryJson') === 'string') cloudHistoryJson = g('tg.cloudHistoryJson');
        if (typeof g('tg.localCloudUploadQueueJson') === 'string') localCloudUploadQueueJson = g('tg.localCloudUploadQueueJson');
        if (typeof g('tg.localCloudSyncedHashesJson') === 'string') localCloudSyncedHashesJson = g('tg.localCloudSyncedHashesJson');
        if (typeof g('tg.cloudWorkDestinationsJson') === 'string') cloudWorkDestinationsJson = g('tg.cloudWorkDestinationsJson');
        if (typeof g('tg.cloudKnownTopicsJson') === 'string') cloudKnownTopicsJson = g('tg.cloudKnownTopicsJson');
        if (Array.isArray(g('tg.autoSyncMangaIds'))) autoSyncMangaIds = g('tg.autoSyncMangaIds').map(String);
      })
      .catch(() => {});
  });

  const isConnected = $derived(Boolean(telegramInfo?.authenticated));
  const tdlibReady = $derived(Boolean(telegramInfo?.libraryLoaded));
  const previewFile = $derived(
    namingMode === 'PRESERVE_ORIGINAL'
      ? 'Cap 12.cbz'
      : namingMode === 'AUTO_ORGANIZED'
        ? 'Solo Leveling - Capítulo 12.cbz'
        : namingTemplate.replace('{title}', 'Solo Leveling').replace('{chapter}', '12').replace('{ext}', 'cbz')
  );

  async function startSharedAuth(): Promise<boolean> {
    busy = true;
    try {
      const parsedId = apiId.trim() ? Number(apiId.trim()) : null;
      const cleanedHash = apiHash.trim() || null;
      await invoke('telegram_start_session', { apiId: parsedId, apiHash: cleanedHash });
      authStep = 'phone';
      return true;
    } catch (e) {
      onNotify(String(e), 'err');
      return false;
    } finally {
      busy = false;
    }
  }

  async function sendPhone() {
    if (!phone.trim()) {
      onNotify('Informe seu número de telefone com código do país (ex.: +55...).', 'err');
      return;
    }
    busy = true;
    try {
      const parsedId = apiId.trim() ? Number(apiId.trim()) : null;
      const cleanedHash = apiHash.trim() || null;
      await invoke('telegram_start_session', { apiId: parsedId, apiHash: cleanedHash });
      await invoke('telegram_send', { request: { '@type': 'setAuthenticationPhoneNumber', phone_number: phone.trim() } });
      authStep = 'code';
      onNotify('Código enviado para o seu aplicativo Telegram.', 'info');
    } catch (e) {
      onNotify(String(e), 'err');
    } finally {
      busy = false;
    }
  }

  async function sendCode() {
    busy = true;
    try {
      await invoke('telegram_send', { request: { '@type': 'checkAuthenticationCode', code: code.trim() } });
      showAuthModal = false;
      onRefreshTelegram();
      onNotify('Conta Telegram conectada com sucesso!', 'ok');
    } catch (e) {
      const s = String(e);
      if (s.toLowerCase().includes('password')) authStep = '2fa';
      else onNotify(s, 'err');
    } finally {
      busy = false;
    }
  }

  async function send2fa() {
    busy = true;
    try {
      await invoke('telegram_send', { request: { '@type': 'checkAuthenticationPassword', password: password2fa } });
      showAuthModal = false;
      onRefreshTelegram();
      onNotify('Conta Telegram conectada com sucesso!', 'ok');
    } catch (e) {
      onNotify(String(e), 'err');
    } finally {
      busy = false;
    }
  }
</script>

<div class="tg-wrap">
  {#if page === 'hub'}
    <!-- EXACT Android SettingsTelegramScreen.kt DUAL-CARD LANDING -->
    <button class="tg-hub-card" onclick={() => (page = 'cloud')}>
      <div class="tg-hub-icon cloud"><Icon name="cloud" size={32} /></div>
      <div class="tg-hub-copy">
        <div class="tg-hub-title">Telegram Cloud</div>
        <div class="tg-hub-desc">
          Faça backup e restaure os capítulos da sua biblioteca com segurança usando o seu próprio bot e grupo no Telegram.
        </div>
      </div>
      <Icon name="forward" size={20} />
    </button>

    <button class="tg-hub-card" onclick={() => (page = 'extension')}>
      <div class="tg-hub-icon ext"><Icon name="message" size={32} /></div>
      <div class="tg-hub-copy">
        <div class="tg-hub-title">Telegram Extensão</div>
        <div class="tg-hub-desc">
          Use canais autorizados do Telegram como fontes para ler arquivos CBZ, PDF e EPUB diretamente no Project Nox.
        </div>
      </div>
      <Icon name="forward" size={20} />
    </button>

  {:else if page === 'cloud'}
    <div class="sub-head">
      <button class="btn btn-ghost btn-sm" onclick={() => (page = 'hub')}><Icon name="back" size={16} /> Telegram</button>
      <h3>Telegram Cloud</h3>
      <button class="icon-btn" title="Como configurar" onclick={() => (showHelp = 'cloud')}>?</button>
    </div>

    <!-- Friendly Assistant Card -->
    <div class="tg-hero-card">
      <div class="tg-hero-top">
        <div>
          <div class="tg-hero-title">Assistente do Telegram Cloud</div>
          <div class="tg-hero-sub">
            {cloudEnabled ? 'Backup na nuvem ativado e pronto para uso.' : 'Configure em poucos passos para proteger sua biblioteca.'}
          </div>
        </div>
        <span class="badge-pill" class:ok={cloudEnabled}>{cloudEnabled ? 'Ativo' : 'Pronto para configurar'}</span>
      </div>
      <div style="display:flex;gap:8px;flex-wrap:wrap">
        <button class="btn btn-primary btn-sm" onclick={() => { showAdvanced = true; onNotify('Preencha o Bot e o Grupo na seção abaixo ou conecte sua conta.', 'info'); }}>
          Configurar Telegram Cloud
        </button>
        <button class="btn btn-tonal btn-sm" onclick={() => (showHelp = 'cloud')}>Ver tutorial</button>
      </div>
    </div>

    <!-- Shared Account Card -->
    <div class="more-group-card">
      <div class="pref-row" style="flex-wrap:wrap;gap:12px">
        <div class="pref-copy">
          <span class="pref-title">Conta Telegram</span>
          <span class="pref-sub">
            {#if isConnected}
              Conta conectada e compartilhada com Telegram Extensão.
            {:else}
              Opcional para envio pelo bot; necessária para descobrir tópicos automaticamente e compartilhar com Telegram Extensão.
            {/if}
          </span>
        </div>
        <button class="btn btn-tonal btn-sm" onclick={() => { authStep = 'start'; showAuthModal = true; }}>
          {isConnected ? 'Gerenciar conta' : 'Conectar conta'}
        </button>
      </div>
    </div>

    <!-- Core Friendly Controls -->
    <div class="more-group-card">
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Ativar Telegram Cloud</span><span class="pref-sub">Backup e restauração em arquivo único (sem particionamento)</span></div>
        <button role="switch" aria-checked={cloudEnabled} type="button" aria-label="Ativar Telegram Cloud" class="nox-switch" class:on={cloudEnabled} onclick={() => { cloudEnabled = !cloudEnabled; save('tg.cloudEnabled', cloudEnabled); }}></button>
      </div>
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Mangás</span><span class="pref-sub">Envia capítulos em CBZ preservando OCR e tradução quando ativados</span></div>
        <button role="switch" aria-checked={enableManga} type="button" aria-label="Enviar mangás automaticamente" class="nox-switch" class:on={enableManga} onclick={() => { enableManga = !enableManga; save('tg.enableManga', enableManga); }}></button>
      </div>
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Animes</span><span class="pref-sub">Envia episódios no formato original (MP4, MKV, WebM, M4V, TS) sem recompressão</span></div>
        <button role="switch" aria-checked={enableAnime} type="button" aria-label="Enviar animes automaticamente" class="nox-switch" class:on={enableAnime} onclick={() => { enableAnime = !enableAnime; save('tg.enableAnime', enableAnime); }}></button>
      </div>
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Light Novels</span><span class="pref-sub">Preserva EPUB, HTML ou TXT e suporta envio da versão traduzida</span></div>
        <button role="switch" aria-checked={enableNovel} type="button" aria-label="Enviar light novels automaticamente" class="nox-switch" class:on={enableNovel} onclick={() => { enableNovel = !enableNovel; save('tg.enableNovel', enableNovel); }}></button>
      </div>
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Mangás — o que enviar após tradução</span></div>
        <NoxSelect
          value={uploadMode}
          options={[
            { value: 'TRANSLATED_WHEN_AUTO', label: 'Traduzido quando automático' },
            { value: 'TRANSLATED', label: 'Apenas traduzido' },
            { value: 'ORIGINAL', label: 'Apenas original' },
            { value: 'BOTH', label: 'Ambos (original e traduzido)' },
          ]}
          onchange={(v) => { uploadMode = String(v); save('tg.uploadMode', uploadMode); }}
        />
      </div>
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Light Novels — o que enviar após tradução</span></div>
        <NoxSelect
          value={novelUploadMode}
          options={[
            { value: 'TRANSLATED_WHEN_AUTO', label: 'Traduzido quando automático' },
            { value: 'TRANSLATED', label: 'Apenas traduzido' },
            { value: 'ORIGINAL', label: 'Apenas original' },
            { value: 'BOTH', label: 'Ambos (original e traduzido)' },
          ]}
          onchange={(v) => { novelUploadMode = String(v); save('tg.novelUploadMode', novelUploadMode); }}
        />
      </div>
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Organização em tópicos</span><span class="pref-sub">Cria um tópico limpo por obra (mantém tópicos independentes em obras homônimas)</span></div>
        <NoxSelect
          value={topicMode}
          options={[
            { value: 'AUTO_BY_WORK', label: 'Automática por obra' },
            { value: 'AUTO_BY_MEDIA', label: 'Automática por tipo de mídia' },
            { value: 'MANUAL', label: 'Manual' },
          ]}
          onchange={(v) => { topicMode = String(v); save('tg.topicMode', topicMode); }}
        />
      </div>
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Apagar arquivo local após backup confirmado</span><span class="pref-sub">Só remove depois de confirmar a integridade e disponibilidade na nuvem</span></div>
        <button role="switch" aria-checked={deleteLocalSafe} type="button" aria-label="Apagar arquivo local após backup" class="nox-switch" class:on={deleteLocalSafe} onclick={() => { deleteLocalSafe = !deleteLocalSafe; save('tg.deleteLocalSafe', deleteLocalSafe); }}></button>
      </div>
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Gerenciador da nuvem</span><span class="pref-sub">Gerencie mangás, animes e light novels, acompanhe uploads e restaure arquivos</span></div>
        <button type="button" class="btn btn-tonal btn-sm" onclick={() => (showCloudManager = true)}>Abrir gerenciador</button>
      </div>
    </div>

    <!-- Collapsed Advanced & Diagnostics (NEVER shown by default!) -->
    <button class="btn btn-ghost" style="align-self:center" onclick={() => (showAdvanced = !showAdvanced)}>
      {showAdvanced ? '▲ Ocultar configurações avançadas e diagnóstico' : '▼ Mostrar configurações avançadas e diagnóstico'}
    </button>

    {#if showAdvanced}
      <div class="more-group-card">
        <div class="pref-row" style="flex-wrap:wrap;gap:10px">
          <div class="pref-copy"><span class="pref-title">Token do Bot (BotFather)</span><span class="pref-sub">Armazenado localmente no cofre seguro</span></div>
          <input type="password" class="nox-input" style="max-width:260px" placeholder="Cole o token do seu bot" bind:value={botToken} onblur={() => { if (botToken.trim()) invoke('save_api_secret', { key: 'telegram_bot_token', value: botToken.trim() }).then(() => onNotify('Token do bot salvo com segurança.', 'ok')).catch(() => {}); }} />
        </div>
        <div class="pref-row" style="flex-wrap:wrap;gap:10px">
          <div class="pref-copy"><span class="pref-title">Grupo / Canal padrão</span></div>
          <input class="nox-input" style="max-width:260px" placeholder="ID do grupo (ex.: -100...)" bind:value={chatId} onblur={() => save('tg.chatId', chatId)} />
        </div>
        <div class="pref-row" style="flex-wrap:wrap;gap:10px">
          <div class="pref-copy"><span class="pref-title">Destino específico — Mangás</span><span class="pref-sub">Opcional (vazio usa o grupo padrão)</span></div>
          <input class="nox-input" style="max-width:260px" placeholder="ID opcional" bind:value={mangaChatId} onblur={() => save('tg.mangaChatId', mangaChatId)} />
        </div>
        <div class="pref-row" style="flex-wrap:wrap;gap:10px">
          <div class="pref-copy"><span class="pref-title">Destino específico — Animes</span><span class="pref-sub">Opcional (vazio usa o grupo padrão)</span></div>
          <input class="nox-input" style="max-width:260px" placeholder="ID opcional" bind:value={animeChatId} onblur={() => save('tg.animeChatId', animeChatId)} />
        </div>
        <div class="pref-row" style="flex-wrap:wrap;gap:10px">
          <div class="pref-copy"><span class="pref-title">Destino específico — Light Novels</span><span class="pref-sub">Opcional (vazio usa o grupo padrão)</span></div>
          <input class="nox-input" style="max-width:260px" placeholder="ID opcional" bind:value={novelChatId} onblur={() => save('tg.novelChatId', novelChatId)} />
        </div>
        <div class="pref-row" style="flex-wrap:wrap;gap:10px">
          <div class="pref-copy"><span class="pref-title">Destino específico — Streaming</span><span class="pref-sub">Opcional (vazio usa o grupo padrão)</span></div>
          <input class="nox-input" style="max-width:260px" placeholder="ID opcional" bind:value={streamingChatId} onblur={() => save('tg.streamingChatId', streamingChatId)} />
        </div>
        <div class="pref-row" style="flex-wrap:wrap;gap:10px">
          <div class="pref-copy"><span class="pref-title">Modo de armazenamento</span></div>
          <NoxSelect
            value={cloudStorageMode}
            options={[
              { value: 'BOT', label: 'Bot (BotFather)' },
              { value: 'PERSONAL', label: 'Conta pessoal (TDLib)' },
            ]}
            onchange={(v) => { cloudStorageMode = String(v); save('tg.cloudStorageMode', cloudStorageMode); }}
          />
        </div>
        {#if cloudStorageMode === 'PERSONAL'}
          <div class="pref-row" style="flex-wrap:wrap;gap:10px">
            <div class="pref-copy"><span class="pref-title">Chat pessoal de destino</span></div>
            <input class="nox-input" style="max-width:260px" placeholder="ID do chat pessoal" bind:value={cloudPersonalChatId} onblur={() => save('tg.cloudPersonalChatId', cloudPersonalChatId)} />
          </div>
        {/if}
        <div class="pref-row"><div class="pref-copy"><span class="pref-title">Grupo é fórum (tópicos ativos)</span><span class="pref-sub">{cloudChatTitle ? `Grupo: ${cloudChatTitle}` : 'Configure o grupo acima'}{cloudVerifiedBotUsername ? ` · @${cloudVerifiedBotUsername}` : ''}</span></div><button role="switch" aria-checked={cloudChatIsForum} type="button" aria-label="Grupo é fórum" class="nox-switch" class:on={cloudChatIsForum} onclick={() => { cloudChatIsForum = !cloudChatIsForum; save('tg.cloudChatIsForum', cloudChatIsForum); }}></button></div>
        <div class="pref-row"><div class="pref-copy"><span class="pref-title">Upload automático da Pasta Local</span></div><button role="switch" aria-checked={autoSyncLocal} type="button" aria-label="Upload automático da Pasta Local" class="nox-switch" class:on={autoSyncLocal} onclick={() => { autoSyncLocal = !autoSyncLocal; save('tg.autoSyncLocal', autoSyncLocal); }}></button></div>
        <div class="pref-row"><div class="pref-copy"><span class="pref-title">Restaurar para a Pasta Local</span></div><button type="button" role="switch" aria-checked={restoreToLocal} class="nox-switch" class:on={restoreToLocal} onclick={() => { restoreToLocal = !restoreToLocal; save('tg.restoreToLocal', restoreToLocal); }}></button></div>
        <div class="pref-row">
          <div class="pref-copy"><span class="pref-title">Nomeação dos arquivos</span><span class="pref-sub">Prévia: {previewFile}</span></div>
          <NoxSelect
            value={namingMode}
            options={[
              { value: 'PRESERVE_ORIGINAL', label: 'Preservar original' },
              { value: 'AUTO_ORGANIZED', label: 'Organizado automaticamente' },
              { value: 'CUSTOM_TEMPLATE', label: 'Modelo personalizado' },
            ]}
            onchange={(v) => { namingMode = String(v); save('tg.namingMode', namingMode); }}
          />
        </div>
        {#if namingMode === 'CUSTOM_TEMPLATE'}
          <div class="pref-row"><div class="pref-copy"><span class="pref-title">Modelo</span></div><input class="nox-input" style="max-width:260px" bind:value={namingTemplate} onblur={() => save('tg.namingTemplate', namingTemplate)} /></div>
        {/if}
        <div class="pref-row">
          <div class="pref-copy">
            <span class="pref-title">Estado sincronizado da nuvem</span>
            <span class="pref-sub">
              Histórico: {countJsonEntries(cloudHistoryJson, true)} •
              Fila local: {countJsonEntries(localCloudUploadQueueJson, true)} •
              Hashes: {countJsonEntries(localCloudSyncedHashesJson, true)} •
              Destinos: {countJsonEntries(cloudWorkDestinationsJson, false)} •
              Tópicos: {countJsonEntries(cloudKnownTopicsJson, false)} •
              Auto-sync: {autoSyncMangaIds.length}
            </span>
          </div>
          <button type="button" class="btn btn-ghost btn-sm" onclick={resetTelegramStateCaches}>Limpar estado</button>
        </div>
        <div class="pref-row">
          <div class="pref-copy">
            <span class="pref-title">Diagnóstico interno</span>
            <span class="pref-sub">Biblioteca nativa: {tdlibReady ? `Carregada (v${telegramInfo?.tdlibVersion || '?'})` : (telegramInfo?.detail || 'Indisponível')} • Índice #{lastIndexMessageId} • Schema v{extensionSchemaVersion} • Canais: {countJsonEntries(extensionChannelsJson, true)} • Obras: {countJsonEntries(extensionWorksJson, true)}</span>
          </div>
          <button class="btn btn-ghost btn-sm" onclick={onRefreshTelegram}>Verificar</button>
        </div>
      </div>
    {/if}

  {:else if page === 'extension'}
    <div class="sub-head">
      <button class="btn btn-ghost btn-sm" onclick={() => (page = 'hub')}><Icon name="back" size={16} /> Telegram</button>
      <h3>Telegram Extensão</h3>
      <button class="icon-btn" title="Como funciona" onclick={() => (showHelp = 'extension')}>?</button>
    </div>

    <div class="tg-hero-card">
      <div class="tg-hero-top">
        <div>
          <div class="tg-hero-title">Canais autorizados como fontes</div>
          <div class="tg-hero-sub">Leia arquivos CBZ, PDF e EPUB de canais do Telegram organizados automaticamente em obras e capítulos.</div>
        </div>
        <span class="badge-pill" class:ok={isConnected}>{isConnected ? 'Conectado' : 'Pronto'}</span>
      </div>
      <div style="display:flex;gap:8px;flex-wrap:wrap">
        <button class="btn btn-primary btn-sm" onclick={() => { if (!isConnected) { authStep = 'start'; showAuthModal = true; } else onNotify('Gerenciador de canais pronto.', 'info'); }}>
          Abrir gerenciador
        </button>
        <button class="btn btn-tonal btn-sm" onclick={() => (showHelp = 'extension')}>Tutorial</button>
      </div>
    </div>

    <div class="more-group-card">
      <div class="pref-row" style="flex-wrap:wrap;gap:12px">
        <div class="pref-copy">
          <span class="pref-title">Conta Telegram</span>
          <span class="pref-sub">{isConnected ? 'Sessão compartilhada com Telegram Cloud ativa.' : 'Conecte sua conta para acessar seus canais autorizados.'}</span>
        </div>
        <button class="btn btn-tonal btn-sm" onclick={() => { authStep = 'start'; showAuthModal = true; }}>{isConnected ? 'Gerenciar' : 'Conectar conta'}</button>
      </div>
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Modo de organização</span></div>
        <NoxSelect
          value={extOrganizeMode}
          options={[
            { value: 'AUTO', label: 'Automático' },
            { value: 'SINGLE_WORK', label: 'Obra única por canal' },
            { value: 'MULTI_WORK', label: 'Múltiplas obras por canal' },
          ]}
          onchange={(v) => { extOrganizeMode = String(v); save('tg.extOrganizeMode', extOrganizeMode); }}
        />
      </div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Pausar downloads de canais em conexão limitada</span></div><button type="button" role="switch" aria-checked={extWifiOnly} class="nox-switch" class:on={extWifiOnly} onclick={() => { extWifiOnly = !extWifiOnly; save('tg.extWifiOnly', extWifiOnly); }}></button></div>
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Cache local de arquivos</span><span class="pref-sub">Remove cópias temporárias de CBZ, PDF e EPUB</span></div>
        <button class="btn btn-tonal btn-sm" onclick={async () => {
          try {
            const freed = await invoke<number>('cache_clear', { category: 'temp' });
            onNotify(`Cache temporário limpo (${(freed / 1048576).toFixed(2)} MB liberados).`, 'ok');
          } catch (e) {
            onNotify(String(e), 'err');
          }
        }}>Limpar cache</button>
      </div>
    </div>
  {/if}
</div>

{#if showHelp}
  <div class="modal-backdrop" role="dialog" aria-modal="true">
    <div class="modal-card" style="width:min(520px,92vw);display:flex;flex-direction:column;gap:12px">
      <div style="display:flex;justify-content:space-between;align-items:center;gap:10px">
        <h3 style="margin:0">{showHelp === 'cloud' ? 'Como usar o Telegram Cloud' : 'Como usar o Telegram Extensão'}</h3>
        <button class="icon-btn" onclick={() => (showHelp = null)} aria-label="Fechar"><Icon name="close" size={18} /></button>
      </div>
      {#if showHelp === 'cloud'}
        <p style="margin:0;color:var(--text-dim);line-height:1.55">1. Crie um bot gratuito no @BotFather do Telegram e um grupo privado.<br/>2. Ative a opção "Tópicos" no grupo se quiser organizar por obra.<br/>3. Cole o token e o grupo em "Configurações avançadas".<br/>4. Opcionalmente conecte sua conta para descobrir tópicos e compartilhar com o Telegram Extensão.</p>
      {:else}
        <p style="margin:0;color:var(--text-dim);line-height:1.55">1. Conecte sua conta Telegram (a mesma sessão pode ser reutilizada pelo Telegram Cloud).<br/>2. Escolha apenas canais autorizados que possuam arquivos CBZ, PDF ou EPUB.<br/>3. O Project Nox agrupa automaticamente capítulos e permite leitura offline.</p>
      {/if}
      <button class="btn btn-primary" onclick={() => (showHelp = null)}>Entendi</button>
    </div>
  </div>
{/if}

{#if showAuthModal}
  <div class="modal-backdrop" role="dialog" aria-modal="true">
    <div class="modal-card" style="width:min(460px,92vw);display:flex;flex-direction:column;gap:12px">
      <div style="display:flex;justify-content:space-between;align-items:center">
        <h3 style="margin:0">Conectar conta Telegram</h3>
        <button class="icon-btn" onclick={() => (showAuthModal = false)}><Icon name="close" size={18} /></button>
      </div>
      {#if !tdlibReady}
        <p style="margin:0;color:var(--warn);font-size:0.88rem">Aguardando módulo nativo do Telegram ({telegramInfo?.detail || 'indisponível'}). Você ainda pode configurar o bot normalmente.</p>
      {/if}
      {#if authStep === 'start' || authStep === 'phone'}
        <p style="margin:0;font-size:0.88rem;color:var(--text-dim)">Entre diretamente com seu número do Telegram — igual ao Android. Não é necessário criar API ID ou API Hash.</p>
        <input class="nox-input" placeholder="Telefone com código do país (ex.: +5511999999999)" bind:value={phone} onkeydown={(e) => { if (e.key === 'Enter' && !busy && tdlibReady) void sendPhone(); }} />
        <button class="btn btn-primary" disabled={busy || !tdlibReady} onclick={sendPhone}>{busy ? 'Enviando...' : 'Enviar código'}</button>
        <details bind:open={showCustomApiCreds} style="margin-top:4px">
          <summary style="cursor:pointer;font-size:0.8rem;color:var(--text-dim)">Avançado: usar credenciais próprias (opcional)</summary>
          <div style="display:flex;flex-direction:column;gap:8px;margin-top:8px">
            <input class="nox-input" placeholder="App api_id (opcional)" bind:value={apiId} />
            <input class="nox-input" type="password" placeholder="App api_hash (opcional)" bind:value={apiHash} />
          </div>
        </details>
      {:else if authStep === 'code'}
        <input class="nox-input" placeholder="Código recebido no Telegram" bind:value={code} />
        <button class="btn btn-primary" disabled={busy} onclick={sendCode}>Confirmar</button>
      {:else}
        <input class="nox-input" type="password" placeholder="Senha de verificação em duas etapas" bind:value={password2fa} />
        <button class="btn btn-primary" disabled={busy} onclick={send2fa}>Entrar</button>
      {/if}
    </div>
  </div>
{/if}

{#if showCloudManager}
  <TelegramCloudManagerModal onClose={() => (showCloudManager = false)} {onNotify} />
{/if}

<style>
  .tg-wrap { display: flex; flex-direction: column; gap: 14px; }
  .tg-hub-card { all: unset; cursor: pointer; display: flex; align-items: center; gap: 16px; padding: 20px 22px; border-radius: 18px; background: var(--surface-glass); border: 1px solid var(--outline-variant); transition: all 150ms ease; }
  .tg-hub-card:hover { border-color: rgba(var(--primary-rgb, 147, 51, 234),0.65); background: var(--surface-high); transform: translateY(-1px); }
  .tg-hub-icon { width: 58px; height: 58px; border-radius: 16px; display: flex; align-items: center; justify-content: center; flex-shrink: 0; }
  .tg-hub-icon.cloud { background: rgba(var(--primary-rgb, 147, 51, 234),0.22); color: #c084fc; }
  .tg-hub-icon.ext { background: rgba(var(--accent-rgb, 251, 191, 36), 0.18); color: var(--accent); }
  .tg-hub-copy { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 4px; }
  .tg-hub-title { font-size: 1.12rem; font-weight: 750; color: var(--text); }
  .tg-hub-desc { font-size: 0.9rem; color: var(--text-dim); line-height: 1.45; }
  .sub-head { display: flex; align-items: center; gap: 10px; }
  .sub-head h3 { margin: 0; flex: 1; font-size: 1.18rem; }
  .tg-hero-card { border-radius: 18px; padding: 18px 20px; background: linear-gradient(140deg, rgba(76,29,149,0.45), rgba(18,10,30,0.9)); border: 1px solid rgba(var(--primary-rgb, 147, 51, 234),0.45); display: flex; flex-direction: column; gap: 14px; }
  .tg-hero-top { display: flex; justify-content: space-between; align-items: flex-start; gap: 12px; flex-wrap: wrap; }
  .tg-hero-title { font-size: 1.08rem; font-weight: 750; }
  .tg-hero-sub { font-size: 0.88rem; color: var(--text-dim); margin-top: 3px; }
  .badge-pill { padding: 4px 10px; border-radius: 999px; font-size: 0.76rem; font-weight: 700; background: rgba(255,255,255,0.1); color: var(--text-dim); }
  .badge-pill.ok { background: rgba(74,222,128,0.18); color: #4ade80; }
</style>
