import {ref} from 'vue';
import type {Router} from 'vue-router';

const SELECTOR = '.as-box, .as-card, .as-table, .as-post, .as-header-bar, .as-menu-panel, .as-glass';

function followPointer() {
  let target: Element | null = null;
  let x = 0;
  let y = 0;
  let frame = 0;

  const paint = () => {
    frame = 0;
    const el = target?.closest?.(SELECTOR) as HTMLElement | null;
    if (!el) return;
    const rect = el.getBoundingClientRect();
    el.style.setProperty('--edge-mx', `${x - rect.left}px`);
    el.style.setProperty('--edge-my', `${y - rect.top}px`);
  };

  document.addEventListener('pointermove', e => {
    target = e.target as Element | null;
    x = e.clientX;
    y = e.clientY;
    if (target && !frame) frame = requestAnimationFrame(paint);
  }, {passive: true});
}

const TILT_RANGE = 12;
const HOLD_MS = 4000;
const DEAD_ZONE = .25 / TILT_RANGE;
const MOVE = 1.5;
const IDLE_MS = 3000;
const DEEP_MS = 20000;
const PROBE_MS = 600;
const GRACE_MS = 10000;
const LOW_BATTERY = .2;
const FAST_HZ = 30;
const SLOW_HZ = 10;
const FRAME_MS = 1000 / 60;
const FOLLOW_MS = 40;

const clamp = (v: number, min: number, max: number) => Math.min(max, Math.max(min, v));
const step = (v: number) => Math.round(v * 2) / 2;
const deg = (rad: number) => rad * 180 / Math.PI;

interface TiltSource {
  start(fn: (beta: number, gamma: number) => void, slow?: boolean): void;
  stop(): void;
}

function orientationSource(): TiltSource {
  let handler: ((e: DeviceOrientationEvent) => void) | undefined;
  const stop = () => {
    if (handler) removeEventListener('deviceorientation', handler);
    handler = undefined;
  };
  return {
    start(fn) {
      stop();
      handler = e => {
        if (e.beta != null && e.gamma != null) fn(e.beta, e.gamma);
      };
      addEventListener('deviceorientation', handler);
    },
    stop,
  };
}

function gravitySource(fallback: TiltSource): TiltSource {
  const Gravity = (window as any).GravitySensor;
  if (!Gravity) return fallback;
  const sensors = new Map<number, any>();
  let fn: ((beta: number, gamma: number) => void) | undefined;
  let current: any;
  let failed = false;

  const create = (hz: number) => {
    let sensor = sensors.get(hz);
    if (sensor) return sensor;
    sensor = new Gravity({frequency: hz});
    sensor.addEventListener('reading', () => {
      const {x, y, z} = sensor;
      if (x == null || !fn || current != sensor) return;
      const s = z < 0 ? -1 : 1;
      fn(deg(Math.atan2(y, s * Math.hypot(x, z))), deg(Math.atan2(-x * s, z * s)));
    });
    sensor.addEventListener('error', () => {
      failed = true;
      sensor.stop();
      current = undefined;
      if (fn) fallback.start(fn);
    });
    sensors.set(hz, sensor);
    return sensor;
  };

  try {
    create(FAST_HZ);
  } catch {
    return fallback;
  }
  return {
    start(f, slow) {
      fn = f;
      if (!failed) {
        try {
          const next = create(slow ? SLOW_HZ : FAST_HZ);
          if (current != next) current?.stop();
          current = next;
          current.start();
          return;
        } catch {
          failed = true;
        }
      }
      fallback.start(f);
    },
    stop() {
      fn = undefined;
      current?.stop();
      current = undefined;
      fallback.stop();
    },
  };
}

let enterPage = () => {};

export const gyroAsk = ref(false);
let askGyro = () => {};
export function allowGyro() {
  askGyro();
}

function followMotion() {
  const root = document.documentElement;
  root.classList.add('as-edge-scroll');

  const Orientation = (window as any).DeviceOrientationEvent;
  const useGyro = (!!Orientation || 'GravitySensor' in window) && !matchMedia('(prefers-reduced-motion: reduce)').matches;
  const source = gravitySource(orientationSource());
  let lowBattery = false;

  const visible = new Set<HTMLElement>();
  const observed = new Set<HTMLElement>();
  const active = () => !document.hidden && visible.size > 0;

  let tiltX = 0;
  let tiltY = 0;
  let curX = 0;
  let curY = 0;
  let frame = 0;
  let last = 0;
  let deg = '';
  let mx = '';
  let my = '';

  const put = (el: HTMLElement) => {
    if (!deg) return;
    el.style.setProperty('--edge-deg', deg);
    el.style.setProperty('--edge-mx', mx);
    el.style.setProperty('--edge-my', my);
  };

  const request = () => {
    if (!frame && active()) frame = requestAnimationFrame(paint);
  };

  function paint(now: number) {
    frame = 0;
    const dt = now - last;
    if (dt < FRAME_MS - 2) return request();
    last = now;

    const k = 1 - Math.exp(-Math.min(dt, 100) / FOLLOW_MS);
    curX = Math.abs(tiltX - curX) < .002 ? tiltX : curX + (tiltX - curX) * k;
    curY = Math.abs(tiltY - curY) < .002 ? tiltY : curY + (tiltY - curY) * k;

    const max = root.scrollHeight - innerHeight;
    const depth = max > 0 ? clamp(scrollY / max, 0, 1) : 0;
    const angle = `${step(155 + curX * 60 + (depth - .5) * 20)}deg`;
    const x = `${step(50 + 75 * curX)}%`;
    const y = `${step(50 + 90 * curY)}%`;
    if (angle != deg || x != mx || y != my) {
      deg = angle;
      mx = x;
      my = y;
      visible.forEach(put);
    }

    if (curX != tiltX || curY != tiltY) request();
  }

  const toScreen = (beta: number, gamma: number): [number, number] => {
    const angle = screen.orientation?.angle ?? 0;
    return [
      angle == 90 ? beta : angle == 270 ? -beta : gamma,
      angle == 90 ? -gamma : angle == 270 ? gamma : beta,
    ];
  };

  let mode: 'off' | 'run' | 'still' | 'deep' = 'off';
  let hold = NaN;
  let lastReading = 0;
  let anchorX = 0;
  let anchorY = 0;
  let stillSince = 0;
  let graceUntil = Infinity;
  let probeTimer: ReturnType<typeof setTimeout> | undefined;

  const moved = (x: number, y: number) => Math.abs(x - anchorX) > MOVE || Math.abs(y - anchorY) > MOVE;

  const onReading = (beta: number, gamma: number) => {
    if (gyroAsk.value) gyroAsk.value = false;
    const now = performance.now();
    const [x, y] = toScreen(beta, gamma);
    if (moved(x, y)) {
      anchorX = x;
      anchorY = y;
      stillSince = now;
      if (mode != 'run') run();
    } else if (mode == 'still') {
      if (now - stillSince > DEEP_MS) deep();
      return;
    }

    hold = isNaN(hold) ? y : hold + (y - hold) * (1 - Math.exp(-Math.min(now - lastReading, 200) / HOLD_MS));
    lastReading = now;
    const tx = clamp(x / TILT_RANGE, -1, 1);
    const ty = clamp((y - hold) / TILT_RANGE, -1, 1);
    if (Math.abs(tx - tiltX) > DEAD_ZONE || Math.abs(ty - tiltY) > DEAD_ZONE) {
      tiltX = tx;
      tiltY = ty;
      request();
    }
    if (now - stillSince > IDLE_MS && now > graceUntil) still();
  };

  const onProbe = (beta: number, gamma: number) => {
    source.stop();
    clearTimeout(probeTimer);
    if (moved(...toScreen(beta, gamma))) run(); else probe();
  };

  function probe() {
    probeTimer = setTimeout(() => {
      source.start(onProbe, true);
      probeTimer = setTimeout(() => {
        source.stop();
        probe();
      }, 1000);
    }, PROBE_MS);
  }

  function halt() {
    source.stop();
    clearTimeout(probeTimer);
  }

  function run() {
    halt();
    mode = 'run';
    stillSince = lastReading = performance.now();
    source.start(onReading);
  }

  function still() {
    mode = 'still';
    source.start(onReading, true);
  }

  function deep() {
    halt();
    mode = 'deep';
    probe();
  }

  const sync = () => {
    const allowed = useGyro && !lowBattery;
    if (!allowed) tiltX = tiltY = 0;
    if (!allowed || !active()) {
      if (mode != 'off') halt();
      mode = 'off';
    } else if (mode == 'off') {
      run();
    }
  };

  const wake = () => {
    if (mode == 'still' || mode == 'deep') run();
  };

  const grace = () => {
    graceUntil = performance.now() + GRACE_MS;
    wake();
  };
  enterPage = grace;

  if (useGyro) {
    if (typeof Orientation?.requestPermission === 'function') {
      const answer = (state: string) => {
        gyroAsk.value = false;
        if (state == 'granted') {
          grace();
          if (mode != 'off') run();
        }
      };
      Orientation.requestPermission().then(answer).catch(() => gyroAsk.value = true);
      askGyro = () => Orientation.requestPermission().then(answer).catch(() => {});
    }
    addEventListener('touchstart', wake, {passive: true});
    screen.orientation?.addEventListener('change', () => {
      hold = NaN;
      wake();
    });
    if (document.readyState == 'complete') grace(); else addEventListener('load', grace, {once: true});

    (navigator as any).getBattery?.().then((battery: any) => {
      const check = () => {
        lowBattery = !battery.charging && battery.level <= LOW_BATTERY;
        sync();
        request();
      };
      battery.addEventListener('levelchange', check);
      battery.addEventListener('chargingchange', check);
      check();
    }).catch(() => {});
  }

  const io = new IntersectionObserver(entries => {
    for (const entry of entries) {
      const el = entry.target as HTMLElement;
      if (entry.isIntersecting) {
        visible.add(el);
        put(el);
      } else {
        visible.delete(el);
      }
    }
    sync();
    request();
  }, {rootMargin: '25% 0px'});

  const adopt = (el: HTMLElement) => {
    if (observed.has(el)) return;
    observed.add(el);
    io.observe(el);
    put(el);
  };
  const adoptIn = (node: Node) => {
    if (!(node instanceof HTMLElement)) return;
    if (node.matches(SELECTOR)) adopt(node);
    node.querySelectorAll<HTMLElement>(SELECTOR).forEach(adopt);
  };

  let sweepTimer: ReturnType<typeof setTimeout> | undefined;
  const sweep = () => {
    sweepTimer = undefined;
    for (const el of observed) {
      if (el.isConnected) continue;
      io.unobserve(el);
      observed.delete(el);
      visible.delete(el);
    }
    sync();
  };

  addEventListener('scroll', () => {
    wake();
    request();
  }, {passive: true});
  addEventListener('resize', request, {passive: true});
  document.addEventListener('visibilitychange', () => {
    if (!document.hidden && useGyro) grace();
    sync();
    request();
  });
  new MutationObserver(records => {
    let removed = false;
    for (const record of records) {
      record.addedNodes.forEach(adoptIn);
      for (const node of record.removedNodes) {
        if (node.nodeType == Node.ELEMENT_NODE) removed = true;
      }
    }
    if (removed) sweepTimer ??= setTimeout(sweep, 300);
  }).observe(document.body, {childList: true, subtree: true});
  adoptIn(document.body);
}

export function installEdgeLight(router: Router) {
  if (matchMedia('(hover: hover)').matches) {
    followPointer();
  } else {
    followMotion();
    router.afterEach(() => enterPage());
  }
}
