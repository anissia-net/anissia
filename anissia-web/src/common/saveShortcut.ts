const scopeSelector = '[data-save-scope]';
const boundarySelector = `${scopeSelector}, dialog, [role="dialog"]`;
const surfaceScopes = new WeakMap<Element, Element>();

export const vSaveSurface = {
  mounted(surface: HTMLElement) {
    const scope = surface.closest(scopeSelector);
    if (scope) surfaceScopes.set(surface, scope);
  },
};

function findScope(event: KeyboardEvent) {
  for (const element of event.composedPath()) {
    if (!(element instanceof Element)) continue;
    if (element.matches(boundarySelector)) return element;
    const owner = surfaceScopes.get(element);
    if (owner) return owner;
  }
  if (event.target !== document.body && event.target !== document.documentElement) return;
  if (document.querySelector('dialog[open], [aria-modal="true"]')) return;
  const editors = document.querySelectorAll('[data-save-scope="page"]');
  if (editors.length === 1) return editors[0];
}

export function onSaveShortcut(event: KeyboardEvent) {
  if (event.defaultPrevented || event.shiftKey || event.altKey) return;
  const mac = /Mac|iPhone|iPad|iPod/.test(navigator.platform);
  if (mac ? !event.metaKey || event.ctrlKey : !event.ctrlKey || event.metaKey) return;
  const key = event.key.toLowerCase();
  if (key !== 's' && !(event.code === 'KeyS' && /^[^\x00-\x7f]$/u.test(key))) return;

  const scope = findScope(event);
  if (!scope?.matches(scopeSelector)) return;

  const button = Array.from(scope.querySelectorAll<HTMLElement>('[data-save-button]'))
    .find(button => button.closest(boundarySelector) === scope);
  if (!button) return;
  event.preventDefault();
  if (!event.repeat && !event.isComposing && !button.matches(':disabled') && !button.closest('[inert]')) button.click();
}
