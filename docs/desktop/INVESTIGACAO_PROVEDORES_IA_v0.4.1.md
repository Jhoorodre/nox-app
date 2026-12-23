# Investigação Técnica — Expansão de Provedores de IA para Ultra OCR e Ultra Tradução (v0.4.1)

**Data:** 2026-12-22
**Escopo:** Ponto 6 do Segundo Adendo à Missão Multiplataforma (Android v0.4.1 + referência para Linux/Windows x86_64)
**Restrição de validação:** Nenhuma chave paga/pessoal foi consumida sem autorização do proprietário; integrações implementadas foram validadas por testes de contrato/mock HTTP local (`HttpServer`).

---

## 1. Auditoria dos Provedores já Existentes na v0.4.0

| Camada | Provedores já presentes na base v0.4.0 | Autenticação atual | Observações |
| --- | --- | --- | --- |
| **Ultra OCR (Local)** | `ML_KIT`, `PADDLE_OCR`, `AUTO_SMART`, `DBNET_HYBRID`, `MEGA_OCR` (PP-OCR v5 + RT-DETR) | Nenhuma (offline / gratuito) | Mantidos como padrão. |
| **Ultra OCR (LAN)** | `PC_SERVER` | URL/chave local opcional | Mantido intacto. |
| **Ultra OCR (Online API)** | `OCR_SPACE`, `GEMINI_VISION`, `GOOGLE_CLOUD_VISION`, `AZURE_AI_VISION`, `CUSTOM_VISION_API` | API Key | `CUSTOM_VISION_API` aceita qualquer endpoint compatível com OpenAI Chat Completions + imagem. |
| **Ultra Tradução (Local)** | `MLKIT` | Nenhuma (offline) | Mantido como fallback offline. |
| **Ultra Tradução (Híbrido gratuito)** | `MEGA` (padrão), `GOOGLE`, `MYMEMORY` | Nenhuma (e-mail opcional no MyMemory) | Mantidos como padrão. |
| **Ultra Tradução (Online API)** | `GEMINI`, `GROQ`, `GROK` (xAI), `DEEPL`, `AZURE_TRANSLATOR`, `DEEPSEEK`, `LIBRE_TRANSLATE`, `CUSTOM_OPENAI` | API Key (e URL em Libre/Custom) | `Grok` já aponta corretamente para `api.x.ai`. `OpenRouter` era apenas dica manual dentro de `CUSTOM_OPENAI`. |

---

## 2. Matriz Comparativa Completa (Seção 6.6)

> Classificações estritas: `VIÁVEL E RECOMENDADA`, `VIÁVEL, MAS SEM VANTAGEM RELEVANTE`, `INVIÁVEL OU NÃO AUTORIZADA`, `NÃO VALIDADA`.
> Custo por página/capítulo estimado para capítulo típico de 20 páginas (~600–900 palavras / ~1.500–2.500 tokens de texto; visão multimodal ~1.000–1.800 tokens de entrada/página). Valores referenciais de documentação pública; confirme na fatura do provedor.

| Provedor | Modelos Principais | OCR | Tradução | Imagens | Auth por Conta (OAuth) | Auth por API Key | Usa Assinatura Existente? | Grátis? | Custo aprox./página & cap. (20 pág.) | Limites / Latência | Qualidade OCR / Tradução PT-BR | Android + Desktop | Manutenção | Restrições Oficiais | Recomendação Final |
| --- | --- | :---: | :---: | :---: | :---: | :---: | :---: | :---: | --- | --- | --- | :---: | --- | --- | --- |
| **Ultra OCR + Ultra Tradução (v0.4.0)** | PP-OCR v5 + RT-DETR + ML Kit + Google/MyMemory | Sim (local) | Sim (híbrido) | Sim | Não aplicável | Não | Não aplicável | **Sim (100% gratuito)** | US$ 0 / US$ 0 | Sem custo; latência local 0,4–2,5 s/pág. (CPU/NPU) | Excelente geometria/balões; tradução boa com pós-edição PT-BR | Sim (desktop precisa runtime equivalente Marco 3) | Baixa | Nenhuma | **Manter como padrão gratuito/offline** |
| **OpenRouter** | Multi-provedor (`google/gemini-2.5-flash`, `openai/gpt-4.1-mini`, `anthropic/claude-3.5-haiku`, modelos `:free`) | **Sim (visão)** | **Sim** | **Sim** | **Sim (OAuth 2.0 PKCE `S256` oficial, gera chave `sk-or-v1-...` do usuário)** | **Sim** | Créditos OpenRouter da conta | **Sim** (há modelos `:free` com limite) | Variável; `gpt-4.1-mini` / `gemini-2.5-flash` ~US$ 0,0005–0,002/pág. (~US$ 0,01–0,04/cap.) | Conforme modelo selecionado; latência ~1–4 s/lote | Excelente (acesso unificado a dezenas de modelos) | **Sim** (Custom Tabs / loopback PKCE) | **Baixa** | PKCE `S256` obrigatório; nunca reutilizar chave de terceiros | **OCR + Tradução (OAuth PKCE + API Key): `VIÁVEL E RECOMENDADA` (IMPLEMENTADA)** |
| **OpenAI / ChatGPT** | `gpt-4.1-mini`, `gpt-4o-mini`, `gpt-4.1` | **Sim (visão)** | **Sim** | **Sim** | *Sign in with ChatGPT* (SIWC) exige aprovação/waitlist e `client_id` `oaiapp_` | **Sim** | **API Key: Não.** SIWC (`chatgpt.tokens.use.direct`): apenas para apps aprovados | Não (API exige créditos; só tier promocional raro) | `gpt-4.1-mini` texto: ~US$ 0,0004/pág. (<US$ 0,01/cap.); visão: ~US$ 0,001–0,003/pág. | Alto RPM pago; latência ~0,8–2,5 s | Muito boa OCR contextual; excelente PT-BR natural | **Sim** (API Key) | **Baixa** | SIWC proíbe pooling/rotação/roubo de senha; sem `client_id` oficial aprovado não pode expor login | **API Key (OCR + Tradução): `VIÁVEL E RECOMENDADA` (IMPLEMENTADA)**. **Login ChatGPT (SIWC): `NÃO VALIDADA`** (aguarda aprovação/waitlist OpenAI do proprietário) |
| **Anthropic / Claude** | `claude-3-5-haiku-latest`, `claude-sonnet-4-20250514` | Viável tecnicamente (visão) | **Sim** | Sim | **Não (proibido para terceiros)** | **Sim** | **Não** (Termos *"Native Apps Only"* bloqueiam OAuth Pro/Max em apps de terceiros) | Não (pay-as-you-go Console) | Haiku texto: ~US$ 0,0008/pág. (~US$ 0,016/cap.); Sonnet: ~US$ 0,005/pág. (~US$ 0,10/cap.) | Latência ~1–3 s | Tradução literária/diálogos PT-BR referência; OCR por coordenadas mais caro e menos preciso que PP-OCR/Gemini | **Sim** (API Key) | **Baixa** | Anthropic proíbe estritamente login Claude.ai/OAuth de assinatura em harnesses/apps externos | **Tradução via API Key: `VIÁVEL E RECOMENDADA` (IMPLEMENTADA)**. **OCR: `VIÁVEL, MAS SEM VANTAGEM RELEVANTE`**. **Login Claude Pro: `INVIÁVEL OU NÃO AUTORIZADA`** |
| **Google Gemini** | `gemini-2.5-flash`, `gemini-3.8-flash` | **Sim (já implementado)** | **Sim (já implementado)** | **Sim** | **Não** para assinatura consumer (Google separa AI Pro/One da API) | **Sim (já implementado)** | **Não** (AI Pro não concede franquia à API de desenvolvedor) | **Sim** (cota gratuita no AI Studio) | Flash texto/visão: US$ 0 no free tier; pago ~US$ 0,0003–0,001/pág. | Free tier tem RPM/RPD restrito; latência ~0,8–2,5 s | Ótima OCR + excelente PT-BR | **Sim** | Baixa (já existente) | Proibido simular/extrair sessão consumer web | **API Key: Já implementada e recomendada.** **Login Google AI Pro: `INVIÁVEL OU NÃO AUTORIZADA`** |
| **Google Antigravity** | Modelos internos do agente | Não (sem API externa) | Não (sem API externa) | Não | Não (sem OAuth público para terceiros) | Não | Não | Não aplicável | Não aplicável | Não aplicável | Não aplicável | Não | — | Plataforma first-party de desenvolvimento/agentes sem API pública de inferência para apps de terceiros | **`INVIÁVEL OU NÃO AUTORIZADA`** (descartada) |
| **DeepSeek** | `deepseek-chat` | Não (modelo texto) | **Sim (já implementado)** | Não | Não | **Sim (já implementado)** | Não | Não (pré-pago barato) | ~US$ 0,0002–0,0006/pág. (<US$ 0,012/cap.) | Latência ~1,2–3 s | Boa PT-BR, excelente CJK→PT | **Sim** | Baixa (já existente) | HTTP 402 sem saldo | **Tradução API Key: já implementada.** **OCR/OAuth: `INVIÁVEL OU NÃO AUTORIZADA`** |
| **xAI / Grok** | `grok-3-mini`, `grok-3` | Suporte limitado em visão | **Sim (já implementado)** | Parcial | Não | **Sim (já implementado)** | Não | Créditos/promoção pontual | ~US$ 0,0005–0,002/pág. | Latência ~1–3 s | Boa tradução contextual | **Sim** | Baixa (já existente) | Não confundir chave `xai-` com Groq `gsk_` | **Tradução API Key: já implementada.** **OCR: `VIÁVEL, MAS SEM VANTAGEM RELEVANTE`**. **OAuth: `INVIÁVEL OU NÃO AUTORIZADA`** |
| **OpenCode (Console / Zen)** | Gateway curado (`opencode.ai/zen/v1` / `/inference`) | Conforme modelo | Conforme modelo | Conforme modelo | Sem OAuth de assinatura consumer p/ apps terceiros | Sim (`OPENCODE_API_KEY`) | Não (plano *Go* é p/ coding agent; Console é pay-as-you-go) | Modelos `:free` rotativos | Variável por modelo upstream | Gateway externo | Depende do modelo escolhido | Via `Custom OpenAI` | Média (duplicaria OpenRouter) | URL/modelos do gateway evoluem rapidamente | **`VIÁVEL, MAS SEM VANTAGEM RELEVANTE`** — acessível hoje via `Custom OpenAI` com `https://opencode.ai/zen/v1/chat/completions` + `OPENCODE_API_KEY` |

---

## 3. Decisão de Implementação (v0.4.1)

Implementados somente os classificados como **`VIÁVEL E RECOMENDADA`** e ainda ausentes:

1. **OpenRouter (OCR + Tradução + Light Novels)**
   - Autenticação dupla oficial com **sessão compartilhada** entre OCR e Tradução:
     - **Conectar com OpenRouter (OAuth 2.0 PKCE `S256`)** — callback `nox://openrouter-callback`, troca em `POST https://openrouter.ai/api/v1/auth/keys`, armazenamento seguro local (`ApiSecretCipher` / preferências protegidas fora do Nox Sync).
     - **API Key manual** (`sk-or-v1-...`).
   - Ações: *Testar conexão*, *Trocar conta* e *Desconectar*.
   - Aviso explícito de privacidade/custos e envio opcional externo.

2. **OpenAI (OCR + Tradução + Light Novels) — somente API Key**
   - Chave compartilhada entre OCR e Tradução (`https://api.openai.com/v1/chat/completions`).
   - Modelos padrão recomendados: `gpt-4.1-mini` (equilíbrio custo/qualidade), `gpt-4o-mini`, `gpt-4.1`.
   - **Sem botão de login ChatGPT fictício** até que o proprietário possua aprovação formal / `client_id` `oaiapp_` do programa SIWC.

3. **Anthropic Claude (Tradução + Light Novels) — somente API Key**
   - Endpoint oficial `https://api.anthropic.com/v1/messages` (`x-api-key` + `anthropic-version: 2023-06-01`).
   - Modelos padrão recomendados: `claude-3-5-haiku-latest` (custo/velocidade), `claude-sonnet-4-20250514` (alta qualidade literária PT-BR).
   - **Sem login Claude Pro** em estrita conformidade com os Termos da Anthropic.

4. **Como usar OpenCode Console (Zen) sem duplicar provedor:**
   - Em *Configurações → Tradução → Custom OpenAI / Ollama*, configurar:
     - Endpoint: `https://opencode.ai/zen/v1/chat/completions`
     - API Key: sua `OPENCODE_API_KEY` do OpenCode Console
     - Modelo: ID exato listado em `https://opencode.ai/console/models`

---

## 4. Segurança e Privacidade
- Nenhum segredo embutido no APK ou binários desktop.
- Nenhuma captura de senha, cookie de navegador ou token de outros apps (CLI/IDE).
- Chaves e tokens OAuth OpenRouter ficam armazenados localmente por dispositivo e **excluídos** do Nox Sync.
- Nenhum conteúdo é enviado para provedores externos sem consentimento/seleção explícita do usuário.
- **Status de testes reais com APIs pagas:** `NÃO VALIDADO` (nenhuma chave paga autorizada fornecida). **Status de testes de contrato/protocolo (PKCE `S256`, troca de código, headers, parsing JSON, erro/desconexão) via servidor HTTP local:** validado em `AiProvidersAuthAndClientTest`.
