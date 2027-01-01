import type { SettingsCategory } from './types';

export interface SettingsSearchEntry {
  id: string;
  category: SettingsCategory | 'profile' | 'sync';
  subTab?: string;
  expandAdvanced?: boolean;
  titleKey?: string;
  titleFallback: string;
  subtitleKey?: string;
  subtitleFallback: string;
  groupLabel: string;
  keywords: string[];
  platforms?: Array<'linux' | 'windows' | 'all'>;
}

export function normalizeSettingsQuery(input: string): string {
  if (!input) return '';
  return input
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase()
    .trim();
}

export const SETTINGS_SEARCH_INDEX: SettingsSearchEntry[] = [
  // Personalização -> Aparência
  { id: 'appearance.layout', category: 'appearance', titleFallback: 'Estilo de layout', subtitleFallback: 'Nox, Yōkai, Tadami, Komikku, Mihon', groupLabel: 'Aparência', keywords: ['layout', 'barra', 'yokai', 'tadami', 'komikku', 'mihon', 'nox'] },
  { id: 'appearance.themeMode', category: 'appearance', titleFallback: 'Modo do tema', subtitleFallback: 'Claro, escuro ou preto puro AMOLED', groupLabel: 'Aparência', keywords: ['tema', 'theme', 'amoled', 'escuro', 'dark', 'claro', 'light', 'obsidian'] },
  { id: 'appearance.pureAmoled', category: 'appearance', titleFallback: 'Preto puro no modo escuro', subtitleFallback: 'Fundo #000000 absoluto para contraste máximo', groupLabel: 'Aparência', keywords: ['amoled', 'preto puro', 'oled', 'pure black'] },
  { id: 'appearance.palettes', category: 'appearance', titleFallback: 'Paletas de tema (46)', subtitleFallback: 'Catppuccin, Nord, Dracula, Lavender, Midnight Dusk e mais', groupLabel: 'Aparência', keywords: ['paleta', 'palette', 'catppuccin', 'nord', 'dracula', 'cores', 'colors', 'tako'] },
  { id: 'appearance.accentColors', category: 'appearance', titleFallback: 'Personalização de cores', subtitleFallback: 'Cor principal e secundária em HEX com verificação WCAG AA', groupLabel: 'Aparência', keywords: ['cor', 'accent', 'hex', 'wcag', 'contraste', 'primaria', 'secundaria'] },
  { id: 'appearance.background', category: 'appearance', titleFallback: 'Fundo do aplicativo', subtitleFallback: 'Nox Cósmico, imagem PNG/JPG/WebP ou GIF animado', groupLabel: 'Aparência', keywords: ['fundo', 'background', 'wallpaper', 'gif', 'png', 'blur', 'opacidade', 'dim'] },
  { id: 'appearance.ambientEffects', category: 'appearance', titleFallback: 'Efeitos ambientais', subtitleFallback: 'Neve, sakura, aurora, vaga-lumes, chuva, brasas, estrelas', groupLabel: 'Aparência', keywords: ['efeitos', 'effects', 'neve', 'snow', 'sakura', 'aurora', 'chuva', 'rain', 'particulas'] },
  { id: 'appearance.glass', category: 'appearance', titleFallback: 'Efeito Liquid Glass', subtitleFallback: 'Cabeçalhos e navegação translúcidos com desfoque suave', groupLabel: 'Aparência', keywords: ['liquid glass', 'vidro', 'glass', 'translucido', 'blur'] },
  { id: 'appearance.coverBasedTheme', category: 'appearance', titleFallback: 'Cor dinâmica baseada na capa', subtitleFallback: 'Adapta o destaque na página de detalhes da obra', groupLabel: 'Aparência', keywords: ['capa', 'dinamica', 'dynamic', 'cover', 'palette'] },
  { id: 'appearance.profileEffects', category: 'appearance', titleFallback: 'Animações do perfil e vitrine', subtitleFallback: 'Aura, anel do avatar, brilho de XP e parallax', groupLabel: 'Aparência', keywords: ['perfil', 'vitrine', 'xp', 'aura', 'animacoes'] },
  { id: 'appearance.restoreDefaults', category: 'appearance', titleFallback: 'Restaurar padrões Nox', subtitleFallback: 'Volta para Obsidian Purple + AMOLED + Nox Cósmico', groupLabel: 'Aparência', keywords: ['restaurar', 'padrao', 'reset', 'default'] },
  // Aparência -> Navegação e visibilidade
  { id: 'appearance.navPosition', category: 'appearance', titleFallback: 'Posição da barra de navegação', subtitleFallback: 'Inferior flutuante, superior, esquerda ou direita', groupLabel: 'Aparência › Navegação e visibilidade', keywords: ['barra', 'navegacao', 'posicao', 'flutuante', 'lateral', 'topo', 'rail'] },
  { id: 'appearance.navAutoHide', category: 'appearance', titleFallback: 'Ocultar barra automaticamente ao rolar', subtitleFallback: 'Esconde a barra ao descer listas longas', groupLabel: 'Aparência › Navegação e visibilidade', keywords: ['ocultar', 'auto hide', 'rolar', 'scroll'] },
  { id: 'appearance.hideMangas', category: 'appearance', titleFallback: 'Ocultar mangás', subtitleFallback: 'Esconde Mangás em todas as telas sem apagar seus dados', groupLabel: 'Aparência › Navegação e visibilidade', keywords: ['ocultar', 'esconder', 'hide', 'manga', 'mangas', 'visibilidade', 'categoria'] },
  { id: 'appearance.hideAnimes', category: 'appearance', titleFallback: 'Ocultar animes', subtitleFallback: 'Esconde Animes em todas as telas sem apagar seus dados', groupLabel: 'Aparência › Navegação e visibilidade', keywords: ['ocultar', 'esconder', 'hide', 'anime', 'animes', 'visibilidade', 'categoria'] },
  { id: 'appearance.hideNovels', category: 'appearance', titleFallback: 'Ocultar light novels', subtitleFallback: 'Esconde Light Novels em todas as telas sem apagar seus dados', groupLabel: 'Aparência › Navegação e visibilidade', keywords: ['ocultar', 'esconder', 'hide', 'novel', 'novels', 'light novel', 'visibilidade', 'categoria'] },
  { id: 'appearance.hideStreaming', category: 'appearance', titleFallback: 'Ocultar streaming', subtitleFallback: 'Esconde Streaming em todas as telas sem apagar seus dados', groupLabel: 'Aparência › Navegação e visibilidade', keywords: ['ocultar', 'esconder', 'hide', 'streaming', 'filmes', 'series', 'visibilidade', 'categoria'] },
  { id: 'appearance.hideFeedTab', category: 'appearance', titleFallback: 'Ocultar aba Feed', subtitleFallback: 'Remove a aba Feed da tela Navegar', groupLabel: 'Aparência › Navegação e visibilidade', keywords: ['feed', 'ocultar', 'aba'] },
  { id: 'appearance.showSavedSearches', category: 'appearance', titleFallback: 'Exibir pesquisas anteriores no Feed', subtitleFallback: 'Mostra pesquisas salvas no Feed', groupLabel: 'Aparência › Navegação e visibilidade', keywords: ['pesquisas', 'salvas', 'feed', 'saved searches'] },
  { id: 'appearance.feedTimeoutSeconds', category: 'appearance', titleFallback: 'Tempo limite de carregamento do Feed', subtitleFallback: 'Espera máxima por linha do Feed', groupLabel: 'Aparência › Navegação e visibilidade', keywords: ['timeout', 'feed', 'tempo limite'] },
  { id: 'appearance.moveHistoryToMore', category: 'appearance', titleFallback: 'Mover Histórico para Mais', subtitleFallback: 'Remove Histórico da barra principal e exibe no menu Mais', groupLabel: 'Aparência › Navegação e visibilidade', keywords: ['historico', 'mover', 'mais', 'barra'] },
  // Aparência -> Exibição
  { id: 'appearance.locale', category: 'appearance', titleFallback: 'Idioma do aplicativo', subtitleFallback: '18 idiomas suportados incluindo RTL', groupLabel: 'Aparência › Exibição', keywords: ['idioma', 'language', 'portugues', 'english', 'ingles', 'rtl', 'japones', 'arabe'] },
  { id: 'appearance.uiScale', category: 'appearance', titleFallback: 'Escala da interface', subtitleFallback: 'Automático ou 100% a 200%', groupLabel: 'Aparência › Exibição', keywords: ['escala', 'zoom', 'dpi', 'scale', 'tamanho', 'acessibilidade'] },
  { id: 'appearance.displayProfile', category: 'appearance', titleFallback: 'Perfil de exibição', subtitleFallback: 'Padrão, Compacto, Confortável ou Amplo', groupLabel: 'Aparência › Exibição', keywords: ['densidade', 'compacto', 'confortavel', 'amplo', 'display profile'] },
  { id: 'appearance.dateFormat', category: 'appearance', titleFallback: 'Formato de data', subtitleFallback: 'DD/MM/AA, MM/DD/AA, AAAA-MM-DD', groupLabel: 'Aparência › Exibição', keywords: ['data', 'date', 'formato'] },
  { id: 'appearance.timeFormat', category: 'appearance', titleFallback: 'Formato de hora', subtitleFallback: '24 horas ou 12 horas', groupLabel: 'Aparência › Exibição', keywords: ['hora', 'time', '24h', '12h', 'relogio'] },
  { id: 'appearance.relativeTime', category: 'appearance', titleFallback: 'Tempo relativo', subtitleFallback: 'Exibe Hoje, Ontem e Há N dias', groupLabel: 'Aparência › Exibição', keywords: ['relativo', 'hoje', 'ontem', 'tempo'] },
  { id: 'appearance.groupUpdates', category: 'appearance', titleFallback: 'Agrupar atualizações por título', subtitleFallback: 'Combina capítulos da mesma obra', groupLabel: 'Aparência › Exibição', keywords: ['agrupar', 'atualizacoes', 'updates', 'titulo'] },
  { id: 'appearance.workDetailStyle', category: 'appearance', titleFallback: 'Estilo da página da obra', subtitleFallback: 'Nox Original, Cinematográfico, Centralizado ou Compacto', groupLabel: 'Aparência › Detalhes e Nox Ambient', keywords: ['obra', 'detalhes', 'cinematografico', 'compacto'] },
  { id: 'appearance.noxAmbient', category: 'appearance', titleFallback: 'Nox Ambient', subtitleFallback: 'Extrai a paleta da capa nos detalhes', groupLabel: 'Aparência › Detalhes e Nox Ambient', keywords: ['ambient', 'capa', 'cor'] },
  { id: 'appearance.bigPicture', category: 'appearance', titleFallback: 'Modo Big Picture (TV / Controle)', subtitleFallback: 'Navegação espacial por gamepad (Shift+F11)', groupLabel: 'Aparência › Detalhes e Nox Ambient', keywords: ['big picture', 'tv', 'controle', 'gamepad'] },
  { id: 'appearance.defaultMedia', category: 'appearance', titleFallback: 'Mídia padrão da Biblioteca e Navegar', subtitleFallback: 'Define a aba inicial ao abrir o aplicativo', groupLabel: 'Aparência › Padrões', keywords: ['padrao', 'inicial', 'midia', 'biblioteca', 'navegar', 'explorar', 'streaming'] },

  // Desempenho
  { id: 'performance.profile', category: 'performance', titleFallback: 'Perfil de desempenho', subtitleFallback: 'Automático, Máximo, Equilibrado, Qualidade visual ou Personalizado', groupLabel: 'Desempenho', keywords: ['desempenho', 'performance', 'ram', 'cpu', 'gpu', 'fps', 'fluidez'] },
  { id: 'performance.reduceMotion', category: 'performance', titleFallback: 'Reduzir animações', subtitleFallback: 'Desativa transições e efeitos pesados', groupLabel: 'Desempenho', keywords: ['animacao', 'motion', 'reduzir', 'acessibilidade'] },
  { id: 'performance.pauseMinimized', category: 'performance', titleFallback: 'Pausar efeitos em segundo plano', subtitleFallback: 'Reduz uso de CPU quando minimizado', groupLabel: 'Desempenho', keywords: ['pausar', 'minimizado', 'segundo plano', 'bateria'] },
  { id: 'performance.diagnostic', category: 'performance', titleFallback: 'Diagnóstico de desempenho', subtitleFallback: 'Mede tempo de quadro e uso de recursos', groupLabel: 'Desempenho', keywords: ['diagnostico', 'benchmark', 'fps', 'jank'] },

  // Perfil
  { id: 'profile.showcase', category: 'profile', titleFallback: 'Perfil e conquistas', subtitleFallback: 'Avatar, banner, nível, XP, sequência e privacidade', groupLabel: 'Perfil', keywords: ['perfil', 'avatar', 'banner', 'xp', 'conquistas', 'nivel', 'streak', 'vitrine'] },

  // Biblioteca
  { id: 'library.categories', category: 'library', titleFallback: 'Gerenciar categorias', subtitleFallback: 'Criar, editar ou remover categorias da biblioteca', groupLabel: 'Biblioteca', keywords: ['categorias', 'categoria', 'abas', 'organizar'] },
  { id: 'library.skipDuplicates', category: 'library', titleFallback: 'Ignorar capítulos duplicados', subtitleFallback: 'Evita exibir o mesmo capítulo de fontes diferentes', groupLabel: 'Biblioteca', keywords: ['duplicado', 'duplicatas', 'repetido'] },
  { id: 'library.displayMode', category: 'library', titleFallback: 'Modo de exibição da biblioteca', subtitleFallback: 'Grade compacta, confortável, somente capas ou lista', groupLabel: 'Biblioteca', keywords: ['grade', 'grid', 'lista', 'colunas', 'capa'] },
  { id: 'library.updatesFilters', category: 'library', titleFallback: 'Filtros da tela de Atualizações', subtitleFallback: 'Filtra favoritos, baixados, iniciados e não lidos', groupLabel: 'Biblioteca › Atualizações', keywords: ['atualizacoes', 'updates', 'filtro', 'lidos', 'baixados'] },
  { id: 'library.swipeActions', category: 'library', titleFallback: 'Ações de deslize nos capítulos', subtitleFallback: 'Marcar como lido, favorito ou baixar', groupLabel: 'Biblioteca', keywords: ['swipe', 'deslize', 'capitulo', 'favorito'] },

  // Leitor
  { id: 'reader.mode', category: 'reader', titleFallback: 'Modo de leitura padrão', subtitleFallback: 'Webtoon, RTL, LTR, vertical paginado ou página dupla', groupLabel: 'Leitor', keywords: ['webtoon', 'manga', 'rtl', 'ltr', 'pagina dupla', 'vertical', 'leitor', 'reader'] },
  { id: 'reader.fit', category: 'reader', titleFallback: 'Ajuste de página e zoom', subtitleFallback: 'Ajustar largura, altura, página ou original', groupLabel: 'Leitor', keywords: ['zoom', 'largura', 'altura', 'ajuste', 'fit', 'bordas', 'crop'] },
  { id: 'reader.enhancements', category: 'reader', titleFallback: 'Filtros de cor e brilho do leitor', subtitleFallback: 'Ajustes de contraste, sépia e cor personalizada', groupLabel: 'Leitor', keywords: ['brilho', 'contraste', 'cor', 'sepia', 'filtro'] },
  { id: 'reader.preload', category: 'reader', titleFallback: 'Pré-carregamento de páginas', subtitleFallback: 'Quantidade de páginas carregadas antecipadamente', groupLabel: 'Leitor', keywords: ['preload', 'pre-carregar', 'cache', 'wifi'] },

  // Player
  { id: 'player.general', category: 'player', subTab: 'player', titleFallback: 'Layout de controles do player', subtitleFallback: 'Rodapé centralizado, sobreposto ou PiP', groupLabel: 'Player › Geral', keywords: ['player', 'video', 'controles', 'pip', 'intro', 'aniskip'] },
  { id: 'player.gestures', category: 'player', subTab: 'gestures', titleFallback: 'Gestos e atalhos do player', subtitleFallback: 'Salto de 10s, brilho, volume e clique duplo', groupLabel: 'Player › Gestos', keywords: ['gesto', 'atalho', 'volume', 'brilho', 'seek', 'duplo'] },
  { id: 'player.decoder', category: 'player', subTab: 'decoder', titleFallback: 'Decodificador e Anime4K', subtitleFallback: 'Aceleração por hardware, gpu-next, shaders e deband', groupLabel: 'Player › Decodificador', keywords: ['anime4k', 'shader', 'hwdec', 'hardware', 'gpu-next', 'deband', 'mpv', 'decoder'] },
  { id: 'player.subtitle', category: 'player', subTab: 'subtitle', titleFallback: 'Legendas e fontes', subtitleFallback: 'Idioma preferencial, tamanho, cor e segunda legenda', groupLabel: 'Player › Legendas', keywords: ['legenda', 'subtitle', 'ass', 'srt', 'fonte', 'secundaria'] },
  { id: 'player.audio', category: 'player', subTab: 'audio', titleFallback: 'Áudio e idiomas', subtitleFallback: 'Idioma preferencial, correção de tom e canais', groupLabel: 'Player › Áudio', keywords: ['audio', 'dublado', 'japones', 'pitch', 'som', 'canais'] },
  { id: 'player.advanced', category: 'player', subTab: 'advanced', titleFallback: 'Configurações avançadas do mpv', subtitleFallback: 'mpv.conf, input.conf e P2P opcional', groupLabel: 'Player › Avançado', keywords: ['mpv', 'mpv.conf', 'input.conf', 'p2p', 'torrent'] },

  // Downloads
  { id: 'downloads.cbz', category: 'downloads', titleFallback: 'Salvar capítulos como CBZ', subtitleFallback: 'Compacta imagens em arquivo .cbz único', groupLabel: 'Downloads', keywords: ['cbz', 'zip', 'formato', 'download', 'baixar'] },
  { id: 'downloads.wifiOnly', category: 'downloads', titleFallback: 'Baixar apenas no Wi-Fi', subtitleFallback: 'Pausa fila em redes medidas', groupLabel: 'Downloads', keywords: ['wifi', 'rede', 'medida', 'dados'] },
  { id: 'downloads.autoRemove', category: 'downloads', titleFallback: 'Remover downloads concluídos', subtitleFallback: 'Limpa capítulos já lidos ou marcados', groupLabel: 'Downloads', keywords: ['remover', 'apagar', 'lido', 'auto'] },
  { id: 'downloads.folder', category: 'downloads', titleFallback: 'Pasta de downloads', subtitleFallback: 'Abrir configuração de armazenamento', groupLabel: 'Downloads', keywords: ['pasta', 'diretorio', 'local', 'storage'] },

  // Navegar
  { id: 'browse.nsfw', category: 'browse', titleFallback: 'Exibir conteúdo adulto (+18)', subtitleFallback: 'Controla fontes e extensões +18 em Navegar', groupLabel: 'Navegar', keywords: ['nsfw', '18', '+18', 'adulto', 'hentai', 'classificacao'] },
  { id: 'browse.autoCheckExt', category: 'browse', titleFallback: 'Verificar atualizações de extensões', subtitleFallback: 'Checagem automática periódica de fontes', groupLabel: 'Navegar', keywords: ['extensoes', 'fontes', 'atualizar', 'update', 'auto'] },
  { id: 'browse.hideInLibrary', category: 'browse', titleFallback: 'Ocultar obras já na biblioteca', subtitleFallback: 'Filtra resultados em Navegar e pesquisa global', groupLabel: 'Navegar', keywords: ['biblioteca', 'ocultar', 'fontes', 'pesquisa'] },
  { id: 'browse.pinnedSources', category: 'browse', titleFallback: 'Fontes fixadas e ocultas', subtitleFallback: 'Sincronizado com os pinos e filtros de Navegar', groupLabel: 'Navegar', keywords: ['fixadas', 'pinned', 'fontes', 'desativadas'] },

  // Telegram
  { id: 'telegram.hub', category: 'telegram', subTab: 'hub', titleFallback: 'Telegram Assistente e Nuvem', subtitleFallback: 'Conectar conta, nuvem privada e extensão Telegram', groupLabel: 'Telegram', keywords: ['telegram', 'nuvem', 'cloud', 'bot', 'tdlib'] },
  { id: 'telegram.cloud', category: 'telegram', subTab: 'cloud', titleFallback: 'Telegram Cloud (Backup na nuvem)', subtitleFallback: 'Gerenciador, tópicos e envio automático de capítulos', groupLabel: 'Telegram › Nuvem', keywords: ['telegram', 'cloud', 'nuvem', 'backup', 'upload', 'gerenciador'] },
  { id: 'telegram.extension', category: 'telegram', subTab: 'extension', titleFallback: 'Extensão Telegram', subtitleFallback: 'Canais como fonte de leitura e cache local', groupLabel: 'Telegram › Extensão', keywords: ['telegram', 'extensao', 'canal', 'fonte'] },

  // Traduções e OCR
  { id: 'translation.engines', category: 'translation', titleFallback: 'Idiomas e motores de tradução', subtitleFallback: 'OCR local, idioma de origem/destino e motor ativo', groupLabel: 'Traduções e OCR', keywords: ['traducao', 'ocr', 'idioma', 'manga', 'novel', 'engine', 'offline'] },
  { id: 'translation.providers', category: 'translation', titleFallback: 'Provedores IA e cofre de chaves', subtitleFallback: 'OpenAI, Gemini, DeepL, OpenRouter e servidores locais', groupLabel: 'Traduções e OCR', keywords: ['ia', 'ai', 'openai', 'gemini', 'deepl', 'api key', 'chave', 'openrouter'] },
  { id: 'translation.rules', category: 'translation', titleFallback: 'Regras de tradução automática', subtitleFallback: 'Traduzir após download, balões e SFX', groupLabel: 'Traduções e OCR', keywords: ['automatica', 'balao', 'sfx', 'cbz', 'inpaint'] },

  // Rastreamento
  { id: 'tracking.services', category: 'tracking', titleFallback: 'Serviços de rastreamento', subtitleFallback: 'AniList, MyAnimeList, Kitsu, MangaUpdates, Shikimori, Bangumi, RanobeDB', groupLabel: 'Rastreamento', keywords: ['anilist', 'myanimelist', 'mal', 'kitsu', 'mangaupdates', 'shikimori', 'bangumi', 'ranobedb', 'tracker'] },

  // Discord
  { id: 'discord.rpc', category: 'discord', titleFallback: 'Discord Rich Presence', subtitleFallback: 'Exibir leitura e reprodução no perfil do Discord', groupLabel: 'Discord', keywords: ['discord', 'rich presence', 'rpc', 'oauth', 'status'] },
  { id: 'discord.privacy', category: 'discord', titleFallback: 'Escudo de privacidade +18 no Discord', subtitleFallback: 'Oculta títulos adultos e modo anônimo no Discord', groupLabel: 'Discord', keywords: ['discord', 'nsfw', '18', 'escudo', 'privacidade', 'anonimo'] },

  // Debrid
  { id: 'debrid.providers', category: 'debrid', titleFallback: 'Serviços Debrid opcionais', subtitleFallback: 'TorBox, Real-Debrid, AllDebrid, Premiumize e Debrid-Link', groupLabel: 'Serviços Debrid', keywords: ['debrid', 'torbox', 'real-debrid', 'alldebrid', 'premiumize', 'streaming', 'cache'] },

  // Dados e armazenamento
  { id: 'data.storage', category: 'data', titleFallback: 'Localização de armazenamento', subtitleFallback: 'Pasta base, uso de espaço e arquivos locais', groupLabel: 'Dados e armazenamento', keywords: ['pasta', 'armazenamento', 'espaco', 'disco', 'storage'] },
  { id: 'data.backup', category: 'data', titleFallback: 'Backup e restauração', subtitleFallback: 'Exportar/importar biblioteca (.tachibk / JSON) e credenciais', groupLabel: 'Dados e armazenamento', keywords: ['backup', 'restaurar', 'exportar', 'importar', 'tachibk', 'restore'] },
  { id: 'data.smartCache', category: 'data', titleFallback: 'Cache inteligente e limpeza', subtitleFallback: 'Gerenciar espaço ocupado por capas, páginas e traduções', groupLabel: 'Dados e armazenamento', keywords: ['cache', 'limpar', 'armazenamento', 'espaco'] },

  // Sincronização
  { id: 'sync.lan', category: 'sync', titleFallback: 'Nox Sync (Sincronização local)', subtitleFallback: 'Parear Android, Linux e Windows na mesma rede LAN/Wi-Fi', groupLabel: 'Sincronização', keywords: ['sync', 'sincronizacao', 'parear', 'lan', 'wifi', 'codigo', 'qr'] },

  // Segurança
  { id: 'security.lock', category: 'security', titleFallback: 'Bloqueio do aplicativo e privacidade', subtitleFallback: 'Tempo para bloquear, modo anônimo e isolamento', groupLabel: 'Segurança e privacidade', keywords: ['bloqueio', 'senha', 'pin', 'seguranca', 'privacidade', 'cofre'] },

  // Avançado
  { id: 'advanced.updates', category: 'advanced', titleFallback: 'Atualizações do aplicativo', subtitleFallback: 'Canal estável ou prévia e checagem manual', groupLabel: 'Avançado', keywords: ['atualizacao', 'update', 'versao', 'canal', 'estavel', 'previa'] },
  { id: 'advanced.shortcuts', category: 'advanced', titleFallback: 'Atalhos de teclado e mouse', subtitleFallback: 'ESC, Alt+←, botões laterais do mouse, F11, Ctrl+F', groupLabel: 'Avançado', keywords: ['atalho', 'teclado', 'mouse', 'esc', 'f11', 'zoom'] },
  { id: 'advanced.resetDefaults', category: 'advanced', titleFallback: 'Restaurar configurações padrão', subtitleFallback: 'Redefine preferências mantendo biblioteca, histórico e contas', groupLabel: 'Avançado', keywords: ['restaurar', 'padrao', 'reset', 'limpar configuracoes', 'default'] },
  { id: 'advanced.diagnostics', category: 'advanced', expandAdvanced: true, titleFallback: 'Diagnóstico avançado', subtitleFallback: 'Sandbox, Keiyoushi Runtime, cache inteligente e exportação sanitizada', groupLabel: 'Avançado › Diagnóstico', keywords: ['diagnostico', 'sandbox', 'keiyoushi', 'cache', 'logs', 'debug'] },
  { id: 'advanced.network', category: 'advanced', expandAdvanced: true, titleFallback: 'DNS sobre HTTPS (DoH) e User-Agent', subtitleFallback: 'Rede, Cloudflare/Google/Quad9 DoH e User-Agent padrão', groupLabel: 'Avançado › Rede', keywords: ['dns', 'doh', 'cloudflare', 'user-agent', 'rede', 'network'] },

  // Sobre
  { id: 'about.info', category: 'about', titleFallback: 'Sobre o Project Nox', subtitleFallback: 'Versão, licenças, novidades, política de privacidade e suporte', groupLabel: 'Sobre', keywords: ['sobre', 'about', 'versao', 'licencas', 'privacidade', 'changelog', 'github'] },
];

export function searchSettingsIndex(
  query: string,
  platform: string = 'linux',
  t: Record<string, string> = {},
): Array<SettingsSearchEntry & { resolvedTitle: string; resolvedSubtitle: string }> {
  const nq = normalizeSettingsQuery(query);
  if (!nq) return [];
  const plat = platform.toLowerCase().includes('win') ? 'windows' : 'linux';
  const seen = new Set<string>();
  const out: Array<SettingsSearchEntry & { resolvedTitle: string; resolvedSubtitle: string }> = [];

  for (const item of SETTINGS_SEARCH_INDEX) {
    if (item.platforms && !item.platforms.includes('all') && !item.platforms.includes(plat)) continue;
    const resolvedTitle = (item.titleKey && t[item.titleKey]) || item.titleFallback;
    const resolvedSubtitle = (item.subtitleKey && t[item.subtitleKey]) || item.subtitleFallback;
    const haystack = normalizeSettingsQuery(
      [resolvedTitle, resolvedSubtitle, item.groupLabel, ...item.keywords].join(' '),
    );
    if (!haystack.includes(nq)) continue;
    const dedupeKey = `${item.category}|${item.id}`;
    if (seen.has(dedupeKey)) continue;
    seen.add(dedupeKey);
    out.push({ ...item, resolvedTitle, resolvedSubtitle });
  }
  return out;
}
