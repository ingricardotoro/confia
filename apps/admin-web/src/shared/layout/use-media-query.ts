import { useSyncExternalStore } from "react";

/**
 * Whether `query` matches now, and again when it changes. Without `matchMedia` (a test environment, an old browser) it
 * answers `fallback`, which is the wide layout: the presentation then draws one layout and never both.
 */
export function useMediaQuery(query: string, fallback = true): boolean {
  const subscribe = (notify: () => void): (() => void) => {
    if (typeof window.matchMedia !== "function") return () => undefined;
    const list = window.matchMedia(query);
    list.addEventListener("change", notify);
    return () => {
      list.removeEventListener("change", notify);
    };
  };
  const read = (): boolean => (typeof window.matchMedia === "function" ? window.matchMedia(query).matches : fallback);
  return useSyncExternalStore(subscribe, read, () => fallback);
}
