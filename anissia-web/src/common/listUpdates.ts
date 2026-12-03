import {onScopeDispose} from 'vue';

export function createListUpdates<T>() {
  const listeners = new Set<(id: number, changes: Partial<T> | null) => void>();
  return {
    publish(id: number, changes: Partial<T> | null) {
      for (const listener of listeners) listener(id, changes);
    },
    subscribe(listener: (id: number, changes: Partial<T> | null) => void) {
      listeners.add(listener);
      onScopeDispose(() => listeners.delete(listener));
    },
  };
}
