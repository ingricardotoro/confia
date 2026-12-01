import { renderHook } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { useDecisionIntent } from "./use-decision-intent.ts";

// The Idempotency-Key of a decision: made once for the intent and sent again while the outcome is unknown, renewed after a definite refusal and after
// the server confirms, and renewed when what is sent changed.
const unsure = () => ({ failure: { kind: "unexpected" as const }, outcomeUnknown: true });
const sure = () => ({ failure: { kind: "unexpected" as const }, outcomeUnknown: false });

describe("useDecisionIntent", () => {
  it("sends the same key again while the outcome of the last try is unknown, and calls nothing until the server confirms", async () => {
    const { result } = renderHook(() => useDecisionIntent(unsure));
    const keys: string[] = [];
    const onDecided = vi.fn();
    const send = (key: string) => {
      keys.push(key);
      return Promise.reject(new Error("network"));
    };

    expect(await result.current("approve:1", send, onDecided)).toEqual({ kind: "unexpected" });
    await result.current("approve:1", send, onDecided);

    expect(keys[1]).toBe(keys[0]);
    expect(onDecided).not.toHaveBeenCalled();
  });

  it("renews the key after a definite refusal, and after the server confirms", async () => {
    const { result } = renderHook(() => useDecisionIntent(sure));
    const keys: string[] = [];
    const refuse = (key: string) => {
      keys.push(key);
      return Promise.reject(new Error("no"));
    };
    const confirm = (key: string) => {
      keys.push(key);
      return Promise.resolve();
    };
    const onDecided = vi.fn();

    await result.current("approve:1", refuse, onDecided);
    await result.current("approve:1", confirm, onDecided);
    await result.current("approve:1", confirm, onDecided);

    expect(new Set(keys).size).toBe(3);
    expect(onDecided).toHaveBeenCalledTimes(2);
  });

  it("makes another key when what is sent changed", async () => {
    const { result } = renderHook(() => useDecisionIntent(unsure));
    const keys: string[] = [];
    const send = (key: string) => {
      keys.push(key);
      return Promise.reject(new Error("network"));
    };

    await result.current("reject:1:a", send, vi.fn());
    await result.current("reject:1:b", send, vi.fn());

    expect(keys[1]).not.toBe(keys[0]);
  });
});
