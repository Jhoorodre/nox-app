export type FriendlyErrorKind =
  | 'compat'
  | 'conversion'
  | 'auth'
  | 'challenge'
  | 'http'
  | 'timeout'
  | 'network'
  | 'extension'
  | 'unknown';

export interface FriendlyError {
  kind: FriendlyErrorKind;
  title: string;
  message: string;
  technical: string;
}

export function sanitizeTechnical(raw: string): string {
  return String(raw || '')
    .replace(/cookie\s*[:=]\s*[^\s;]+/gi, 'cookie=[redacted]')
    .replace(/password\s*[:=]\s*[^\s;,]+/gi, 'password=[redacted]')
    .replace(/senha\s*[:=]\s*[^\s;,]+/gi, 'senha=[redacted]')
    .replace(/bearer\s+[a-z0-9._\-]+/gi, 'Bearer [redacted]')
    .replace(/token\s*[:=]\s*[^\s;,]+/gi, 'token=[redacted]')
    .replace(/api[_-]?hash\s*[:=]\s*[^\s;,]+/gi, 'api_hash=[redacted]')
    .slice(0, 1200);
}

export function toFriendlyError(err: unknown): FriendlyError {
  const raw = sanitizeTechnical(err instanceof Error ? err.message : String(err ?? ''));
  const low = raw.toLowerCase();

  // 1. Check JVM compatibility / missing class / bytecode errors FIRST (NEVER misclassify as network!).
  // E.g. `NoClassDefFoundError: eu/kanade/tachiyomi/network/RequestsKt` contains the word "network".
  if (
    low.includes('noclassdeffounderror') ||
    low.includes('classnotfoundexception') ||
    low.includes('verifyerror') ||
    low.includes('incompatibleclasschangeerror') ||
    low.includes('nosuchmethoderror') ||
    low.includes('abstractmethoderror') ||
    low.includes('nosuchfielderror') ||
    low.includes('classcastexception') ||
    low.includes('unsupported_api') ||
    low.includes('keiyoushi runtime')
  ) {
    const isMissingClass = low.includes('noclassdeffounderror') || low.includes('classnotfoundexception');
    return {
      kind: 'compat',
      title: isMissingClass
        ? 'Classe de compatibilidade ausente'
        : 'Incompatibilidade interna do motor desktop',
      message: isMissingClass
        ? 'A extensão solicitou uma API Android ainda ausente na ponte JVM do desktop.'
        : 'Esta extensão usa um padrão de bytecode ou recurso ainda incompatível com o motor desktop.',
      technical: raw,
    };
  }

  // 2. Check DEX conversion / sandbox errors
  if (
    low.includes('conversão appcontainer falhou') ||
    low.includes('readonlyfilesystemexception') ||
    low.includes('fail-closed') ||
    low.includes('bubblewrap') ||
    low.includes('appcontainer')
  ) {
    return {
      kind: 'conversion',
      title: 'Falha na conversão ou isolamento da extensão',
      message: 'Não foi possível converter ou isolar o pacote da extensão com segurança neste dispositivo.',
      technical: raw,
    };
  }

  // 3. Authentication required
  if (
    low.includes('login') ||
    low.includes('senha') ||
    low.includes('password') ||
    low.includes('http 401') ||
    low.includes('http error 401') ||
    low.includes('unauthorized') ||
    low.includes('auth_or_challenge_required')
  ) {
    return {
      kind: 'auth',
      title: 'Autenticação necessária',
      message: 'Esta fonte exige login ou validação nas configurações/WebView antes de carregar este conteúdo.',
      technical: raw,
    };
  }

  // 4. Interactive verification (Cloudflare / Turnstile / challenge)
  if (
    low.includes('cloudflare') ||
    low.includes('turnstile') ||
    low.includes('verificação interativa') ||
    low.includes('challenge') ||
    low.includes('captcha') ||
    low.includes('app isn\'t in the foreground') ||
    low.includes('verification required') ||
    low.includes('http 403') ||
    low.includes('http error 403') ||
    low.includes('http 503') ||
    low.includes('http error 503')
  ) {
    return {
      kind: 'challenge',
      title: 'Verificação interativa necessária',
      message: 'Este site pediu uma verificação de segurança. Clique em "Abrir WebView", conclua a verificação manualmente e recarregue.',
      technical: raw,
    };
  }

  // 5. Explicit HTTP status errors (4xx/5xx)
  const httpMatch = raw.match(/HTTP(?:\s+error)?\s+(\d{3})/i);
  if (httpMatch) {
    const code = Number(httpMatch[1]);
    return {
      kind: 'http',
      title: code >= 500 ? `Servidor indisponível (HTTP ${code})` : `Erro HTTP ${code}`,
      message: code >= 500
        ? 'O servidor externo da fonte retornou erro interno. Tente novamente mais tarde.'
        : 'A fonte recusou ou não encontrou o recurso solicitado.',
      technical: raw,
    };
  }

  // 6. Timeouts
  if (low.includes('timeout') || low.includes('timed out')) {
    return {
      kind: 'timeout',
      title: 'Tempo limite esgotado',
      message: 'A fonte demorou demais para responder. Verifique sua conexão ou tente novamente.',
      technical: raw,
    };
  }

  // 7. Genuine network / DNS / TLS errors
  if (
    low.includes('unknownhost') ||
    low.includes('name or service not known') ||
    low.includes('err_name_not_resolved') ||
    low.includes('failed to connect') ||
    low.includes('connection refused') ||
    low.includes('connection reset') ||
    low.includes('no route to host') ||
    low.includes('sslexception') ||
    low.includes('sslhandshake') ||
    low.includes('eofexception')
  ) {
    return {
      kind: 'network',
      title: 'Fonte indisponível ou sem conexão',
      message: 'Não foi possível comunicar com o servidor da fonte agora. Verifique sua internet ou tente novamente.',
      technical: raw,
    };
  }

  // 8. Generic extension runtime error
  if (low.includes('[bridge_error]') || low.includes('exception')) {
    return {
      kind: 'extension',
      title: 'Falha reportada pela extensão',
      message: raw
        .replace(/^\[[A-Z_]+\]\s*/g, '')
        .replace(/^(java\.\S+Exception|IOException|IllegalStateException):\s*/i, '')
        .slice(0, 200) || 'A extensão encontrou um erro ao processar esta solicitação.',
      technical: raw,
    };
  }

  return {
    kind: 'unknown',
    title: 'Não foi possível concluir a ação',
    message: raw.replace(/^\[[A-Z_]+\]\s*/g, '').slice(0, 200) || 'Ocorreu um erro inesperado ao carregar os dados.',
    technical: raw,
  };
}
