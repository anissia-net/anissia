export function whenIdle(fn: () => void) {
  if ('requestIdleCallback' in window) {
    requestIdleCallback(() => fn(), {timeout: 3000});
  } else {
    setTimeout(fn, 1500);
  }
}
