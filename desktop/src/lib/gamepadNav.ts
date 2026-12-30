// On-demand Gamepad spatial navigation + Big Picture TV mode helper.
// Runs ZERO rAF frames when no gamepad is connected and Big Picture mode is off.

export interface GamepadCallbacks {
  onBack?: () => void;
  onToggleBigPicture?: () => void;
  onSwitchTab?: (delta: -1 | 1) => void;
  onPlayerToggle?: () => void;
  onPlayerSeek?: (deltaSec: number) => void;
  isPlayerOpen?: () => boolean;
}

export function startGamepadNavigation(cbs: GamepadCallbacks): () => void {
  if (typeof window === 'undefined' || typeof navigator === 'undefined') {
    return () => {};
  }
  let rafId = 0;
  let stopped = false;
  let lastMoveMs = 0;
  const lastButtons = new Map<number, boolean[]>();

  function focusableElements(): HTMLElement[] {
    const sel = 'button:not(:disabled), [href], input:not(:disabled), select:not(:disabled), [tabindex]:not([tabindex="-1"])';
    return Array.from(document.querySelectorAll<HTMLElement>(sel)).filter((el) => {
      const r = el.getBoundingClientRect();
      return r.width > 4 && r.height > 4 && r.bottom > 0 && r.top < window.innerHeight;
    });
  }

  function moveFocus(dx: number, dy: number) {
    const list = focusableElements();
    if (list.length === 0) return;
    const cur = document.activeElement as HTMLElement | null;
    if (!cur || !list.includes(cur)) {
      list[0].focus({ preventScroll: false });
      return;
    }
    const cr = cur.getBoundingClientRect();
    const cx = cr.left + cr.width / 2;
    const cy = cr.top + cr.height / 2;
    let best: HTMLElement | null = null;
    let bestScore = Infinity;
    for (const el of list) {
      if (el === cur) continue;
      const r = el.getBoundingClientRect();
      const ex = r.left + r.width / 2;
      const ey = r.top + r.height / 2;
      const vx = ex - cx;
      const vy = ey - cy;
      if (dx > 0 && vx < 12) continue;
      if (dx < 0 && vx > -12) continue;
      if (dy > 0 && vy < 12) continue;
      if (dy < 0 && vy > -12) continue;
      const primary = dx !== 0 ? Math.abs(vx) : Math.abs(vy);
      const ortho = dx !== 0 ? Math.abs(vy) : Math.abs(vx);
      const score = primary + ortho * 2.2;
      if (score < bestScore) {
        bestScore = score;
        best = el;
      }
    }
    if (best) {
      best.focus({ preventScroll: false });
      best.scrollIntoView({ block: 'nearest', inline: 'nearest' });
    }
  }

  function hasGamepadConnected(): boolean {
    try {
      return (navigator.getGamepads?.() ?? []).some(Boolean);
    } catch {
      return false;
    }
  }

  function tick(now: number) {
    if (stopped) return;
    let pads: (Gamepad | null)[] = [];
    try {
      pads = navigator.getGamepads?.() ?? [];
    } catch {
      pads = [];
    }
    let anyActive = false;
    for (const pad of pads) {
      if (!pad) continue;
      anyActive = true;
      const prev = lastButtons.get(pad.index) ?? [];
      const justPressed = (idx: number) => Boolean(pad.buttons[idx]?.pressed && !prev[idx]);

      const axX = pad.axes[0] ?? 0;
      const axY = pad.axes[1] ?? 0;
      const up = pad.buttons[12]?.pressed || axY < -0.55;
      const down = pad.buttons[13]?.pressed || axY > 0.55;
      const left = pad.buttons[14]?.pressed || axX < -0.55;
      const right = pad.buttons[15]?.pressed || axX > 0.55;

      if ((up || down || left || right) && now - lastMoveMs > 180) {
        lastMoveMs = now;
        moveFocus(right ? 1 : left ? -1 : 0, down ? 1 : up ? -1 : 0);
      }
      if (justPressed(0)) {
        const active = document.activeElement as HTMLElement | null;
        active?.click?.();
      }
      if (justPressed(1)) cbs.onBack?.();
      if (justPressed(3)) cbs.onToggleBigPicture?.();
      if (justPressed(4)) {
        if (cbs.isPlayerOpen?.()) cbs.onPlayerSeek?.(-10);
        else cbs.onSwitchTab?.(-1);
      }
      if (justPressed(5)) {
        if (cbs.isPlayerOpen?.()) cbs.onPlayerSeek?.(10);
        else cbs.onSwitchTab?.(1);
      }
      if (justPressed(9)) cbs.onPlayerToggle?.();
      lastButtons.set(pad.index, pad.buttons.map((b) => Boolean(b.pressed)));
    }
    if (anyActive) {
      rafId = requestAnimationFrame(tick);
    } else {
      rafId = 0;
    }
  }

  function ensureRunning() {
    if (!stopped && !rafId && hasGamepadConnected()) {
      rafId = requestAnimationFrame(tick);
    }
  }

  const onConn = () => ensureRunning();
  const onDisconn = () => {
    if (!hasGamepadConnected() && rafId) {
      cancelAnimationFrame(rafId);
      rafId = 0;
    }
  };
  window.addEventListener('gamepadconnected', onConn);
  window.addEventListener('gamepaddisconnected', onDisconn);
  ensureRunning();

  return () => {
    stopped = true;
    if (rafId) cancelAnimationFrame(rafId);
    window.removeEventListener('gamepadconnected', onConn);
    window.removeEventListener('gamepaddisconnected', onDisconn);
  };
}
