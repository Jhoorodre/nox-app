export type FriendlyErrorKind = 'auth' | 'network' | 'challenge' | 'compat' | 'timeout' | 'unknown';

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
    .slice(0, 800);
}

export function toFriendlyError(err: unknown): FriendlyError {
  const raw = sanitizeTechnical(err instanceof Error ? err.message : String(err ?? ''));
  const low = raw.toLowerCase();

  if (
    low.includes('login') ||
    low.includes('senha') ||
    low.includes('password') ||
    low.includes('http 401') ||
    low.includes('unauthorized') ||
    low.includes('auth_or_challenge_required')
  ) {
    return {
      kind: 'auth',
      title: 'Autenticação necessária',
      message: 'Esta fonte exige login ou validação no navegador integrado antes de carregar este conteúdo.',
      technical: raw,
    };
  }

  if (low.includes('cloudflare') || low.includes('challenge') || low.includes('http 403') || low.includes('http 503')) {
    return {
      kind: 'challenge',
      title: 'Verificação da fonte necessária',
      message: 'A fonte bloqueou a requisição direta. Abra a WebView integrada para validar a sessão e tente novamente.',
      technical: raw,
    };
  }

  if (low.includes('timeout') || low.includes('timed out')) {
    return {
      kind: 'timeout',
      title: 'Tempo limite esgotado',
      message: 'A fonte demorou demais para responder. Verifique sua conexão ou tente novamente.',
      technical: raw,
    };
  }

  if (
    low.includes('unknownhost') ||
    low.includes('failed to connect') ||
    low.includes('connection reset') ||
    low.includes('network') ||
    low.includes('ssl') ||
    low.includes('eof')
  ) {
    return {
      kind: 'network',
      title: 'Fonte indisponível ou sem conexão',
      message: 'Não foi possível comunicar com o servidor da fonte agora. Tente novamente em instantes.',
      technical: raw,
    };
  }

  if (
    low.includes('verifyerror') ||
    low.includes('incompatibleclasschangeerror') ||
    low.includes('noclassdeffounderror') ||
    low.includes('nosuchmethoderror') ||
    low.includes('unsupported_api')
  ) {
    return {
      kind: 'compat',
      title: 'Incompatibilidade temporária da extensão',
      message: 'Esta extensão usa um recurso ainda não suportado no motor desktop. Consulte os detalhes técnicos para diagnóstico.',
      technical: raw,
    };
  }

  return {
    kind: 'unknown',
    title: 'Não foi possível concluir a ação',
    message: raw
      .replace(/^\[[A-Z_]+\]\s*/g, '')
      .replace(/^(java\.\S+Exception|IOException|IllegalStateException):\s*/i, '')
      .slice(0, 180) || 'Ocorreu um erro inesperado ao carregar os dados.',
    technical: raw,
  };
}
