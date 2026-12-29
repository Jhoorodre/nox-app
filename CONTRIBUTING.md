# Guia de Contribuição — Project Nox

Obrigado por querer ajudar no **Project Nox**! Este guia foi escrito de forma simples e direta para que qualquer pessoa — mesmo com pouca experiência no GitHub — consiga contribuir com segurança e sem atrapalhar o trabalho de outros colaboradores.

> Para reportar bugs do app, abra uma issue em [project-nox-app/issues](https://github.com/ProjectNox-org/project-nox-app/issues). Para pedidos ou problemas de extensões, use [project-nox-requests](https://github.com/ProjectNox-org/project-nox-requests).

---

## 1. Como as branches funcionam

| Branch | Para que serve |
| --- | --- |
| `main` | **Versão oficial e estável** usada pelos usuários finais. **Nunca envie PRs ou alterações direto para cá.** |
| `dev` | **Desenvolvimento integrado** da próxima versão (Android, Desktop Linux/Windows, Sync, Telegram, Streaming). |
| `feat/<nome>` | Novas funcionalidades (ex.: `feat/novo-filtro-feed`). |
| `fix/<nome>` | Correções de bugs (ex.: `fix/capa-lenta`). |
| `perf/<nome>` | Otimizações de desempenho (ex.: `perf/scroll-leitor`). |

Todo novo trabalho nasce a partir de `dev` e volta para `dev` por meio de um **Pull Request (PR)**.

---

## 2. Como baixar o repositório e ir para a branch `dev`

1. Se você não faz parte da organização, clique em **Fork** no topo da página do repositório no GitHub para criar sua cópia.
2. No terminal (Git Bash, PowerShell ou Linux), clone o projeto e entre na pasta:

```bash
git clone https://github.com/ProjectNox-org/project-nox-app.git
cd project-nox-app
```

*(Se você fez fork, troque `ProjectNox-org` pelo seu usuário do GitHub e depois adicione o repositório oficial como `upstream`:)*

```bash
git remote add upstream https://github.com/ProjectNox-org/project-nox-app.git
```

3. Mude para a branch `dev`:

```bash
git fetch origin
git checkout dev
git pull origin dev
```

---

## 3. Como criar sua própria branch

Nunca trabalhe diretamente na `dev` ou na `main`. Crie uma branch curta com o tipo da mudança:

```bash
git checkout dev
git pull origin dev
git checkout -b fix/minha-correcao
```

Use os prefixos:
- `feat/` para novidade
- `fix/` para correção de bug
- `perf/` para melhoria de desempenho

---

## 4. Como atualizar seu código local antes de editar (e evitar conflitos)

Antes de começar a programar — e antes de abrir seu PR — puxe as novidades mais recentes da `dev`:

```bash
# Se você clonou direto do repositório oficial:
git fetch origin
git checkout dev
git pull origin dev

# Se você usa um fork:
git fetch upstream
git checkout dev
git merge --ff-only upstream/dev
```

Depois, volte para a sua branch e traga as atualizações da `dev`:

```bash
git checkout fix/minha-correcao
git merge dev
```

*(Se o Git avisar sobre conflito em algum arquivo, abra o arquivo, resolva as marcações `<<<<<<<` / `=======` / `>>>>>>>`, salve e finalize com `git add` + `git commit`.)*

---

## 5. Como fazer commits organizados

1. Veja o que foi alterado:

```bash
git status
git diff
```

2. Adicione **somente** os arquivos da sua tarefa (evite `git add .` às cegas para não enviar arquivos temporários, logs ou credenciais):

```bash
git add caminho/do/arquivo1 caminho/do/arquivo2
```

3. Faça um commit com mensagem clara em português ou inglês:

```bash
git commit -m "fix(feed): corrigir ordenação das linhas da mesma fonte"
```

---

## 6. Como enviar suas alterações para o GitHub

```bash
git push -u origin fix/minha-correcao
```

**Regras importantes:**
- **Nunca** use `git push --force` ou `--force-with-lease`.
- **Nunca** envie chaves privadas (`.keystore`, `.jks`), tokens, arquivos `.env`, sessões (`.session`), bancos pessoais ou relatórios internos.

---

## 7. Como abrir um Pull Request para `dev`

1. Abra o repositório no GitHub: [ProjectNox-org/project-nox-app](https://github.com/ProjectNox-org/project-nox-app).
2. Clique em **Compare & pull request** na faixa amarela (ou vá em **Pull requests → New pull request**).
3. **Atenção:** no campo **base**, escolha **`dev`** (e **NÃO** `main`!).
4. No campo **compare**, escolha a sua branch (ex.: `fix/minha-correcao`).
5. Escreva de forma curta:
   - O que foi mudado e por quê.
   - Como você testou.
   - Prints ou logs, se ajudar.
6. Clique em **Create pull request**.
7. Aguarde a verificação automática (**Dev CI**) terminar verde. Se falhar, clique em **Details**, veja o erro, corrija na mesma branch e dê `git push` — o PR atualiza sozinho.

---

## 8. Como baixar APKs de testes (**Project Nox Dev**) pelo GitHub Actions

Sempre que mudanças relevantes entram na `dev` (ou em um PR para `dev`), o GitHub Actions roda os testes e gera os APKs de desenvolvimento automaticamente:

1. Acesse a aba **Actions** no GitHub: [Actions — Dev CI](https://github.com/ProjectNox-org/project-nox-app/actions/workflows/dev-ci.yml).
2. Clique na execução verde mais recente da branch `dev` (ou do seu PR).
3. Role a página até a seção **Artifacts**.
4. Clique em **`Project-Nox-Dev-Android-APKs`** para baixar o `.zip`.
5. Descompacte o `.zip`. Você encontrará:
   - `Project-Nox-Dev-...-universal.apk` (funciona em qualquer celular/emulador).
   - `Project-Nox-Dev-...-arm64-v8a.apk` (mais leve para celulares modernos).
   - `SHA256SUMS-android-dev.txt` (hashes para conferir integridade).

> **Instalação segura:** o **Project Nox Dev** usa `applicationId` separado (`org.projectnox.nox.dev`), assinatura própria de testes e atualizador oficial desativado. Você pode instalá-lo **ao lado** da versão estável sem perder seus dados!

*(Para compilar versões Desktop Linux ou Windows manualmente: abra a aba **Actions → Dev CI (Android & Desktop) → Run workflow**, escolha a branch `dev`, marque a opção desejada e clique em **Run workflow**.)*

---

## 9. Dicas rápidas para evitar conflitos

- Faça **PRs pequenos e focados** em um único assunto.
- **Avise** na issue/conversa antes de mexer em arquivos grandes (como `App.svelte` ou `FeedTab.kt`).
- Sempre atualize sua branch com a `dev` antes de abrir um PR.
- Não reformate arquivos inteiros que você não precisou alterar.
- Rode os testes antes de enviar quando possível:
  - Android: `./gradlew :core:common:testDebugUnitTest :domain:testDebugUnitTest :app:testDebugUnitTest`
  - Desktop: `npm --prefix desktop run build` e `cargo test --manifest-path desktop/Cargo.toml -p nox-core-domain`

---

## 10. Licenças e Forks

- Novas contribuições são licenciadas sob **`AGPL-3.0-only`** ([`LICENSE`](LICENSE)).
- Componentes upstream mantêm seus direitos autorais e licenças originais ([`LICENSE-APACHE`](LICENSE-APACHE), [`LICENSES/`](LICENSES/) e [`NOTICE`](NOTICE)). Nunca remova cabeçalhos de licença.
- Em forks distribuídos publicamente (conforme AGPLv3 §7(e) e Apache-2.0 §6): troque nome, marca, ícone e `applicationId` em [`app/build.gradle.kts`](app/build.gradle.kts), desative ou aponte o [verificador de atualizações](app/src/main/java/eu/kanade/tachiyomi/data/updater/AppUpdateChecker.kt) para o seu repositório e mantenha telemetria própria ou desativada (`Config.includeTelemetry = false`).
