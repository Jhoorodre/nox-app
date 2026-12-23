# ADR-0001 — Arquitetura Desktop (Marco 1: Prova Vertical)

- **Status:** Aceito e validado no Marco 1 para **Linux x86_64** (aguardando revisão do proprietário); **Windows x86_64 = NÃO VALIDADO**
- **Data:** 2026-12-22
- **Baseline Android:** Project Nox `v0.4.0` (`d59465d1c20e190fd14b1645fe3343f1774eb46a`, `versionCode 29`)
- **Referências consultadas:**
  - Tauri v2 Architecture: `https://v2.tauri.app/concept/architecture/`
  - Suwayomi-Server (referência arquitetural de compatibilidade mangá, licença `MPL-2.0`): `$NOX_WORKSPACE/downloads/suwayomi/Suwayomi-Server-v2.4.2373.jar`
  - Issue de origem (somente leitura): `https://github.com/ProjectNox-org/project-nox-app/issues/89`

## 1. Decisão

Adotar **Rust estável + Tauri v2** com interface **Svelte + TypeScript** empacotada como assets estáticos locais (sem dev server em produção), acoplada a um **processo auxiliar JVM reduzido (`jlink`)** iniciado sob demanda exclusivamente para compatibilidade com extensões Android (`.apk`).

> **Nota de transparência arquitetural:** O executável principal e os serviços de núcleo (rede, SQLite, sandbox, ciclo de vida, futuro Sync e atualização) são nativos em Rust, enquanto a **interface gráfica é renderizada pela WebView do sistema operacional** (`WebKitGTK 4.1` no Linux, `WebView2` no Windows). Não descrevemos a UI como "100% Rust".

## 2. Componentes do Marco 1

1. **Núcleo Rust (`desktop/src-tauri/`):**
   - `repo.rs`: parser de `index.min.json` (+ `repo.json` irmão) e `index.pb` (GZIP `0x1f 0x8b` + Protobuf `NetworkExtensionStore` via `prost`), limite de 25 MiB contra bomb/exaustão, rejeição explícita de HTML/XML (`<`), URLs inválidas (apenas `https://`, mais `http://127.0.0.1`/`localhost` em testes locais).
   - `db.rs`: SQLite embutido (`rusqlite` `bundled`) em `$XDG_DATA_HOME/project-nox-desktop/nox_desktop.db` para repositórios e extensões instaladas (persistência entre reinícios).
   - `sandbox.rs`: isolamento de processo no nível do SO **fail-closed**. No Linux usa `bubblewrap` (`bwrap`) com `--unshare-pid --unshare-ipc --unshare-uts --die-with-parent --new-session --cap-drop ALL`, `--unshare-net` na conversão DEX→JAR, `--ro-bind` mínimo de sistema/JRE/bridge/extensão e `--bind` R/W exclusivo no diretório da origem de confiança (`sandbox/<origin_hash>/`). Se `bwrap` estiver indisponível ou falhar, **bloqueia a execução de APKs externos**. No Windows permanece fail-closed até implementação e validação em VM Windows com Job Objects + AppContainer.
   - `bridge.rs`: gerenciamento de workers JVM por origem de confiança via pipes `stdin`/`stdout` (JSON-RPC linha-a-linha, **sem servidor HTTP de controle na LAN**), inicialização sob demanda, timeout por operação, expiração por ociosidade (120 s), detecção de queda (`EOF`/exit inesperado) com recuperação limpa e encerramento supervisionado no `Exit`/`ExitRequested`.
2. **Bridge JVM + Conversor (`desktop/jvm-bridge/`):**
   - Uber-JAR Java 21 (`nox-ext-bridge.jar`) + runtime mínimo gerado via `jlink`.
   - Conversão offline de `.apk` (suporte a multidex `classes*.dex`) usando **`de.femtopedia.dex2jar:dex-translator:2.4.39`** (Apache-2.0, mesma família adotada pelo Suwayomi) e parser interno de `AndroidManifest.xml` binário (AXML), sem depender de `aapt2` em runtime.
   - Reparo ASM pós-conversão em `ApkConverter.kt` para artefatos de inlining do R8 + `dex2jar`: (a) `NEW java/lang/Object` + `Object.<init>()V` reescritos para a classe concreta com síntese de `<init>()V`; (b) `NEW java/lang/Enum` em `<clinit>` de subclasses enum com síntese de `<init>(String,int)V`; (c) `NEW ContinuationImpl` com síntese de `<init>(Continuation)V`; e (d) `NEW <AbstractSuper>` em inicializadores estáticos/instância com síntese de construtor encaminhador `<init>(args)V`. Inclui recálculo de frames `StackMapTable` usando a própria hierarquia DEX (`fallbacks=0` em `MangaDex`, `MangaPlus` e `xkcd`).
   - **Verificação estrita de bytecode JVM (resolvido definitivamente):** A flag provisória `-XX:+UnlockDiagnosticVMOptions -XX:-BytecodeVerificationRemote` foi **100% eliminada** de `desktop/src-tauri/src/sandbox.rs`. A causa raiz era que `ApkConverter.kt:recomputeFramesWithDexHierarchy` passava `ClassReader` para `ClassWriter(cr, COMPUTE_FRAMES or COMPUTE_MAXS)`, disparando a otimização de cópia bruta do ASM que preservava `StackMapTable` inválidos do `dex2jar`. Com `ClassWriter(COMPUTE_FRAMES or COMPUTE_MAXS)` (sem `cr`), reparo generalizado de construtores R8 (supers abstratos, host/library e concretos) e inserção de `checkcast` estrito via `asm-analysis:9.11.1`, **3/3 APKs reais (`MangaDex v1.6.7`, `MangaPlus v1.6.71` e `xkcd v1.6.3`)** passam com verificação estrita padrão do JDK 21 dentro do sandbox `bubblewrap` (`--unshare-pid --unshare-ipc --unshare-uts --cap-drop ALL --new-session`, sem acesso a `$HOME`).
   - Shims limpos da API Tachiyomi/Mihon (`Source`, `CatalogueSource`, `SourceFactory`, `ConfigurableSource`, `HttpSource`, `ParsedHttpSource`, `SManga`, `SChapter`, `Page`, `MangasPage`, `Filter`, `FilterList`, `HttpException` preservando `getCode(): Int` para #78, cálculo exato MD5 64-bit de `HttpSource.id`) e APIs `android.*` mínimas (`Context`, `Application`, `SharedPreferences` persistido em JSON na sandbox, `Uri`, `Base64`, `Log`, `TextUtils`, `Html`, `Build`, `Handler`, `Looper`, `SystemClock`, `CookieManager`, `org.json`).
   - ClassLoader (`URLClassLoader`) separa classes entre extensões, mas **não substitui sandbox de SO** — o isolamento real vem do `bwrap`.
3. **Frontend Svelte + TypeScript (`desktop/src/`):**
   - Paleta **Obsidian Purple / Preto Profundo `#000000` / acento `#FACC15`**.
   - Capabilities restritas à janela local; nenhum conteúdo remoto recebe comandos IPC privilegiados do Tauri.
   - Imagens das páginas servidas via IPC binário local do Tauri (sem expor servidor HTTP na LAN).

## 3. Alternativas Descartadas

| Alternativa | Motivo da rejeição |
|---|---|
| **Compose Multiplatform Desktop** | Aumenta footprint JVM na camada de UI e exigiria reescrever a UI do zero em Compose Desktop sem reaproveitar a camada Web/Svelte planejada para futura versão Web (Pilar 05). |
| **Electron** | Embute Chromium inteiro (+150–250 MB de disco e alto RSS em idle), indo contra o objetivo de leveza desktop. |
| **Waydroid / Emulador / BlueStacks** | Proibido pela arquitetura (Seção 3.2): exige setup pesado do usuário final e não entrega experiência desktop nativa. |
| **Servidor HTTP local de controle (estilo Suwayomi)** | Aumenta superfície de ataque na LAN e complica isolamento por origem; IPC por pipes herdados elimina portas abertas. |
| **Apenas `URLClassLoader` sem sandbox de SO** | Não impede leitura de `$HOME`, tokens ou execução de processos filhos por código de extensão não confiável. |

## 4. Versões e Licenças (Inventário Inicial)

| Componente | Versão | Licença | Papel |
|---|---|---|---|
| Rust / Cargo | `1.100.1` (Arch host) | MIT / Apache-2.0 | Núcleo nativo |
| Tauri | `2.x` | MIT / Apache-2.0 | Shell desktop + IPC + WebView |
| Svelte + Vite + TypeScript | `5.x` / `6.x` / `5.x` | MIT / Apache-2.0 | UI local |
| SQLite (`rusqlite` bundled) | `3.x` | Public Domain | Persistência local |
| `prost` / `flate2` / `reqwest` (`rustls-tls`) | crates.io pinned em `Cargo.lock` | Apache-2.0 / MIT | Protobuf, GZIP, HTTPS |
| OpenJDK (`jlink` runtime) | `21.0.13.1` | GPLv2 + Classpath Exception | Runtime JVM mínimo para extensões |
| `de.femtopedia.dex2jar:dex-translator` | `2.4.39` | Apache-2.0 | Conversão DEX → JVM bytecode |
| `okhttp3` (`jvm`/`brotli`/`zstd`) | `5.4.0` | Apache-2.0 | Cliente HTTP das extensões |
| `jsoup` | `1.18.3` | MIT | Parser HTML das extensões |
| `rxjava` | `1.3.8` | Apache-2.0 | Compatibilidade RxJava 1.x legada |
| `kotlin` / `kotlinx-coroutines` / `kotlinx-serialization` (`json`, `json-okio`, `protobuf`) / `gson` | `2.4.0` / `1.10.2` / `1.11.0` / `2.11.0` | Apache-2.0 | Runtime extensões Kotlin |
| `bubblewrap` (`bwrap`) | sistema Linux | LGPL-2.0+ | Sandbox por origem (Linux) |
| Suwayomi-Server (somente referência) | `v2.4.2373` | MPL-2.0 | Referência de contratos de compatibilidade (sem cópia de código) |

## 5. Riscos e Pontos de Incompatibilidade Conhecidos

- **APIs Android ausentes:** extensões que dependam de `android.webkit.WebView` (Cloudflare interativo, login em WebView), serviços GMS/SafetyNet ou `android.graphics.*` complexos falharão explicitamente com `UnsupportedDesktopApiException` até que o suporte WebView desktop (Marco 3) seja conectado.
- **Bibliotecas JNI nativas (`.so` ARM/Android):** não carregáveis em JVM x86_64 desktop; bloqueadas e reportadas como incompatíveis.
- **Anime e Light Novels (classificação separada):** o sucesso em extensões de **mangá** no Marco 1 **não comprova** compatibilidade de **anime** (`NetworkAniyomiExtensionStore`, `AnimeHttpSource`, extractors, player libmpv/FFmpeg) nem de **novels** (`NetworkNovelCatalog`, plugins JS LNReader, leitor EPUB/semântico). Ambos permanecem classificados como riscos dedicados a validar no **Marco 3**.
- **`glibc` e empacotamento AppImage (Arch Linux):** o host usa Arch rolling (`glibc` recente). Para o Marco 1 a VM limpa também usa Arch Cloud oficial; no Marco 4, se for necessário suportar distros antigas (Ubuntu 22.04/Debian 12), compilar o AppImage final em container/base LTS mais antiga.
- **WebKitGTK em vídeo virtual (`virtio` headless sem DRI3):** avisos `MESA-EGL: DRI3 error` / `failed to open /dev/dri/card0: Permission denied` ocorreram sob `Xvfb`. A execução com `WEBKIT_DISABLE_DMABUF_RENDERER=1` renderizou de forma limpa e estável no `Xvfb :99` + `openbox`.
- **Achados menores da prova vertical M1 (a resolver no Marco 3):**
  1. **Capas via hotlink (`uploads.mangadex.org`):** na UI de Busca/Detalhes da prova M1, `<img>` apontou direto para a URL externa sem cabeçalhos `Referer` da extensão, exibindo placeholder `[?]`; páginas do Leitor já passam pelo IPC `fetch_image` (com `imageRequest` da extensão). Estender o proxy IPC/cache local para capas no Marco 3.
  2. **Codificação de caracteres não-ASCII na saída da ponte JVM:** caracteres japoneses/aspas tipográficas apareceram como `?` (`Kaedehara Kouta (?????)`, `?Hero?`). Passar `LANG=C.UTF-8` e `-Dfile.encoding=UTF-8` ao worker `bwrap` e validar fontes CJK no ambiente Linux no Marco 3.
  3. **Extensões que exigem mais stubs (`MangaPlus`, `xkcd`):** `MangaPlus v1.6.71` avançou até `FunctionReferenceImpl`/`Function1` (inlining de method ref do R8), e `xkcd v1.6.3` exigiu `android/graphics/Paint` no modo estrito; `MangaDex v1.6.7` completou 100% do fluxo real dentro do `bwrap`.
  4. **Ícone `.DirIcon` do AppImage:** `appimagetool` emitiu aviso de que `.DirIcon` está em SVG (trocar por PNG `256x256` no Marco 4).
- **Windows x64:** **NÃO VALIDADO** no Marco 1 por ausência de imagem/VM Windows x64 legítima ou executor Windows autorizado no ambiente local.

## 6. Módulos `jlink` e Custos Medidos (VM Arch Linux limpa `mediano`: 4 vCPUs, 8 GiB, `Xvfb :99`)

- **Módulos `jlink`:** `java.base,java.compiler,java.instrument,java.sql,jdk.unsupported,jdk.crypto.ec,jdk.zipfs` (nota: `jdk.unsupported` aparece duplicado em `jre-modules.txt`, inofensivo ao `jlink`; limpar no Marco 3).
- **Tamanho do JRE reduzido (descompactado):** `44 MB`
- **Tamanho do `nox-ext-bridge.jar`:** `11.079.855 bytes` (`11 MB`)
- **Tamanho do binário nativo Rust (`release`):** `18.798.128 bytes` (`18 MB`)
- **Tamanho do AppImage de prova (`zstd` squashfs):** `41.949.688 bytes` (`41 MB`, SHA-256 `c095bf055fe791733ddde26dd14d7cb0e0a2bf4c30136b5fcd02140d34b6a181`)
- **Startup (5 execuções, `DISPLAY=:99 WEBKIT_DISABLE_DMABUF_RENDERER=1`):**
  - **Frio (Run 1):** `115,5 ms`
  - **Quente (Runs 2–5):** `115,3 ms`, `113,8 ms`, `114,7 ms`, `119,0 ms` → **mediana `115,0 ms`**
- **Memória da árvore completa (`/proc/<pid>/smaps_rollup`, PSS e RSS separados):**
  - **Ocioso sem JVM (mediana de 5 runs):** `RSS = 366,7 MB` | **`PSS = 238,9 MB`** (`CPU ociosa mediana = 0,0%`; runs: `0,0%`, `0,0%`, `0,67%`, `0,0%`, `0,0%`)
  - **Com worker JVM `bwrap` ativo (pós-instalação MangaDex):** `RSS = 445,3 MB` | **`PSS = 310,0 MB`** (`project-nox-desktop`: `146,0/89,2 MB`; `bwrap`: `3,4/0,3 MB`; `java`: `66,0/62,2 MB`; `WebKitWebProcess`: `162,4/120,8 MB`; `WebKitNetworkProcess`: `67,5/37,5 MB`)
  - **Com Leitor renderizando Páginas 1 e 2 (`3,0 MB` JPEG):** `RSS = 645,2 MB` | **`PSS = 506,1 MB`** (`project-nox-desktop`: `155,0/97,5 MB`; `bwrap`: `3,4/0,3 MB`; `java`: `163,5/159,7 MB`; `WebKitWebProcess`: `238,6/196,1 MB`; `WebKitNetworkProcess`: `84,6/52,4 MB`)
  - **Referência Android v0.4.0+Adendo (emulador x86_64 API 35, `dumpsys meminfo`):** `TOTAL PSS = 320.217 KB (~312,7 MB)` | `TOTAL RSS = 465.732 KB (~454,8 MB)` *(observação: ambientes/SOs distintos — comparação meramente contextual, sem transplante de performance)*.
- **Latência até 1ª página (`bwrap` + carga ext + busca + detalhes + capítulos + page_list + download JPEG 1,0 MB):** `3.575,6 ms`
- **Encerramento limpo (órfãos):** `0` processos órfãos no convidado (`ZERO_ORPHANS_OK` / `ZERO_ORPHANS_FINAL` / `ZERO_ORPHANS_READER_OK` / `ZERO_ORPHANS_P2_OK`) e `0` processos QEMU/emulator no host.
