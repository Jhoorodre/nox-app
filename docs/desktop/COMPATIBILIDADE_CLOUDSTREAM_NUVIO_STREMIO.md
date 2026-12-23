# Compatibilidade: CloudStream, Nuvio e Stremio (Ponto 7 — Issue #92)

- **Data:** 2026-12-23
- **Escopo:** Investigação técnica obrigatória (somente leitura nas referências externas; zero código GPL-3.0 copiado) + arquitetura clean-room para Android, Linux x86_64 e Windows x86_64.
- **Referência da comunidade:** [ProjectNox-org/project-nox-app#92](https://github.com/ProjectNox-org/project-nox-app/issues/92) — `[Melhoria] CloudStream resource support` (autor: `dibradouane`, estado: `open`, 0 comentários). A issue solicita suporte aos recursos CloudStream dentro do Project Nox (não se trata de um scraper individual de site).

## 1. Resumo das Classificações

| Ecossistema | Origem / Licença de Referência | Classificação Final | Estratégia Adotada |
|---|---|---|---|
| **Stremio Addon Protocol** | [Stremio/stremio-addon-sdk](https://github.com/Stremio/stremio-addon-sdk) (MIT, protocolo HTTP aberto) | **VIÁVEL E RECOMENDADA** | Cliente HTTP nativo compartilhado (`manifest.json`, `/catalog`, `/meta`, `/stream`, `/subtitles`). Atende simultaneamente add-ons Stremio e add-ons HTTP usados pelo Nuvio. |
| **Nuvio JS Plugins** | [ccps2/nuviomobile](https://github.com/ccps2/nuviomobile) / [NuvioMedia/NuvioTV](https://github.com/NuvioMedia/NuvioTV) (GPL-3.0 — apenas referência de protocolo) | **VIÁVEL E RECOMENDADA** | Runtime JS local isolado (reaproveita `app.cash.quickjs.QuickJs` já embutido no Android; zero peso nativo extra). No Desktop usa runtime JS leve embutido (ex.: `rquickjs`/`boa_engine` em Rust, sem Node.js). |
| **CloudStream (`.cs3`)** | [recloudstream/cloudstream](https://github.com/recloudstream/cloudstream) (GPL-3.0 — apenas referência de formato) | **PARCIALMENTE VIÁVEL** | Parser clean-room `repo.json` → `plugins.json`, validação ZIP `.cs3` (ZIP Slip guard + `manifest.json` + `classes.dex`) e shim clean-room mínimo de `com.lagradost.cloudstream3` (`MainAPI`, `ExtractorApi`, `SearchResponse`, `LoadResponse`, `ExtractorLink`, `SubtitleFile`). Plugins que exigem UI privada ou WebView interativo do CloudStream falham graciosamente sem derrubar o app. |

## 2. Matriz de Avaliação Individual

| Critério | Stremio Addon Protocol | Nuvio JS Plugins | CloudStream (`.cs3`) |
|---|---|---|---|
| **Viabilidade técnica** | Alta (REST/JSON puro, sem execução de código remoto) | Alta (módulos JS leves em sandbox QuickJS) | Média (requer DEX/JVM + shims `MainAPI`/`NiceHttp`/`ExtractorApi`) |
| **Compatibilidade Android** | Sim (`OkHttp` + `kotlinx.serialization`) | Sim (`app.cash.quickjs.QuickJs` já presente no app para Novels) | Parcial (`DexClassLoader` / shims clean-room, isolado por plugin) |
| **Compatibilidade Linux x64** | Sim (nativo `reqwest` + `serde_json`) | Sim (sandbox JS embutido em Rust, sem Node.js) | Parcial (reaproveita worker `bwrap` + `jlink` JVM do Marco 1) |
| **Compatibilidade Windows x64** | Sim (nativo `reqwest` + `serde_json`) | Sim (sandbox JS embutido em Rust, sem Node.js) | Parcial (reaproveita JVM auxiliar do Marco 1; sandbox nativa pendente VM Windows) |
| **Dependências adicionais** | Nenhuma | Android: nenhuma (`QuickJs` já embutido). Desktop: crate JS leve | Reaproveita conversor DEX→JAR + `jlink` do Marco 1 |
| **Impacto em tamanho (APK/AppImage/EXE)** | `< 100 KB` | Android: `~50 KB` Kotlin; Desktop: `~2–4 MB` | Android: `~150 KB` shims; Desktop: `~200 KB` shims sobre o bridge existente |
| **Consumo de RAM / CPU** | Mínimo (requisições HTTP sob demanda) | Baixo (instância QuickJS isolada por execução + timeout) | Moderado (worker JVM sob demanda com expiração por ociosidade) |
| **Impacto no startup** | Zero (carregado sob demanda) | Zero (carregado sob demanda) | Zero (carregado sob demanda) |
| **Segurança** | Alta (apenas dados JSON; rejeita HTML/JS/ZIP; limites de tamanho e timeout) | Média-Alta (sem filesystem, sem tokens Nox/Telegram/trackers/IA, `fetch` filtrado, timeout rígido) | Média (no Linux isolado por `bwrap`; exige validação ZIP Slip + tamanho + rejeição de `.so` incompatíveis; **sem** `-XX:-BytecodeVerificationRemote`) |
| **Licenciamento** | MIT / protocolo HTTP aberto (clean-room) | Clean-room de contrato JSON/JS — **nenhum código GPL-3.0 copiado** | Clean-room de formato `repo.json`/`plugins.json`/`.cs3` — **nenhum código GPL-3.0 copiado** |
| **Complexidade de manutenção** | Baixa | Média | Alta (API CloudStream evolui frequentemente) |
| **Benefícios ao usuário** | Alto (vasto ecossistema de catálogos, metadados, legendas e streams HTTP) | Alto (execução local sem depender de servidor externo nem de Node.js) | Alto (atende diretamente à Issue #92 com repositórios comunitários) |

## 3. Decisão de Arquitetura e UX — Opção C (Gerenciador Unificado de Repositórios)

Escolhida a **Opção C**: **um único ponto de entrada** em **Explorar → Anime → Extensões → ⋮ → Adicionar repositório / add-on**, preservando minimalismo, identidade Obsidian Purple/AMOLED/Amarelo e os 5 layouts existentes:

1. **Autodetecção progressiva por formato** (com seletor manual de fallback se inconclusivo):
   - URL terminando em `manifest.json` ou JSON contendo `id`, `resources`, `types` e `catalogs` → **Stremio Addon** (também cobre add-ons HTTP do Nuvio, evitando motores duplicados!).
   - JSON contendo `pluginLists` (CloudStream `repo.json`) ou array de objetos com `internalName` + `.cs3` (`plugins.json`) → **CloudStream**.
   - JSON contendo `providers` / `plugins` com URLs `.js` (`scriptUrl` / `url`) → **Nuvio JS Plugin**.
   - Formato `index.pb` / `index.min.json` com `.apk` → **Aniyomi** (mantido intacto).
2. **Separação estrita de identidade (`sourceId`) e `ContentType`:**
   - Prefixos imutáveis para hash MD5 64-bit: `stremio:<addonId>`, `nuvio:<repoHash>:<pluginId>`, `cloudstream:<pkg>:<pluginName>`.
   - Zero colisão entre provedores homônimos em ecossistemas diferentes.
   - Conteúdo audiovisual permanece organizado em `ContentType.ANIME` (sem poluir a barra principal com novas abas obrigatórias).
3. **Isolamento e segurança:**
   - Instalação limpa continua **sem nenhum repositório pré-configurado**.
   - Nenhum plugin/add-on recebe tokens do Telegram, provedores de IA, trackers ou chaves privadas do Nox Sync.
   - Streams `infoHash` (torrent) são sinalizados de forma honesta como *não suportado nesta build sem cliente torrent* — nenhum download P2P oculto nem contorno de DRM.
   - Todos os textos da nova UX traduzidos nos **18 idiomas suportados**, incluindo Árabe RTL.

## 4. Integração com Ecossistema do Project Nox

- **Reaproveitamento de Stremio no Nuvio:** Nuvio consome nativamente o protocolo de add-ons HTTP do Stremio; portanto, **um único cliente (`StremioAddonClient`)** atende os dois casos sem duplicação.
- **Reaproveitamento de `QuickJs` no Android:** O Project Nox já inclui `app.cash.quickjs.QuickJs` para plugins JS de Light Novels (`NovelJsRuntime.kt`). O `NuvioJsRuntime` usa uma instância **completamente separada e restrita** do `QuickJs`, sem compartilhar estado global ou credenciais com Novels.
- **Player, Biblioteca, Histórico, Sync e Backup:** Fontes externas implementam o contrato padrão `AnimeHttpSource` (ou interface compatível), herdando automaticamente busca, catálogo, detalhes, episódios, faixas/legendas, player, downloads HTTP/HLS, histórico, categorias, favoritos, Discord RPC (com escudo NSFW), backup e Nox Sync (apenas referências de URL de repositório/add-on, nunca credenciais privadas).
- **CloudStream ↔ Aniyomi:** Referências comunitárias (ex.: `AniyomiCompat`) fazem a ponte *inversa* (rodar Aniyomi dentro do CloudStream). No Project Nox, construímos o adaptador **CloudStream → Nox** de forma modular e clean-room.

## 5. Riscos e Limitações Conhecidas

- Plugins CloudStream que invocam APIs exclusivas do Android UI/WebView (ex.: desafios Cloudflare interativos, dialogs próprios) ou assinaturas de versões futuras de `cloudstream3` retornarão erro descritivo isolado por plugin.
- Plugins Nuvio JS que dependem de módulos Node.js nativos (`fs`, `crypto`, `child_process`) ou APIs exclusivas de React Native/Hermes são rejeitados ou falham com erro explícito (sem conceder acesso a filesystem/processos).
- Add-ons Stremio com proteção DRM (Widevine/FairPlay) ou fluxos `infoHash` não são contornados.
- Testes automatizados desta etapa usam servidor HTTP mock local (sem conteúdo pirata/não autorizado) + verificação de manifesto público `manifest.json` quando acessível.
