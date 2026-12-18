import type { MouseEvent } from "react";

/** A plain primary click, the one an application turns into a navigation of the router. A modified click keeps its browser meaning (new tab, new window). */
export function isPlainClick(event: MouseEvent): boolean {
  return !event.defaultPrevented && event.button === 0 && !event.metaKey && !event.ctrlKey && !event.shiftKey && !event.altKey;
}
