<script lang="ts">
  import { onMount } from 'svelte';
  import Icon from './Icon.svelte';

  let {
    t = {},
    onMarkShown,
    onCustomize,
    onDismiss,
  }: {
    t?: Record<string, string>;
    onMarkShown: () => void;
    onCustomize: () => void;
    onDismiss: () => void;
  } = $props();

  onMount(() => {
    // Adendo 12 Sec. 5: persist immediately on first display so Back/ESC/outside tap counts as shown.
    onMarkShown();
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        e.preventDefault();
        onDismiss();
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  });
</script>

<!-- svelte-ignore a11y_click_events_have_key_events a11y_no_noninteractive_element_interactions -->
<div
  class="modal-backdrop"
  role="dialog"
  aria-modal="true"
  aria-labelledby="nox-cat-popup-title"
  data-testid="category-customization-popup"
  tabindex="-1"
  onclick={(e) => {
    if (e.target === e.currentTarget) onDismiss();
  }}
>
  <div class="modal-card" style="max-width:480px;gap:14px">
    <div class="modal-head">
      <div style="display:flex;align-items:center;gap:10px">
        <span class="empty-icon-ring" style="width:36px;height:36px;margin:0">
          <Icon name="layers" size={18} />
        </span>
        <h2 id="nox-cat-popup-title" style="margin:0;font-size:1.1rem">{t.catPopupTitle || 'Personalize sua experiência'}</h2>
      </div>
      <button type="button" class="icon-btn" aria-label={t.close || 'Fechar'} onclick={onDismiss}>
        <Icon name="close" size={18} />
      </button>
    </div>

    <p style="margin:0;color:var(--text-muted);font-size:0.9rem;line-height:1.5">
      {t.catPopupBody || 'O Project Nox agora conta com quatro categorias visíveis por padrão:'}
      <strong>{t.manga || 'Mangás'}</strong>, <strong>{t.anime || 'Animes'}</strong>, <strong>{t.novel || 'Light Novels'}</strong> {t.catPopupAnd || 'e'} <strong>{t.streaming || 'Streaming'}</strong>.
      {t.catPopupSafeNote || 'Você pode ocultar qualquer uma delas a qualquer momento sem perder seus dados ou histórico.'}
    </p>

    <div
      style="display:flex;flex-wrap:wrap;gap:6px;padding:10px 12px;border-radius:12px;background:rgba(139,92,246,0.08);font-size:0.78rem;color:var(--text-dim)"
    >
      <span>{t.catPopupPath || 'Configurações → Aparência → Navegação e visibilidade'}</span>
    </div>

    <div style="display:flex;justify-content:flex-end;gap:8px;flex-wrap:wrap">
      <button type="button" class="btn btn-ghost" onclick={onDismiss}>
        {t.catPopupGotIt || 'Entendi'}
      </button>
      <button type="button" class="btn btn-primary" onclick={onCustomize}>
        {t.catPopupCustomize || 'Personalizar agora'}
      </button>
    </div>
  </div>
</div>
