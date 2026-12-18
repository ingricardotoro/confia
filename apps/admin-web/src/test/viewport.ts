import { afterEach } from "vitest";

// jsdom has no matchMedia, and the module bar chooses its layout with it. Without a call to `setViewport` the code sees no
// matchMedia and takes the wide layout; a test that wants a narrow screen calls it, and the afterEach below puts everything back.
const original = Object.getOwnPropertyDescriptor(window, "matchMedia");

/** Makes `window.matchMedia` answer the `min-width` queries as if the window were `width` px wide. */
export function setViewport(width: number): void {
  Object.defineProperty(window, "matchMedia", {
    configurable: true,
    writable: true,
    value: (query: string) => {
      const minimum = /\(min-width:\s*(\d+)px\)/.exec(query);
      return {
        matches: minimum !== null && width >= Number(minimum[1]),
        media: query,
        onchange: null,
        addEventListener: () => undefined,
        removeEventListener: () => undefined,
        addListener: () => undefined,
        removeListener: () => undefined,
        dispatchEvent: () => false,
      };
    },
  });
}

afterEach(() => {
  if (original === undefined) Reflect.deleteProperty(window, "matchMedia");
  else Object.defineProperty(window, "matchMedia", original);
});
